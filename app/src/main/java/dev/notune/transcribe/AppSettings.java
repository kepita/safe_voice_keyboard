package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * The app's settings that are a small file each in its folder (filesDir), so
 * the settings screens, the keyboard and the Rust engine all see a change at
 * once. The only place that knows their names and defaults.
 *
 * <p>The names must never change: phones have these files, backups hold them,
 * and the engine reads four of them ({@code src/config.rs}, {@code src/ab.rs}).
 * A renamed setting would go back to its default.
 *
 * <p>Settings kept together in one file have a class of their own:
 * {@link Languages} (your languages) and {@link BigKeysPrefs} (the keys).
 */
final class AppSettings {
    private static final String TAG = "AppSettings";

    /**
     * On or off. An empty file marks the choice that isn't the default, so
     * nothing is written until someone changes it: with a default of on, the
     * file means off.
     */
    enum Switch {
        /** Recording starts as soon as the keyboard shows. */
        AUTO_RECORD("auto_record", false),
        /** Music and videos pause while recording. */
        PAUSE_AUDIO("pause_audio_off", true),
        /** A recording goes on when the keyboard closes (off: it is thrown away). */
        RECORD_IN_BACKGROUND("stop_on_hide", true),
        /** The full stop that ends a dictation stays. */
        FINAL_FULL_STOP("final_full_stop", false),
        /** The full stop and comma keys add a space (off: they type a bare mark). */
        SPACE_AFTER_FULL_STOP("full_stop_space_off", true),
        /** On the Speak screen, a tap on a word selects it ({@link TapSelect}). */
        TAP_SELECT("tap_select_off", true),
        /** Usage metrics ({@link Metrics}). */
        METRICS("metrics_off", true),
        /** Auto Fix A/B, in developer mode (see {@link LlmEngine#isAbMode}). */
        AUTO_FIX_AB("llm_ab", false),
        /** Show what each field asks of keyboards, in developer mode. */
        FIELD_INFO("developer_field_info", false),

        // Marks the app makes: not switches of their own.

        /** Developer mode was turned on, in any build ({@link DeveloperMode}). */
        DEVELOPER_MODE_ON("developer_mode", false),
        /** Developer mode was turned off, also in a debug build (before 0.25: "Debug mode" off). */
        DEVELOPER_MODE_OFF("debug_mode_off", false),
        /** The first start is done or put off: it isn't shown again ({@link Onboarding}). */
        ONBOARDING_DONE("onboarding_done", false),
        /** {@link SettingsMigration} has run. */
        MIGRATED_V1("settings_v1", false),
        /** Before {@link #MIGRATED_V1}: "Pause audio" was off by default, and this turned it on. */
        OLD_PAUSE_AUDIO("pause_audio", false),
        /** Before 0.24: voice input used the English model (EN on). */
        OLD_USE_ENGLISH("use_english_model", false);

        /** Its file's name in the app's folder. */
        final String file;
        /** What it is without the file. */
        final boolean byDefault;

        Switch(String file, boolean byDefault) {
            this.file = file;
            this.byDefault = byDefault;
        }
    }

    /** A short text; "" (no file) is the default. */
    enum Text {
        /** The imported speech model the engine loads (none: the bundled one). Read by the engine. */
        ACTIVE_MODEL("active_model"),
        /** The language on the key, as the engine's language hint. Read by the engine. */
        MODEL_LANGUAGE("model_language"),
        /** CPU threads for the speech engine (none: it chooses). Read by the engine. */
        MODEL_THREADS("model_threads"),
        /** Transcription A/B's B, in developer mode ({@link TranscriptionAb}). Read by the engine. */
        TRANSCRIPTION_AB("ab_transcribe"),
        /** Light, dark or as the phone ({@link ThemePrefs}). */
        THEME("theme_mode"),
        /** The selected language model's file name ({@link LlmStore}). */
        LLM_MODEL("llm_model"),
        /** Own Auto Fix instructions, in developer mode (see {@link LlmEngine#prompt}). */
        LLM_PROMPT("llm_prompt"),
        /** Own second Auto Fix instructions, B, in developer mode (see {@link LlmEngine#promptB}). */
        LLM_PROMPT_B("llm_prompt_b"),
        /** Own voice edit instructions, in developer mode (see {@link LlmEngine#editPrompt}). */
        LLM_EDIT_PROMPT("llm_edit_prompt"),
        /** Guessing setting, "max,minMatch", in developer mode (see {@link LlmEngine#lookup}). */
        LLM_LOOKUP("llm_lookup"),
        /** This install's random id in the metrics ({@link Metrics#installId}). */
        METRICS_ID("metrics_install_id"),
        /** Before 0.24: the English model, an imported file name or {@link ModelStore#ENGLISH_BUILTIN}. */
        OLD_ENGLISH_MODEL("english_model");

        /** Its file's name in the app's folder. */
        final String file;

        Text(String file) {
            this.file = file;
        }
    }

    private AppSettings() {}

    static boolean isOn(Context c, Switch s) {
        return isOn(c.getFilesDir(), s);
    }

    static void set(Context c, Switch s, boolean on) {
        set(c.getFilesDir(), s, on);
    }

    /** The text, without spaces around it; "" when there is none (or it can't be read). */
    static String read(Context c, Text t) {
        return read(c.getFilesDir(), t);
    }

    /** Keeps {@code value} (null or blank: back to none). False if it couldn't be written. */
    static boolean write(Context c, Text t, String value) {
        return write(c.getFilesDir(), t, value);
    }

    // --- In a given folder (the tests have their own) ---------------------------------

    static boolean isOn(File dir, Switch s) {
        return new File(dir, s.file).exists() != s.byDefault;
    }

    static void set(File dir, Switch s, boolean on) {
        File f = new File(dir, s.file);
        if (on == s.byDefault) {
            f.delete();
            return;
        }
        try {
            f.createNewFile();
        } catch (IOException e) {
            Log.e(TAG, "Failed to create " + s.file, e);
        }
    }

    static String read(File dir, Text t) {
        File f = new File(dir, t.file);
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + t.file, e);
            return "";
        }
    }

    static boolean write(File dir, Text t, String value) {
        File f = new File(dir, t.file);
        String text = value == null ? "" : value.trim();
        if (text.isEmpty()) return !f.exists() || f.delete();
        try {
            Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + t.file, e);
            return false;
        }
    }
}
