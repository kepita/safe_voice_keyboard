package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

import org.junit.Test;

/** Your languages: the key's order, each language's model, and the move from EN / MULTI. */
public class LanguagesTest {

    private static final String ULTRA = "parakeet-ultra-Q8_0.gguf";
    private static final String UNIFIED_EN = "parakeet-unified-en-0.6b-Q8_0.gguf";
    private static final String WHISPER = "whisper-large-v3-turbo-Q8_0.gguf";
    private static final String SENSEVOICE = "SenseVoiceSmall-Q8_0.gguf";

    private static Languages.State state(String... languages) {
        Languages.State s = new Languages.State();
        s.languages.addAll(Arrays.asList(languages));
        return s;
    }

    @Test
    public void theKeyGoesRoundYourLanguagesInOrder() {
        Languages.State s = state("fr", "en", "nl");
        assertEquals("fr", s.current());
        s.current = s.next();
        assertEquals("en", s.current());
        s.current = s.next();
        assertEquals("nl", s.current());
        s.current = s.next();
        assertEquals("fr", s.current());
        // A language taken off the list leaves the key on the first one.
        s.current = "de";
        assertEquals("fr", s.current());
    }

    @Test
    public void savedAndReadBack() {
        Languages.State s = state("nl", "ja");
        s.current = "ja";
        s.models.put("ja", SENSEVOICE);
        s.models.put("de", WHISPER); // not one of the languages: not kept
        s.onlyMine = false;
        Properties p = Languages.toProperties(s);
        Languages.State back = Languages.parse(p);
        assertEquals(Arrays.asList("nl", "ja"), back.languages);
        assertEquals("ja", back.current());
        assertEquals(SENSEVOICE, back.models.get("ja"));
        assertNull(back.models.get("de"));
        assertFalse(back.onlyMine);
        // "Only my languages" is on unless turned off.
        assertTrue(Languages.parse(new Properties()).onlyMine);
    }

    @Test
    public void thePhonesLanguagesComeFirst() {
        assertEquals(Arrays.asList("fr", "nl", "en"),
                Languages.fromPhone(Arrays.asList("fr-BE", "nl-NL", "fr-FR", "en-GB")));
        assertEquals(Arrays.asList("no", "he"), Languages.fromPhone(Arrays.asList("nb-NO", "iw-IL")));
        assertEquals(Collections.singletonList("en"), Languages.fromPhone(Collections.singletonList("tlh")));
    }

    @Test
    public void enMultiBecomesYourLanguages() {
        // EN on, with an English model: French (MULTI) and English, the key on English.
        Languages.State s = Languages.migrate("fr", UNIFIED_EN, true, "");
        assertEquals(Arrays.asList("fr", "en"), s.languages);
        assertEquals("en", s.current());
        assertEquals(UNIFIED_EN, s.models.get("en"));
        assertNull(s.models.get("fr")); // the bundled model, automatic
        // MULTI on, an imported main model, the bundled one as English.
        s = Languages.migrate("de", "builtin", false, WHISPER);
        assertEquals(Arrays.asList("de", "en"), s.languages);
        assertEquals("de", s.current());
        assertEquals(WHISPER, s.models.get("de"));
        assertEquals("builtin", s.models.get("en"));
        // Only a MULTI language set: that language alone.
        s = Languages.migrate("it", "", false, "");
        assertEquals(Collections.singletonList("it"), s.languages);
        // MULTI already English, plus an English model: English once.
        s = Languages.migrate("en", UNIFIED_EN, true, "");
        assertEquals(Collections.singletonList("en"), s.languages);
        // Nothing set (a new install): the phone's languages instead.
        assertNull(Languages.migrate(null, "", false, ""));
    }

    @Test
    public void whatEachModelWrites() {
        assertTrue(Languages.knownToCover("builtin", "fr"));
        assertTrue(Languages.knownToCover(ULTRA, "nl"));
        assertFalse(Languages.mayCover(ULTRA, "ja"));
        assertTrue(Languages.knownToCover(UNIFIED_EN, "en"));
        assertFalse(Languages.mayCover(UNIFIED_EN, "fr"));
        assertTrue(Languages.knownToCover(SENSEVOICE, "ja"));
        assertFalse(Languages.mayCover(SENSEVOICE, "fr"));
        // Whisper and unknown imports may write anything.
        assertTrue(Languages.mayCover(WHISPER, "ja"));
        assertTrue(Languages.mayCover("my-own-model.gguf", "fr"));
    }

    @Test
    public void eachLanguageGetsTheBestInstalledModel() {
        List<String> imported = Arrays.asList(UNIFIED_EN, WHISPER, SENSEVOICE);
        Languages.State s = state("fr", "en", "ja", "ko");
        assertEquals("builtin", Languages.modelOf(s, "fr", imported, true));
        assertEquals(UNIFIED_EN, Languages.modelOf(s, "en", imported, true));
        assertEquals(SENSEVOICE, Languages.modelOf(s, "ja", imported, true));
        // Without SenseVoice, Whisper writes Japanese.
        assertEquals(WHISPER, Languages.modelOf(s, "ja", Arrays.asList(UNIFIED_EN, WHISPER), true));
        // Parakeet Ultra beats the bundled (lighter) one for French.
        assertEquals(ULTRA, Languages.modelOf(s, "fr", Arrays.asList(ULTRA), true));
        // The one you chose, while it is installed.
        s.models.put("fr", WHISPER);
        assertEquals(WHISPER, Languages.modelOf(s, "fr", imported, true));
        assertEquals("builtin", Languages.modelOf(s, "fr", Arrays.asList(UNIFIED_EN), true));
        // Nothing writes Korean but the bundled model is there: it still dictates.
        assertEquals("builtin", Languages.modelOf(state("ko"), "ko", Collections.emptyList(), true));
        assertTrue(Languages.modelsFor("ko", Collections.emptyList(), true).isEmpty());
        // No model at all.
        assertEquals("builtin", Languages.modelOf(state("fr"), "fr", Collections.emptyList(), false));
    }

    @Test
    public void cohereTranscribe2() {
        String large = "cohere-transcribe-2.0-Q4_K_M.gguf";
        String nano = "cohere-transcribe-2.0-nano-Q4_K_M.gguf";
        // Both write the same 14 languages.
        for (String m : Arrays.asList(large, nano)) {
            assertTrue(Languages.knownToCover(m, "nl"));
            assertTrue(Languages.knownToCover(m, "el"));
            assertFalse(Languages.mayCover(m, "sv"));
            assertTrue(KnownModels.find(m) != null);
            assertTrue(Onboarding.looksLikeSpeechModel(m));
        }
        // Used where you choose them: Parakeet Ultra stays the automatic choice.
        assertEquals(Arrays.asList(ULTRA, "builtin", large, nano, WHISPER),
                Languages.modelsFor("fr", Arrays.asList(WHISPER, nano, ULTRA, large), true));
        assertEquals("builtin", Languages.modelsFor("fr", Arrays.asList(nano, large), true).get(0));
        assertEquals(large, Languages.modelsFor("ja", Arrays.asList(SENSEVOICE, nano, large), true).get(0));
    }

    @Test
    public void aLanguageLeftUntickedAfterAnImport() {
        String large = "cohere-transcribe-2.0-Q4_K_M.gguf";
        List<String> imported = Arrays.asList(ULTRA, large);
        Languages.State s = state("fr", "nl", "en");
        Languages.use(s, "fr", ULTRA, true, imported, true);
        Languages.use(s, "nl", ULTRA, false, imported, true);
        assertEquals(ULTRA, Languages.modelOf(s, "fr", imported, true));
        // It is the best one for Dutch, but wasn't wanted there: the next best.
        assertEquals("builtin", Languages.modelOf(s, "nl", imported, true));
        // Not asked about: still automatic.
        assertEquals(ULTRA, Languages.modelOf(s, "en", imported, true));
        // Unticked later: no longer for French either.
        Languages.use(s, "fr", ULTRA, false, imported, true);
        assertEquals("builtin", Languages.modelOf(s, "fr", imported, true));
        // Not the automatic choice anyway: the language stays automatic.
        Languages.State t = state("nl");
        Languages.use(t, "nl", large, false, Arrays.asList(large), true);
        assertTrue(t.models.isEmpty());
        // Ticked: used, though Parakeet is the automatic choice.
        Languages.use(t, "nl", large, true, Arrays.asList(large), true);
        assertEquals(large, Languages.modelOf(t, "nl", Arrays.asList(large), true));
        // The only model there is: it stays.
        Languages.use(t, "nl", large, false, Arrays.asList(large), false);
        assertEquals(large, Languages.modelOf(t, "nl", Arrays.asList(large), false));
    }

    @Test
    public void nemotronBestBeforeLight() {
        String light = "nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf";
        String best = "nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf";
        assertEquals(Arrays.asList(best, light, WHISPER),
                Languages.modelsFor("ja", Arrays.asList(WHISPER, light, best), false));
        // Both are known downloads, checked on import.
        assertTrue(KnownModels.find(best) != null);
        assertTrue(KnownModels.find(light) != null);
    }

    @Test
    public void dictionaryEntriesFollowTheLanguageOnTheKey() {
        assertTrue(Dictionary.appliesTo(Collections.emptyList(), "fr"));
        assertTrue(Dictionary.appliesTo(Arrays.asList("fr", "nl"), "nl"));
        assertFalse(Dictionary.appliesTo(Collections.singletonList("en"), "fr"));
        assertFalse(Dictionary.appliesTo(Collections.singletonList("fr"), "en"));
    }
}
