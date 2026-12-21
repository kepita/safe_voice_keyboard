package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** Which language a dictation came out in, and when it isn't one of yours. */
public class LanguageCheckTest {

    private static String detect(String text) {
        return LanguageCheck.detect(text, TestData::clues);
    }

    private static String foreign(String text, String... mine) {
        return LanguageCheck.foreign(text, Arrays.asList(mine), TestData::clues);
    }

    @Test
    public void namesTheListedLanguages() {
        String[][] cases = {
                {"en", "I think we should meet at the station tomorrow morning"},
                {"en", "Can you call me when you get home please"},
                {"fr", "Je pense qu'on devrait se retrouver à la gare demain matin"},
                {"fr", "Tu peux m'appeler quand tu rentres à la maison"},
                {"de", "Ich glaube wir sollten uns morgen früh am Bahnhof treffen"},
                {"de", "Kannst du mich anrufen wenn du zu Hause bist"},
                {"es", "Creo que deberíamos vernos mañana por la mañana en la estación"},
                {"es", "Puedes llamarme cuando llegues a casa por favor"},
                {"it", "Penso che dovremmo vederci domani mattina alla stazione"},
                {"it", "Mi puoi chiamare quando arrivi a casa per favore"},
                {"pt", "Acho que devíamos nos encontrar amanhã de manhã na estação"},
                {"pt", "Você pode me ligar quando chegar em casa"},
                {"nl", "Ik denk dat we morgenochtend op het station moeten afspreken"},
                {"nl", "Kun je me bellen als je thuis bent alsjeblieft"},
                {"ru", "Я думаю что нам надо встретиться завтра утром на вокзале"},
        };
        for (String[] c : cases) assertEquals(c[1], c[0], detect(c[1]));
    }

    @Test
    public void shortTextsAndNamesAreNeverChecked() {
        assertNull(detect("Merci Paul"));
        assertNull(detect("Ok see you"));
        assertNull(foreign("Guten Morgen Paul", "fr", "nl")); // "morgen" is Dutch too
        assertNull(foreign("Hilversum Amsterdam Utrecht Rotterdam", "fr"));
        assertNull(foreign("", "fr"));
        assertNull(foreign("12 34 56 78", "fr"));
    }

    @Test
    public void yourOwnLanguagesAreNotForeign() {
        assertNull(foreign("Je pense qu'on devrait se retrouver à la gare demain matin", "fr", "en"));
        assertNull(foreign("I think we should meet at the station tomorrow morning", "fr", "en"));
        assertNull(foreign("Ik denk dat we morgenochtend op het station moeten afspreken", "nl-NL"));
        assertNull(foreign("Я думаю что нам надо встретиться завтра утром на вокзале", "ru"));
        assertNull(foreign("我们明天早上在火车站见面吧", "zh"));
        assertNull(foreign("明日の朝、駅で会いましょう", "ja"));
    }

    @Test
    public void anotherListedLanguageIsForeign() {
        assertEquals("de", foreign("Ich glaube wir sollten uns morgen früh am Bahnhof treffen", "fr", "en"));
        assertEquals("en", foreign("I think we should meet at the station tomorrow morning", "fr"));
        assertEquals("es", foreign("Puedes llamarme cuando llegues a casa por favor", "fr", "nl"));
        assertEquals("nl", foreign("Kun je me bellen als je thuis bent alsjeblieft", "fr"));
    }

    @Test
    public void anotherAlphabetIsForeign() {
        assertEquals("ru", foreign("Я думаю что нам надо встретиться завтра утром на вокзале", "fr", "en"));
        assertEquals("zh", foreign("我们明天早上在火车站见面吧", "fr"));
        assertEquals("ja", foreign("明日の朝、駅で会いましょう", "en"));
        assertEquals("ko", foreign("내일 아침에 역에서 만나요 알겠지", "en"));
        assertEquals("el", foreign("Νομίζω ότι πρέπει να συναντηθούμε αύριο", "fr"));
        // Latin letters when all yours are written otherwise.
        assertEquals("en", foreign("I think we should meet at the station tomorrow morning", "ru", "ja"));
        assertEquals(LanguageCheck.UNKNOWN, foreign("Myślę że powinniśmy się spotkać jutro rano", "ru"));
    }

    @Test
    public void unlistedLanguagesOfYoursAreGivenTheBenefitOfTheDoubt() {
        // Polish, Czech, Swedish, Danish… share the alphabet and a few short
        // words with the listed languages: never taken for one of them.
        String[][] cases = {
                {"pl", "Myślę że powinniśmy się spotkać jutro rano na dworcu"},
                {"pl", "Czy możesz do mnie zadzwonić jak wrócisz do domu"},
                {"cs", "Myslím že bychom se měli zítra ráno sejít na nádraží"},
                {"sv", "Jag tror att vi borde ses på stationen i morgon bitti"},
                {"da", "Jeg tror vi skal mødes på stationen i morgen tidlig"},
                {"ro", "Cred că ar trebui să ne întâlnim mâine dimineață la gară"},
                {"hu", "Szerintem holnap reggel találkozzunk az állomáson"},
                {"fi", "Minusta meidän pitäisi tavata asemalla huomenna aamulla"},
                {"uk", "Я думаю що нам треба зустрітися завтра вранці на вокзалі"},
                {"ca", "Crec que hauríem de trobar-nos demà al matí a l'estació"},
        };
        for (String[] c : cases) {
            assertNull(c[1], foreign(c[1], c[0]));
            assertNull(c[1], foreign(c[1], c[0], "en"));
        }
    }

    @Test
    public void unlistedLanguagesAreNotNamedAsListedOnes() {
        // Not one of the listed languages: no sure name, so never held back.
        List<String> texts = Arrays.asList(
                "Myślę że powinniśmy się spotkać jutro rano na dworcu",
                "Jag tror att vi borde ses på stationen i morgon bitti",
                "Szerintem holnap reggel találkozzunk az állomáson",
                "Crec que hauríem de trobar-nos demà al matí a l'estació");
        for (String t : texts) assertNull(t, detect(t));
    }

    @Test
    public void mixedTextWithNamesStillCounts() {
        assertEquals("de", foreign("Kannst du bitte Paul und Marie heute Abend anrufen", "fr", "en"));
        assertNull(foreign("Rendez-vous au Starbucks de Hilversum avec Paul", "fr", "en"));
    }

    @Test
    public void aSingleWordInAnotherAlphabetIsForeign() {
        // No language of yours is written in it: even one word, even inside a sentence.
        assertEquals("ru", foreign("привет", "fr", "en"));
        assertEquals("ru", foreign("Спасибо большое", "nl"));
        assertEquals("ru", foreign("Bonjour привет Paul", "fr", "en"));
        assertEquals("ru", foreign("Je lui ai dit спасибо hier soir", "fr"));
        assertEquals("uk", foreign("привіт", "en"));
        assertEquals("el", foreign("ευχαριστώ", "fr"));
        assertEquals("ja", foreign("ありがとう", "en"));
        assertEquals("zh", foreign("谢谢", "fr"));
        assertEquals("ko", foreign("감사합니다", "en"));
        // Yours: not foreign.
        assertNull(foreign("привет", "ru"));
        assertNull(foreign("Bonjour привет", "fr", "uk"));
        assertNull(foreign("谢谢", "ja"));
        // A lone letter isn't a word.
        assertNull(foreign("Plan я", "fr"));
        // Latin names and brands inside another alphabet stay: they belong to every language.
        assertNull(foreign("Я купил iPhone вчера", "ru"));
    }

    @Test
    public void shortPhrasesAreCheckedStrictly() {
        String[] mine = {"fr", "en", "nl"};
        assertEquals("de", foreign("Danke schön", mine));
        assertEquals("es", foreign("Muchas gracias", mine));
        assertEquals("it", foreign("Grazie mille", mine));
        assertEquals("pt", foreign("Tudo bem", mine));
        // Your own short phrases are never held back.
        String[] own = {"Ok merci", "À demain", "Yes please", "See you", "Tot straks", "Dank je", "Bonne nuit",
                "Bien sûr", "Je t'aime", "Love you", "Oui chef", "Merci Paul", "Ça va", "Pas mal", "Good night",
                "Goed zo", "Lekker eten", "Kom je", "À plus", "C'est bon", "No problem", "Bon appétit",
                "Super cool", "Tout va bien", "Il pleut", "On y va", "Hello there", "Merci", "Bisous"};
        for (String p : own) assertNull(p, foreign(p, mine));
        // A language of yours without a word list: no short-phrase guess.
        assertNull(foreign("Danke schön", "pl"));
    }
}
