package dev.notune.transcribe;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.util.function.Consumer;

/**
 * The first start: picking the downloaded files, the speech model's (on a
 * build without one) and the language model's (if one was wanted). Each is
 * copied in and checked against the published one.
 */
final class OnboardingImport extends OnboardingPage {
    /** The speech model's file being copied: its name and how far it is, -1 = size unknown. */
    private String speechCopying;
    private int speechPercent = -1;
    private boolean speechWrong;
    private boolean speechFailed;
    private String speechInstalled;
    /** It is the published file, byte for byte. */
    private boolean speechChecked;
    /** The same for the language model's. */
    private String llmCopying;
    private int llmPercent = -1;
    private boolean llmWrong;
    private boolean llmFailed;
    private String llmInstalled;
    private final ActivityResultLauncher<Intent> pickLlm;
    private final ActivityResultLauncher<Intent> pickSpeech;

    OnboardingImport(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
        pickLlm = picker(this::importLlm);
        pickSpeech = picker(this::importSpeech);
    }

    private ActivityResultLauncher<Intent> picker(Consumer<Uri> picked) {
        return screen.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            if (result.getResultCode() == Activity.RESULT_OK && data != null && data.getData() != null) {
                picked.accept(data.getData());
            }
        });
    }

    private static Intent anyFile() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
    }

    @Override
    void show() {
        boolean needSpeech = !state.hasSpeechAtStart;
        boolean wantLlm = state.offerLlm && state.hasLlmFile();
        add(title(needSpeech && wantLlm ? R.string.onboarding_import_files_title
                : needSpeech ? R.string.onboarding_import_title : R.string.onboarding_import_llm_title, 28));
        boolean speechReady = ModelStore.hasAnyModel(screen) && speechCopying == null;
        if (needSpeech) {
            if (wantLlm) add(section(R.string.onboarding_import_speech), 20);
            showSpeech(speechReady);
        }
        if (wantLlm) {
            if (needSpeech) add(section(R.string.onboarding_import_llm), 28);
            showLlm();
        }
        next.setEnabled((!needSpeech || speechReady) && speechCopying == null && llmCopying == null);
    }

    private TextView section(int label) {
        return in(bold(text(label, 15)), com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    /** The file is being copied: how far it is. */
    private void showCopying(String name, int percent, int topDp) {
        add(progress(percent), topDp);
        add(body(screen.getString(R.string.onboarding_import_copying, name, Math.max(0, percent)), 17), 8);
    }

    // --- The speech model -------------------------------------------------------------

    private void showSpeech(boolean ready) {
        if (!ready) {
            add(body(state.speech == OnboardingState.Download.DOWNLOADING
                    ? R.string.onboarding_import_body_downloading : R.string.onboarding_import_body, 18));
        }
        if (speechCopying != null) {
            showCopying(speechCopying, speechPercent, 20);
        } else if (ready) {
            String name = speechInstalled != null ? speechInstalled : state.speechModel().name;
            add(okRow(screen.getString(speechChecked ? R.string.onboarding_import_ready_checked
                    : R.string.onboarding_import_ready, name)), 20);
        } else {
            MaterialButton pick = filledButton(R.string.onboarding_import_pick);
            pick.setOnClickListener(v -> {
                speechWrong = false;
                speechFailed = false;
                pickSpeech.launch(anyFile());
            });
            add(pick, 20);
            if (speechWrong) add(warning(R.string.onboarding_import_wrong), 12);
            if (speechFailed) add(warning(R.string.models_import_failed), 12);
        }
    }

    /** Copies the picked model in, checks it against the published one, then hands it to your languages. */
    private void importSpeech(Uri uri) {
        String name = ModelImporter.name(screen, uri);
        long size = ModelImporter.size(screen, uri);
        if (name == null || !ModelStore.isGguf(name)) {
            speechWrong = true;
            screen.show();
            return;
        }
        if (!ModelImporter.hasRoom(screen, size)) {
            say(R.string.models_import_no_space);
            return;
        }
        File dest = ModelImporter.destination(screen, name);
        if (dest == null) {
            speechFailed = true;
            screen.show();
            return;
        }
        File tmp = new File(dest.getParentFile(), name + ".part");
        speechCopying = name;
        speechPercent = size > 0 ? 0 : -1;
        screen.show();
        new Thread(() -> {
            String sha256 = ModelImporter.copy(screen, uri, tmp, size, percent -> screen.runOnUiThread(() -> {
                speechPercent = percent;
                screen.showIf(Onboarding.Step.IMPORT);
            }));
            screen.runOnUiThread(() -> {
                speechCopying = null;
                if (sha256 == null) {
                    tmp.delete();
                    speechFailed = true;
                    screen.show();
                    return;
                }
                KnownModels.Known known = KnownModels.find(name);
                if (known != null && !known.matches(tmp.length(), sha256)) {
                    askAboutChecksum(name, tmp, () -> installSpeech(tmp, dest, name, false));
                } else {
                    installSpeech(tmp, dest, name, known != null);
                }
            });
        }, "onboarding-import").start();
    }

    private void installSpeech(File tmp, File dest, String name, boolean checked) {
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            speechFailed = true;
        } else {
            speechInstalled = withoutEnding(name);
            speechChecked = checked;
            // Your languages take it if it is the best for them.
            Languages.apply(screen);
        }
        screen.show();
    }

    /** It isn't the published file: keep it, or delete it. */
    private void askAboutChecksum(String name, File tmp, Runnable keep) {
        ModelsActivity.confirmChecksumMismatch(screen, name, keep, () -> {
            tmp.delete();
            screen.show();
        });
    }

    private static String withoutEnding(String gguf) {
        return gguf.substring(0, gguf.length() - ".gguf".length());
    }

    // --- The language model -------------------------------------------------------------

    private void showLlm() {
        if (llmCopying != null) {
            showCopying(llmCopying, llmPercent, 16);
        } else if (LlmStore.hasModel(screen)) {
            add(okRow(screen.getString(R.string.onboarding_import_llm_ready,
                    llmInstalled != null ? llmInstalled : state.llmModel.displayName)), 16);
        } else {
            add(body(screen.getString(R.string.onboarding_import_llm_body, state.llmModel.displayName), 17), 8);
            MaterialButton pick = filledButton(R.string.onboarding_import_pick);
            pick.setOnClickListener(v -> {
                llmWrong = false;
                llmFailed = false;
                pickLlm.launch(anyFile());
            });
            add(pick, 16);
            if (llmWrong) add(warning(R.string.onboarding_import_llm_wrong), 12);
            if (llmFailed) add(warning(R.string.models_import_failed), 12);
            MaterialButton later = textButton(R.string.onboarding_import_later);
            later.setOnClickListener(v -> {
                state.llm = OnboardingState.Llm.SKIPPED;
                screen.refreshSteps();
                screen.show();
            });
            add(later, 4);
        }
    }

    /** Copies the picked language model in, checks it against the published one, then selects it. */
    private void importLlm(Uri uri) {
        String name = ModelImporter.name(screen, uri);
        long size = ModelImporter.size(screen, uri);
        if (name == null || !ModelStore.isGguf(name) || Onboarding.looksLikeSpeechModel(name)) {
            llmWrong = true;
            screen.show();
            return;
        }
        if (!ModelImporter.hasRoom(screen, size)) {
            say(R.string.models_import_no_space);
            return;
        }
        File dest = ModelImporter.destination(LlmStore.dir(screen), name);
        if (dest == null) {
            llmFailed = true;
            screen.show();
            return;
        }
        File tmp = new File(dest.getParentFile(), name + ".part");
        llmCopying = name;
        llmPercent = size > 0 ? 0 : -1;
        screen.show();
        new Thread(() -> {
            String sha256 = ModelImporter.copy(screen, uri, tmp, size, percent -> screen.runOnUiThread(() -> {
                llmPercent = percent;
                screen.showIf(Onboarding.Step.IMPORT);
            }));
            screen.runOnUiThread(() -> {
                llmCopying = null;
                if (sha256 == null) {
                    tmp.delete();
                    llmFailed = true;
                    screen.show();
                    return;
                }
                KnownModels.Known known = KnownModels.find(name);
                if (known != null && !known.matches(tmp.length(), sha256)) {
                    askAboutChecksum(name, tmp, () -> installLlm(tmp, dest, name));
                } else {
                    installLlm(tmp, dest, name);
                }
            });
        }, "onboarding-llm-import").start();
    }

    private void installLlm(File tmp, File dest, String name) {
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            llmFailed = true;
        } else {
            llmInstalled = withoutEnding(name);
            // The keyboard's ✨ and voice edit keys use it from now on.
            LlmStore.setSelected(screen, name);
            LlmEngine.warmUp(screen);
        }
        screen.show();
    }
}
