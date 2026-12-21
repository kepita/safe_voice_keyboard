package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/** Fix on space ({@link SpaceFix}), with the app's own word lists. */
public class SpaceFixTest {
    private static final KeyLayout QWERTY = KeyLayout.QWERTY;
    private static final KeyLayout AZERTY = KeyLayout.AZERTY;

    /** What the space bar makes of the last word of {@code text} (the word as typed when it's left). */
    private static String space(String language, KeyLayout qwerty, String text) {
        return space(language, qwerty, text, Collections.emptyList(), null);
    }

    private static String space(String language, KeyLayout qwerty, String text, Collection<String> myWords,
                                LearnedWords.Data mine) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\p{L}[\\p{L}'\u2019-]*$").matcher(text);
        if (!m.find()) throw new IllegalArgumentException(text);
        String typed = m.group();
        String upTo = text.substring(0, m.start());
        String[] context = RustInputMethodService.contextWords(upTo);
        boolean nameLike = Character.isUpperCase(typed.charAt(0)) && !RustInputMethodService.atSentenceStart(upTo);
        WordSuggest.Suggestion fix = SpaceFix.decide(TestData.words(language), context[0], context[1], typed,
                qwerty, myWords, mine, Collections.emptySet(), nameLike);
        return fix == null ? typed : RustInputMethodService.caseLike(fix.word, typed);
    }

    /** Clear slips: each must become its word. */
    private static final String[][] ENGLISH_SLIPS = {
            {"teh", "the"}, {"wiht", "with"}, {"becuase", "because"}, {"tommorow", "tomorrow"},
            {"thnak", "thank"}, {"yuo", "you"}, {"waht", "what"}, {"recieve", "receive"},
            {"freind", "friend"}, {"agian", "again"}, {"realy", "really"}, {"peopel", "people"},
            {"bcause", "because"}, {"meetign", "meeting"}, {"tonigth", "tonight"}, {"wierd", "weird"},
            {"goign", "going"}, {"tahnks", "thanks"}, {"sorru", "sorry"}, {"plaese", "please"},
            {"dinenr", "dinner"},
    };
    private static final String[][] FRENCH_SLIPS = {
            {"bonjoir", "bonjour"}, {"mainteant", "maintenant"}, {"mrci", "merci"},
            {"aujourdhui", "aujourd'hui"}, {"pourqoi", "pourquoi"}, {"comemnt", "comment"},
            {"beaucoip", "beaucoup"}, {"toujoirs", "toujours"}, {"vraimetn", "vraiment"},
            {"enfnats", "enfants"}, {"travial", "travail"}, {"apres", "après"}, {"deja", "déjà"},
            {"tres", "très"}, {"quelqeu", "quelque"},
    };

    @Test
    public void englishSlipsAreFixedOnQwerty() {
        assertAllFixed("en", QWERTY, ENGLISH_SLIPS);
    }

    @Test
    public void frenchSlipsAreFixedOnAzerty() {
        assertAllFixed("fr", AZERTY, FRENCH_SLIPS);
    }

    private static void assertAllFixed(String language, KeyLayout qwerty, String[][] slips) {
        List<String> missed = new ArrayList<>();
        for (String[] s : slips) {
            String got = space(language, qwerty, s[0]);
            if (!got.equals(s[1])) missed.add(s[0] + " -> " + got + " (want " + s[1] + ")");
        }
        System.out.println(language + ": " + (slips.length - missed.size()) + "/" + slips.length + " fixed");
        assertTrue("Not fixed: " + missed, missed.isEmpty());
    }

    @Test
    public void fixKeepsTheTypedCapitals() {
        assertEquals("The", space("en", QWERTY, "Teh"));
        assertEquals("THE", space("en", QWERTY, "TEH"));
        assertEquals("Bonjour", space("fr", AZERTY, "Bonjoir"));
    }

    @Test
    public void wordsOfTheListStay() {
        for (String w : new String[]{"the", "with", "help", "hello", "because", "weird", "brisk", "quaint"}) {
            assertEquals(w, space("en", QWERTY, w));
        }
        for (String w : new String[]{"voiture", "rendez", "maison", "soir", "soit", "tache", "mais", "bisous"}) {
            assertEquals(w, space("fr", AZERTY, w));
        }
        // A real word in context is not second-guessed: "ce soit" stays.
        assertEquals("soit", space("fr", AZERTY, "ce soit"));
    }

    @Test
    public void rareRealWordsStay() {
        // Real words one key away from a more common one (a scan of the whole list found these).
        for (String w : new String[]{"boon", "plated", "regent", "parry", "wager", "modem", "simmer", "deceived",
                "year's", "other's"}) {
            assertEquals(w, space("en", QWERTY, w));
        }
        // Accents and apostrophes are added, never taken off.
        for (String w : new String[]{"dès", "sûr", "l'a", "entré", "maïs", "nôtre", "équipé", "parme", "frise"}) {
            assertEquals(w, space("fr", AZERTY, w));
        }
    }

    /** The 1,500 most common words of each list (accents put back excepted). */
    @Test
    public void theMostCommonWordsStay() throws Exception {
        for (String language : new String[]{"en", "fr"}) {
            List<String> changed = new ArrayList<>();
            int n = 0;
            for (String line : java.nio.file.Files.readAllLines(java.nio.file.Paths.get(
                    "src/main/assets/suggest/" + language + "_words.txt"))) {
                int tab = line.indexOf('\t');
                String w = tab > 0 ? line.substring(0, tab) : "";
                if (w.length() < 3 || !w.matches("\\p{Ll}[\\p{Ll}'-]*")) continue;
                String got = space(language, "en".equals(language) ? KeyLayout.QWERTY : KeyLayout.AZERTY, w);
                // Accents put back on a word typed without them (etre → être) is meant.
                boolean accents = SpaceFix.plain(w) && SpaceFix.loose(got).equals(w);
                if (!got.equals(w) && !accents) changed.add(w + " -> " + got);
                if (++n == 1500) break;
            }
            assertTrue(language + ": changed " + changed, changed.isEmpty());
        }
    }

    @Test
    public void ambiguousSlipsStay() {
        // help or hello? bijoux or bisous? Left as typed rather than guessed.
        assertEquals("helo", space("en", QWERTY, "helo"));
        assertEquals("bisoux", space("fr", AZERTY, "bisoux"));
    }

    @Test
    public void bigSlipsStay() {
        // More than one slip away: no guess (it used to become "mais").
        assertEquals("maosn", space("fr", AZERTY, "maosn"));
    }

    @Test
    public void shortWordsStay() {
        assertEquals("ot", space("en", QWERTY, "ot"));
        assertEquals("ua", space("fr", AZERTY, "ua"));
    }

    @Test
    public void namesWithACapitalInsideASentenceStay() {
        assertEquals("Hilversun", space("en", QWERTY, "I live in Hilversun"));
        assertEquals("Marc", space("fr", AZERTY, "Je vois Marc"));
        // At a sentence start a capital is just the start: still fixed.
        assertEquals("Bonjour", space("fr", AZERTY, "Merci. Bonjoir"));
    }

    @Test
    public void myWordsStay() {
        assertEquals("Revolut", space("en", QWERTY, "Revolut"));
        assertEquals("Gooiland", space("fr", AZERTY, "le Gooiland", Collections.singletonList("Gooiland"), null));
        assertEquals("thnak", space("en", QWERTY, "thnak", Collections.singletonList("thnak"), null));
    }

    @Test
    public void wordsYouWriteStay() {
        LearnedWords learned = new LearnedWords();
        for (int i = 0; i < LearnedWords.KNOWN_AFTER; i++) {
            learned.learn("en", "", "^", "bonjoir", true, w -> false);
        }
        assertEquals("bonjoir", space("en", QWERTY, "bonjoir", Collections.emptyList(), learned.data("en")));
        // Written once only: still fixed.
        LearnedWords once = new LearnedWords();
        once.learn("fr", "", "^", "bonjoir", true, w -> false);
        assertEquals("bonjour", space("fr", AZERTY, "bonjoir", Collections.emptyList(), once.data("fr")));
    }

    /** What the space bar writes now ({@link SpaceFix#spaceWord}): the word, or the typed letters when left. */
    private static String spaceBar(String language, String text) {
        KeyLayout qwerty = "en".equals(language) ? KeyLayout.QWERTY : KeyLayout.AZERTY;
        String typed = text.substring(text.lastIndexOf(' ') + 1);
        String upTo = text.substring(0, text.length() - typed.length());
        String[] context = RustInputMethodService.contextWords(upTo);
        boolean nameLike = Character.isUpperCase(typed.charAt(0)) && !RustInputMethodService.atSentenceStart(upTo);
        WordSuggest.Suggestion w = SpaceFix.spaceWord(TestData.words(language), context[0], context[1], typed,
                qwerty, Collections.emptyList(), null, Collections.emptySet(), nameLike);
        return w == null ? typed : RustInputMethodService.caseLike(w.word, typed);
    }

    @Test
    public void theSpaceBarNeverWritesAWordThatDoesntExist() {
        // Clear slips: the fix.
        assertEquals("the", spaceBar("en", "teh"));
        assertEquals("thank", spaceBar("en", "I said thnak"));
        assertEquals("bonjour", spaceBar("fr", "bonjoir"));
        assertEquals("après", spaceBar("fr", "apres"));
        // Not a word, no clear slip: the best word for it (a finished word, a close one).
        assertEquals("bonjour", spaceBar("fr", "bonj"));
        assertTrue(TestData.words("en").knows(spaceBar("en", "helo")));
        assertTrue(TestData.words("fr").knows(spaceBar("fr", "maosn")));
        // Real words stay.
        for (String w : new String[]{"hello", "boon", "help", "weird"}) assertEquals(w, spaceBar("en", w));
        for (String w : new String[]{"maison", "soit", "dès", "sûr"}) assertEquals(w, spaceBar("fr", w));
        // Your words and names stay.
        assertEquals("Hilversum", spaceBar("en", "I live in Hilversum"));
        assertEquals("Revolut", SpaceFix.spaceWord(TestData.words("en"), "", "^", "Revolut", KeyLayout.QWERTY,
                Collections.singletonList("Revolut"), null, Collections.emptySet(), false) == null ? "Revolut" : "changed");
    }

    /** With Fix on space, the bar: the space bar's word in the middle, the word as typed on the left. */
    @Test
    public void theMiddleKeyShowsWhatTheSpaceBarWrites() {
        String[][] cases = {{"en", "teh"}, {"en", "helo"}, {"en", "bonj"}, {"en", "I said thnak"},
                {"fr", "bonjoir"}, {"fr", "apres"}, {"fr", "maosn"}, {"fr", "maison"}, {"en", "the"}};
        for (String[] c : cases) {
            String language = c[0];
            KeyLayout qwerty = "en".equals(language) ? KeyLayout.QWERTY : KeyLayout.AZERTY;
            String text = c[1];
            String typed = text.substring(text.lastIndexOf(' ') + 1);
            String[] context = RustInputMethodService.contextWords(text.substring(0, text.length() - typed.length()));
            WordSuggest data = TestData.words(language);
            WordSuggest.Suggestion w = SpaceFix.spaceWord(data, context[0], context[1], typed, qwerty,
                    Collections.emptyList(), null, Collections.emptySet(), false);
            List<WordSuggest.Suggestion> bar = RustInputMethodService.spaceFirst(
                    data.typing(context[0], context[1], typed, qwerty, Collections.emptyList(), null,
                            Collections.emptySet()), typed, w);
            // Index 0 is the middle key, 1 the left one.
            assertEquals(text, spaceBar(language, text), RustInputMethodService.caseLike(bar.get(0).word, typed));
            if (w != null) assertEquals(text, typed, bar.get(1).word);
            assertTrue(bar.size() <= WordSuggest.SHOWN);
            for (int i = 0; i < bar.size(); i++) {
                for (int k = i + 1; k < bar.size(); k++) {
                    assertTrue(text, !LearnedWords.lower(bar.get(i).word).equals(LearnedWords.lower(bar.get(k).word)));
                }
            }
        }
    }

    @Test
    public void quickEnough() {
        WordSuggest en = TestData.words("en");
        space("en", QWERTY, "teh");
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) space("en", QWERTY, "tommorow");
        double ms = (System.nanoTime() - start) / 50 / 1e6;
        System.out.println("One space fix: " + String.format(java.util.Locale.ROOT, "%.1f", ms) + " ms");
        assertTrue("Too slow for the space bar: " + ms + " ms", ms < 50);
        assertNull(SpaceFix.decide(en, "", "^", "", QWERTY, null, null, Collections.emptySet(), false));
    }
}
