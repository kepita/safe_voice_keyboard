package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** The first start's steps, its model recommendation, and when it shows. */
public class OnboardingTest {

    private static List<String> l(String... codes) {
        return Arrays.asList(codes);
    }

    @Test
    public void stepsWithTheBuiltInModel() {
        assertEquals(Arrays.asList(Onboarding.Step.WELCOME, Onboarding.Step.RESTORE, Onboarding.Step.LANGUAGES,
                Onboarding.Step.MIC, Onboarding.Step.KEYBOARD, Onboarding.Step.TRY, Onboarding.Step.DONE),
                Onboarding.steps(true));
    }

    @Test
    public void withoutAModelTheDownloadStartsEarlyAndTheFileComesAfterTheWait() {
        List<Onboarding.Step> s = Onboarding.steps(false);
        assertEquals(Arrays.asList(Onboarding.Step.WELCOME, Onboarding.Step.RESTORE, Onboarding.Step.LANGUAGES,
                Onboarding.Step.MODEL,
                Onboarding.Step.MIC, Onboarding.Step.KEYBOARD, Onboarding.Step.IMPORT, Onboarding.Step.TRY,
                Onboarding.Step.DONE), s);
        // Languages decide the model; microphone and keyboard fill the download's wait.
        assertTrue(s.indexOf(Onboarding.Step.MODEL) == s.indexOf(Onboarding.Step.LANGUAGES) + 1);
        assertTrue(s.indexOf(Onboarding.Step.IMPORT) > s.indexOf(Onboarding.Step.KEYBOARD));
        assertTrue(s.indexOf(Onboarding.Step.IMPORT) < s.indexOf(Onboarding.Step.TRY));
    }

    @Test
    public void aBackupComesBeforeWhatItBringsBack() {
        for (boolean hasModel : new boolean[]{true, false}) {
            List<Onboarding.Step> s = Onboarding.steps(hasModel);
            assertEquals(1, s.indexOf(Onboarding.Step.RESTORE));
            assertTrue(s.indexOf(Onboarding.Step.RESTORE) < s.indexOf(Onboarding.Step.LANGUAGES));
        }
    }

    @Test
    public void theLanguageModelIsOfferedEarlyAndPickedWithTheSpeechModel() {
        // Built-in speech model, language model offered and downloading: an import step for it.
        assertEquals(Arrays.asList(Onboarding.Step.WELCOME, Onboarding.Step.RESTORE, Onboarding.Step.LANGUAGES,
                Onboarding.Step.LLM, Onboarding.Step.MIC, Onboarding.Step.KEYBOARD, Onboarding.Step.IMPORT,
                Onboarding.Step.TRY, Onboarding.Step.DONE), Onboarding.steps(true, true, true));
        // Not now: no import step with the built-in model.
        assertFalse(Onboarding.steps(true, true, false).contains(Onboarding.Step.IMPORT));
        // Already has a language model: not offered.
        assertFalse(Onboarding.steps(true, false, false).contains(Onboarding.Step.LLM));
        // No speech model: offered right after it, so both downloads run during the next steps.
        List<Onboarding.Step> s = Onboarding.steps(false, true, true);
        assertEquals(s.indexOf(Onboarding.Step.MODEL) + 1, s.indexOf(Onboarding.Step.LLM));
        assertTrue(s.indexOf(Onboarding.Step.LLM) < s.indexOf(Onboarding.Step.MIC));
        assertEquals(1, Collections.frequency(s, Onboarding.Step.IMPORT));
        assertEquals(Onboarding.steps(false), Onboarding.steps(false, false, false));
    }

    /** The screen made anew (the phone was turned) stays on its step, whatever the choices made of the steps. */
    @Test
    public void carryingOnAtTheSameStep() {
        for (int k = 0; k < 8; k++) {
            List<Onboarding.Step> steps = Onboarding.steps((k & 1) != 0, (k & 2) != 0, (k & 4) != 0);
            for (int i = 0; i < steps.size(); i++) assertEquals(i, Onboarding.carryOn(steps, steps.get(i)));
        }
        // The speech model came in at the import step: with nothing left to pick, on to the first dictation.
        List<Onboarding.Step> done = Onboarding.steps(true, true, false);
        assertEquals(Onboarding.Step.TRY, done.get(Onboarding.carryOn(done, Onboarding.Step.IMPORT)));
        // The language model's file is still to come: the import step stays.
        List<Onboarding.Step> half = Onboarding.steps(true, true, true);
        assertEquals(Onboarding.Step.IMPORT, half.get(Onboarding.carryOn(half, Onboarding.Step.IMPORT)));
    }

    /** {@link Onboarding#carryOn} goes by it. */
    @Test
    public void theStepsAreListedInTheOrderTheyCome() {
        for (int k = 0; k < 8; k++) {
            List<Onboarding.Step> steps = Onboarding.steps((k & 1) != 0, (k & 2) != 0, (k & 4) != 0);
            for (int i = 1; i < steps.size(); i++) assertTrue(steps.get(i).compareTo(steps.get(i - 1)) > 0);
        }
    }

    @Test
    public void aSpeechModelIsNotALanguageModel() {
        assertTrue(Onboarding.looksLikeSpeechModel("parakeet-ultra-Q8_0.gguf"));
        assertTrue(Onboarding.looksLikeSpeechModel("whisper-small-Q8_0.gguf"));
        assertTrue(Onboarding.looksLikeSpeechModel("nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf"));
        assertTrue(Onboarding.looksLikeSpeechModel("Qwen3-ASR-0.6B-Q8_0.gguf"));
        assertFalse(Onboarding.looksLikeSpeechModel("gemma-4-E2B-it-Q4_0.gguf"));
        assertFalse(Onboarding.looksLikeSpeechModel("Qwen3.5-2B-Q4_0.gguf"));
    }

    @Test
    public void onAFreshInstallOnly() {
        assertTrue(Onboarding.shouldShow(false, false));
        // Done or put off.
        assertFalse(Onboarding.shouldShow(true, false));
        // An update: the keyboard is on already.
        assertFalse(Onboarding.shouldShow(false, true));
    }

    @Test
    public void theBestVersionIsRecommended() {
        // European languages: Parakeet Ultra, the Best (Q8_0) version first.
        List<Onboarding.Choice> fr = Onboarding.choices(l("fr", "en"));
        assertEquals("parakeet-ultra-Q8_0.gguf", fr.get(0).file);
        assertEquals(R.string.model_tag_best, fr.get(0).tagRes);
        assertEquals("parakeet-ultra-Q4_K_M.gguf", fr.get(1).file);
        assertEquals("nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf", fr.get(2).file);
        // English alone: the English model, Best first.
        List<Onboarding.Choice> en = Onboarding.choices(l("en"));
        assertEquals("parakeet-unified-en-0.6b-Q8_0.gguf", en.get(0).file);
        assertEquals(R.string.model_tag_best, en.get(0).tagRes);
        // Japanese and English: SenseVoice writes both.
        assertEquals("SenseVoiceSmall-Q8_0.gguf", Onboarding.choices(l("ja", "en")).get(0).file);
        // Arabic: only Whisper.
        assertEquals(Collections.singletonList(Onboarding.WHISPER_TURBO), Onboarding.choices(l("ar")));
        // Nothing chosen yet: the European default.
        assertEquals(Onboarding.ULTRA_BEST, Onboarding.choices(Collections.emptyList()).get(0));
    }

    @Test
    public void everyOfferedModelIsAKnownDownloadWithItsSize() {
        for (Onboarding.Choice c : Arrays.asList(Onboarding.ULTRA_BEST, Onboarding.ULTRA_LIGHT, Onboarding.NEMOTRON_BEST,
                Onboarding.ENGLISH_BEST, Onboarding.ENGLISH_LIGHT, Onboarding.WHISPER_TURBO, Onboarding.SENSEVOICE)) {
            assertNotNull(c.file, KnownModels.find(c.file));
            assertTrue(c.file, c.size() > 0);
            assertTrue(c.url(), c.url().startsWith("https://huggingface.co/handy-computer/" + c.repo + "/resolve/main/"));
            assertTrue(c.url(), c.url().endsWith("/" + c.file));
        }
        // The Best version is the one of about 740 MB.
        assertEquals(740363168L, Onboarding.ULTRA_BEST.size());
    }

    @Test
    public void theRecommendedDownloadOnTheModelsScreenIsTheBestOne() {
        assertEquals(Onboarding.ULTRA_BEST.url(), ModelStore.RECOMMENDED_URL);
    }

    @Test
    public void languageLists() {
        assertEquals("", Onboarding.list(l(), "and"));
        assertEquals("French", Onboarding.list(l("French"), "and"));
        assertEquals("French and English", Onboarding.list(l("French", "English"), "and"));
        assertEquals("français, anglais et néerlandais", Onboarding.list(l("français", "anglais", "néerlandais"), "et"));
    }

    @Test
    public void offeredLanguages() {
        // The phone's first, then the usual ones, then any chosen before; no repeats.
        assertEquals(l("nl", "fr", "en", "de", "es", "it", "pt", "pl"),
                Onboarding.offered(l("nl", "fr"), l("fr", "pl")));
    }
}
