package dev.notune.transcribe;

import android.content.Context;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * What was chosen so far on the first start, for all its steps: your
 * languages, the speech model and the optional language model, and how far
 * their downloads are.
 */
final class OnboardingState {

    /** The speech model: not decided, downloading in the browser, or its file is at hand. */
    enum Download { NONE, DOWNLOADING, HAVE_FILE }

    /** The language model (Auto Fix and voice edit), which may be put off too. */
    enum Llm { NONE, DOWNLOADING, HAVE_FILE, SKIPPED }

    /** What the phone had when the first start began. */
    final boolean hasSpeechAtStart;
    final boolean offerLlm;
    /** This phone's memory as sold (0: unknown), and the language model recommended for it. */
    final int phoneGb;
    final LlmChoice.Model llmRecommended;

    /** Your languages as ticked on the languages step, in your order. */
    final List<String> languages = new ArrayList<>();
    /** They and your words came from a backup. */
    boolean restored;
    Download speech = Download.NONE;
    /** Which of {@link #speechChoices} is taken. */
    int speechChoice;
    Llm llm = Llm.NONE;
    LlmChoice.Model llmModel;

    OnboardingState(Context ctx) {
        hasSpeechAtStart = ModelStore.hasAnyModel(ctx);
        offerLlm = !LlmStore.hasModel(ctx);
        phoneGb = LlmChoice.phoneGb(ctx);
        llmRecommended = LlmChoice.recommend(phoneGb);
        llmModel = llmRecommended;
        languages.addAll(Languages.chosen(ctx));
    }

    /** The steps, as the choices so far make them. */
    List<Onboarding.Step> steps() {
        return Onboarding.steps(hasSpeechAtStart, offerLlm, hasLlmFile());
    }

    /** The speech models that fit your languages, the recommended one first. */
    List<Onboarding.Choice> speechChoices() {
        return Onboarding.choices(languages);
    }

    Onboarding.Choice speechModel() {
        List<Onboarding.Choice> choices = speechChoices();
        return choices.get(Math.min(speechChoice, choices.size() - 1));
    }

    /** The language model's file is there, or on its way. */
    boolean hasLlmFile() {
        return llm == Llm.DOWNLOADING || llm == Llm.HAVE_FILE;
    }

    void setLanguages(List<String> codes) {
        languages.clear();
        languages.addAll(codes);
    }

    void save(Bundle out) {
        out.putStringArrayList("languages", new ArrayList<>(languages));
        out.putInt("download", speech.ordinal());
        out.putInt("choice", speechChoice);
        out.putBoolean("restored", restored);
        out.putInt("llm", llm.ordinal());
        out.putInt("llmModel", llmModel.ordinal());
    }

    void load(Bundle saved) {
        List<String> codes = saved.getStringArrayList("languages");
        if (codes != null && !codes.isEmpty()) setLanguages(codes);
        speech = Download.values()[saved.getInt("download")];
        speechChoice = saved.getInt("choice");
        restored = saved.getBoolean("restored");
        llm = Llm.values()[saved.getInt("llm")];
        llmModel = LlmChoice.Model.values()[saved.getInt("llmModel", llmRecommended.ordinal())];
    }
}
