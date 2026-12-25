package dev.notune.transcribe;

import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.util.function.Consumer;

/**
 * Developer mode ({@link DeveloperMode}): the version, seven taps on which
 * turn it on, its switch, shown while it's on, the field readout, the
 * instructions sent to the language model, and both A/B tests (transcription's
 * in {@link TranscriptionAbSettings}). Switched off, the switch goes too, and
 * the app behaves like for everyone else.
 */
final class DeveloperSettings extends HomeCard {
    /** A pause longer than this between two taps on the version starts the count again. */
    private static final long TAP_PAUSE_MS = 3000;

    private final TranscriptionAbSettings transcriptionAb;
    /** Taps on the version so far, and when the last one was. */
    private int versionTaps;
    private long lastVersionTap;
    private Toast toast;

    DeveloperSettings(AppCompatActivity home) {
        super(home);
        transcriptionAb = new TranscriptionAbSettings(home);
        showVersion();
        show();
    }

    private void show() {
        boolean on = DeveloperMode.isOn(home);
        find(R.id.row_debug_mode).setVisibility(on ? View.VISIBLE : View.GONE);
        find(R.id.advanced_debug_prompts).setVisibility(on ? View.VISIBLE : View.GONE);
        bindSwitch(R.id.switch_debug_mode, on, this::switched);
        bindSwitch(R.id.switch_field_info, DeveloperMode.fieldInfo(home),
                show -> DeveloperMode.setFieldInfo(home, show));
        transcriptionAb.show();
        bindSwitch(R.id.switch_llm_ab, LlmStore.isAbOn(home), ab -> {
            LlmStore.setAbOn(home, ab);
            LlmEngine.warmUp(home); // read B's instructions ahead, or voice edit's again
        });
        bindPrompt(R.id.edit_llm_prompt, R.id.btn_llm_prompt_save, R.id.btn_llm_prompt_reset,
                LlmEngine.prompt(home), LlmEngine.DEFAULT_PROMPT,
                text -> LlmStore.setCustomPrompt(home, text));
        bindPrompt(R.id.edit_llm_prompt_b, R.id.btn_llm_prompt_b_save, R.id.btn_llm_prompt_b_reset,
                LlmEngine.promptB(home), LlmEngine.DEFAULT_PROMPT_B,
                text -> LlmStore.setCustomPromptB(home, text));
        bindPrompt(R.id.edit_llm_edit_prompt, R.id.btn_llm_edit_prompt_save, R.id.btn_llm_edit_prompt_reset,
                LlmEngine.editPrompt(home), LlmEngine.EDIT_PROMPT,
                text -> LlmStore.setCustomEditPrompt(home, text));
    }

    /** Developer mode's own switch: shown while it's on, so mostly to turn it off. */
    private void switched(boolean on) {
        DeveloperMode.set(home, on);
        if (!on) {
            find(R.id.row_debug_mode).setVisibility(View.GONE);
            say(R.string.developer_mode_off);
        }
        find(R.id.advanced_debug_prompts).setVisibility(on ? View.VISIBLE : View.GONE);
        // The instructions in use change with the mode.
        ((TextView) find(R.id.edit_llm_prompt)).setText(LlmEngine.prompt(home));
        ((TextView) find(R.id.edit_llm_edit_prompt)).setText(LlmEngine.editPrompt(home));
        LlmEngine.warmUp(home);
    }

    /**
     * Instructions for the language model, with Save and Reset. Saving the
     * built-in text unchanged keeps following future updates of it.
     */
    private void bindPrompt(int editId, int saveId, int resetId, String current, String builtIn,
                            Consumer<String> store) {
        TextView edit = find(editId);
        edit.setText(current);
        onTap(saveId, () -> {
            CharSequence text = edit.getText();
            String value = text == null ? "" : text.toString().trim();
            store.accept(value.equals(builtIn) ? "" : value);
            LlmEngine.warmUp(home); // read the new instructions ahead
            say(R.string.llm_prompt_saved);
        });
        onTap(resetId, () -> {
            store.accept("");
            LlmEngine.warmUp(home);
            edit.setText(builtIn);
            say(R.string.llm_prompt_saved);
        });
    }

    // --- The version ------------------------------------------------------------------

    /**
     * Shows which build this is (versionName, see app/build.gradle.kts).
     * Seven taps on it turn developer mode on, as in Android's settings:
     * from the third, it says how many are left.
     */
    private void showVersion() {
        TextView view = find(R.id.text_version);
        try {
            String name = home.getPackageManager().getPackageInfo(home.getPackageName(), 0).versionName;
            view.setText(home.getString(R.string.app_version, name));
        } catch (PackageManager.NameNotFoundException e) {
            view.setVisibility(View.GONE);
        }
        view.setOnClickListener(v -> tapVersion());
    }

    private void tapVersion() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastVersionTap > TAP_PAUSE_MS) versionTaps = 0;
        lastVersionTap = now;
        if (DeveloperMode.isOn(home)) {
            toast(home.getString(R.string.developer_mode_already));
            return;
        }
        versionTaps++;
        int left = DeveloperMode.TAPS - versionTaps;
        if (left <= 0) {
            versionTaps = 0;
            DeveloperMode.set(home, true);
            show();
            toast(home.getString(R.string.developer_mode_on));
        } else if (versionTaps >= 3) {
            toast(home.getResources().getQuantityString(R.plurals.developer_mode_steps, left, left));
        }
    }

    /** One toast at a time: each tap replaces the last. */
    private void toast(String text) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(home, text, Toast.LENGTH_SHORT);
        toast.show();
    }
}
