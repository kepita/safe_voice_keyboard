package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * The first start's steps and choices, without Android ({@link OnboardingActivity}
 * shows them): which steps there are, which speech model to recommend for
 * the chosen languages, and whether to show it at all.
 */
final class Onboarding {

    /** In the order they come. */
    enum Step { WELCOME, RESTORE, LANGUAGES, MODEL, LLM, MIC, KEYBOARD, IMPORT, TRY, DONE }

    private Onboarding() {}

    /**
     * The steps in order. Right after the welcome: used the app before? A
     * backup brings back your languages, words and settings, so it comes
     * before them. Without a speech model, the download starts right
     * after the languages (they decide which model), and the file is picked
     * after the microphone and keyboard steps, which fill the wait.
     */
    static List<Step> steps(boolean hasModel) {
        return steps(hasModel, false, false);
    }

    /**
     * The steps, with the optional language model (Auto Fix and voice edit):
     * offered right after the speech model ({@code offerLlm}: none
     * installed yet), so its download runs during the microphone and keyboard
     * steps too; its file is picked at the import step ({@code llmFile}: a
     * download was started or the file is at hand).
     */
    static List<Step> steps(boolean hasModel, boolean offerLlm, boolean llmFile) {
        List<Step> s = new ArrayList<>(Arrays.asList(Step.WELCOME, Step.RESTORE, Step.LANGUAGES));
        if (!hasModel) s.add(Step.MODEL);
        if (offerLlm) s.add(Step.LLM);
        s.add(Step.MIC);
        s.add(Step.KEYBOARD);
        if (!hasModel || (offerLlm && llmFile)) s.add(Step.IMPORT);
        s.add(Step.TRY);
        s.add(Step.DONE);
        return s;
    }

    /**
     * Where to carry on when the screen is made anew at {@code at} (the phone
     * was turned, or Android had closed the app during a download): that
     * step, or the next one if it is gone (its files are in).
     */
    static int carryOn(List<Step> steps, Step at) {
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).compareTo(at) >= 0) return i;
        }
        return steps.size() - 1;
    }

    /**
     * True for a speech model's file (picked where the language model was
     * asked for): the families transcribe.cpp runs. Qwen3-ASR is a speech
     * model; Qwen3.5 is a language model.
     */
    static boolean looksLikeSpeechModel(String fileName) {
        String n = fileName.toLowerCase(java.util.Locale.ROOT);
        return n.matches(".*(parakeet|whisper|nemotron|sensevoice|canary|voxtral|cohere|funasr|qwen3[-_]?asr).*");
    }

    /**
     * Shown on a fresh install only: not once done or put off, and not to
     * someone who already has the keyboard switched on (an update from a
     * version without it).
     */
    static boolean shouldShow(boolean done, boolean keyboardEnabled) {
        return !done && !keyboardEnabled;
    }

    /** A speech model to download: its file, the Hugging Face repository it is in, and how it is described. */
    static final class Choice {
        final String file;
        final String repo;
        final String name;
        /** Best or Light ({@code R.string.model_tag_*}), 0 for none. */
        final int tagRes;
        final int descRes;

        Choice(String file, String repo, String name, int tagRes, int descRes) {
            this.file = file;
            this.repo = repo;
            this.name = name;
            this.tagRes = tagRes;
            this.descRes = descRes;
        }

        String url() {
            return "https://huggingface.co/handy-computer/" + repo + "/resolve/main/" + file;
        }

        /** Its size in bytes, from the published list (0 if not listed). */
        long size() {
            KnownModels.Known k = KnownModels.find(file);
            return k == null ? 0 : k.size;
        }
    }

    static final Choice ULTRA_BEST = new Choice("parakeet-ultra-Q8_0.gguf", "parakeet-ultra-gguf",
            "Parakeet Ultra", R.string.model_tag_best, R.string.model_desc_ultra_best);
    static final Choice ULTRA_LIGHT = new Choice("parakeet-ultra-Q4_K_M.gguf", "parakeet-ultra-gguf",
            "Parakeet Ultra", R.string.model_tag_light, R.string.model_desc_ultra_light);
    static final Choice NEMOTRON_BEST = new Choice("nemotron-3.5-asr-streaming-0.6b-Q8_0.gguf",
            "nemotron-3.5-asr-streaming-0.6b-gguf", "Nemotron 3.5", R.string.model_tag_best, R.string.model_desc_nemotron);
    static final Choice ENGLISH_BEST = new Choice("parakeet-unified-en-0.6b-Q8_0.gguf", "parakeet-unified-en-0.6b-gguf",
            "Parakeet Unified EN", R.string.model_tag_best, R.string.model_desc_unified_best);
    static final Choice ENGLISH_LIGHT = new Choice("parakeet-unified-en-0.6b-Q4_K_M.gguf", "parakeet-unified-en-0.6b-gguf",
            "Parakeet Unified EN", R.string.model_tag_light, R.string.model_desc_unified_light);
    static final Choice WHISPER_TURBO = new Choice("whisper-large-v3-turbo-Q8_0.gguf", "whisper-large-v3-turbo-gguf",
            "Whisper Large-v3-Turbo", 0, R.string.model_desc_whisper_turbo);
    static final Choice SENSEVOICE = new Choice("SenseVoiceSmall-Q8_0.gguf", "SenseVoiceSmall-gguf",
            "SenseVoice Small", 0, R.string.model_desc_sensevoice);

    /**
     * The models to offer for {@code languages}, the recommended one first:
     * the most accurate (Best) version of the model that writes them all.
     * English alone: Parakeet Unified EN. All within Parakeet Ultra's 25
     * European languages: Parakeet Ultra. Chinese, Japanese, Korean or
     * Cantonese, with at most English beside: SenseVoice. Anything else:
     * Whisper, which writes almost every language.
     */
    static List<Choice> choices(List<String> languages) {
        if (languages.isEmpty()) return Arrays.asList(ULTRA_BEST, ULTRA_LIGHT, NEMOTRON_BEST);
        if (languages.size() == 1 && languages.get(0).equals("en")) {
            return Arrays.asList(ENGLISH_BEST, ENGLISH_LIGHT, ULTRA_BEST);
        }
        if (coveredBy(Languages.coverage(ULTRA_BEST.file), languages)) {
            return Arrays.asList(ULTRA_BEST, ULTRA_LIGHT, NEMOTRON_BEST);
        }
        if (coveredBy(Languages.coverage(SENSEVOICE.file), languages)) {
            return Arrays.asList(SENSEVOICE, WHISPER_TURBO);
        }
        return Collections.singletonList(WHISPER_TURBO);
    }

    private static boolean coveredBy(Set<String> coverage, List<String> languages) {
        return coverage != null && coverage.containsAll(languages);
    }

    /** "French", "French and English", "French, English and Dutch": {@code and} is the word for "and". */
    static String list(List<String> names, String and) {
        if (names.isEmpty()) return "";
        if (names.size() == 1) return names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " " + and + " " + names.get(names.size() - 1);
    }

    /**
     * The languages to show on the languages step: the phone's first, then
     * the common ones of this keyboard, then any already chosen.
     */
    static List<String> offered(List<String> phone, List<String> chosen) {
        List<String> out = new ArrayList<>();
        for (List<String> group : Arrays.asList(phone, Arrays.asList("fr", "en", "nl", "de", "es", "it", "pt"), chosen)) {
            for (String code : group) if (!out.contains(code)) out.add(code);
        }
        return out;
    }
}
