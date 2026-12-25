package dev.notune.transcribe;

import android.widget.TextView;

import com.google.android.material.button.MaterialButton;

import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The first start: picking the downloaded files, the speech model's (on a
 * build without one) and the language model's (if one was wanted).
 */
final class OnboardingImport extends OnboardingPage {
    private final FileToPick llm;
    private final FileToPick speech;

    OnboardingImport(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
        // Picked in the language model's place, a speech model's file is the wrong one.
        llm = new FileToPick(ModelImporter.Kind.LANGUAGE,
                name -> ModelStore.isGguf(name) && !Onboarding.looksLikeSpeechModel(name),
                R.string.onboarding_import_llm_wrong, name -> LlmEngine.use(screen, name));
        // Your languages take it if it is the best for them.
        speech = new FileToPick(ModelImporter.Kind.SPEECH, ModelStore::isGguf,
                R.string.onboarding_import_wrong, name -> Languages.apply(screen));
    }

    @Override
    void show() {
        boolean needSpeech = !state.hasSpeechAtStart;
        boolean wantLlm = state.offerLlm && state.hasLlmFile();
        add(title(needSpeech && wantLlm ? R.string.onboarding_import_files_title
                : needSpeech ? R.string.onboarding_import_title : R.string.onboarding_import_llm_title, 28));
        boolean speechReady = ModelStore.hasAnyModel(screen) && speech.copying == null;
        if (needSpeech) {
            if (wantLlm) add(section(R.string.onboarding_import_speech), 20);
            showSpeech(speechReady);
        }
        if (wantLlm) {
            if (needSpeech) add(section(R.string.onboarding_import_llm), 28);
            showLlm();
        }
        next.setEnabled((!needSpeech || speechReady) && speech.copying == null && llm.copying == null);
    }

    private TextView section(int label) {
        return in(bold(text(label, 15)), com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    private void showSpeech(boolean ready) {
        if (!ready) {
            add(body(state.speech == OnboardingState.Download.DOWNLOADING
                    ? R.string.onboarding_import_body_downloading : R.string.onboarding_import_body, 18));
        }
        if (speech.copying != null) {
            speech.showProgress(20);
        } else if (ready) {
            String name = speech.imported != null ? speech.imported : state.speechModel().name;
            add(okRow(screen.getString(speech.checked ? R.string.onboarding_import_ready_checked
                    : R.string.onboarding_import_ready, name)), 20);
        } else {
            speech.showButton(20);
        }
    }

    private void showLlm() {
        if (llm.copying != null) {
            llm.showProgress(16);
        } else if (LlmStore.hasModel(screen)) {
            add(okRow(screen.getString(R.string.onboarding_import_llm_ready,
                    llm.imported != null ? llm.imported : state.llmModel.displayName)), 16);
        } else {
            add(body(screen.getString(R.string.onboarding_import_llm_body, state.llmModel.displayName), 17), 8);
            llm.showButton(16);
            MaterialButton later = textButton(R.string.onboarding_import_later);
            later.setOnClickListener(v -> {
                state.llm = OnboardingState.Llm.SKIPPED;
                screen.refreshSteps();
                screen.show();
            });
            add(later, 4);
        }
    }

    /** One of the two files: its button, how far its import is, and what came of it. */
    private final class FileToPick implements ModelImport.Screen {
        private final ModelImporter importer;
        private final int wrongText;
        /** Takes the imported model into use. */
        private final Consumer<String> use;
        /** The file being copied, and how much of it, -1 = its size is unknown. */
        private String copying;
        private int percent;
        private boolean wrong;
        private boolean failed;
        /** The model imported here, and whether it is the published file, byte for byte. */
        private String imported;
        private boolean checked;

        FileToPick(ModelImporter.Kind kind, Predicate<String> isModel, int wrongText, Consumer<String> use) {
            this.wrongText = wrongText;
            this.use = use;
            importer = new ModelImporter(screen, kind, isModel, this);
        }

        void showButton(int topDp) {
            MaterialButton pick = filledButton(R.string.onboarding_import_pick);
            pick.setOnClickListener(v -> {
                wrong = false;
                failed = false;
                importer.pick();
            });
            add(pick, topDp);
            if (wrong) add(warning(wrongText), 12);
            if (failed) add(warning(R.string.models_import_failed), 12);
        }

        void showProgress(int topDp) {
            add(progress(percent), topDp);
            add(body(screen.getString(R.string.onboarding_import_copying, copying, Math.max(0, percent)), 17), 8);
        }

        @Override
        public void onWrongFile() {
            wrong = true;
            screen.show();
        }

        @Override
        public void onNoRoom() {
            say(R.string.models_import_no_space);
        }

        @Override
        public void onCopying(String name, int percent) {
            copying = name;
            this.percent = percent;
            screen.showIf(Onboarding.Step.IMPORT);
        }

        @Override
        public void onCopied() {
            copying = null;
        }

        @Override
        public void onFailed() {
            failed = true;
            screen.show();
        }

        @Override
        public boolean askToKeep(String name, Runnable keep, Runnable delete) {
            return importer.askToKeep(name, keep, delete);
        }

        @Override
        public void onDeleted() {
            screen.show();
        }

        @Override
        public void onImported(String name, boolean checked) {
            imported = name.substring(0, name.length() - ".gguf".length());
            this.checked = checked;
            use.accept(name);
            screen.show();
        }
    }
}
