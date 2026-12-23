package dev.notune.transcribe;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * The on-device language model's files and settings, kept like the speech
 * models' (see {@link ModelStore}):
 *   - GGUF files imported into {@code filesDir/llm/} (excluded from backups:
 *     they are several GB and can be downloaded again);
 *   - the selected one, and developer mode's instructions, guessing setting
 *     and Auto Fix A/B switch ({@link AppSettings}).
 */
final class LlmStore {
    private static final String DIR = "llm";

    private LlmStore() {}

    static File dir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), DIR);
        dir.mkdirs();
        return dir;
    }

    /** File names of the imported language models, sorted for display. */
    static List<String> models(Context ctx) {
        List<String> names = new ArrayList<>();
        File[] files = dir(ctx).listFiles((d, name) -> ModelStore.isGguf(name));
        if (files != null) {
            for (File f : files) names.add(f.getName());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /**
     * The selected model's file name, or "" for none. A selection whose file
     * is gone falls back to the first imported model.
     */
    static String selected(Context ctx) {
        List<String> names = models(ctx);
        String stored = AppSettings.read(ctx, AppSettings.Text.LLM_MODEL);
        if (names.contains(stored)) return stored;
        String fallback = names.isEmpty() ? "" : names.get(0);
        setSelected(ctx, fallback);
        return fallback;
    }

    static void setSelected(Context ctx, String name) {
        AppSettings.write(ctx, AppSettings.Text.LLM_MODEL, name);
    }

    /** The selected model file, or null for none. */
    static File selectedFile(Context ctx) {
        String name = selected(ctx);
        return name.isEmpty() ? null : new File(dir(ctx), name);
    }

    static boolean hasModel(Context ctx) {
        return !selected(ctx).isEmpty();
    }

    static boolean delete(Context ctx, String name) {
        return new File(dir(ctx), name).delete();
    }

    /**
     * Automatic clean-up of every dictation before it's inserted: off for
     * now, in all builds, because it makes each dictation wait several
     * seconds on a phone. The keyboard's ✨ key cleans up on demand.
     */
    private static final boolean AUTO_CLEANUP = false;

    static boolean isCleanupEnabled(Context ctx) {
        return AUTO_CLEANUP && hasModel(ctx);
    }

    /** Custom clean-up instructions, or "" for the built-in ones. */
    static String customPrompt(Context ctx) {
        return AppSettings.read(ctx, AppSettings.Text.LLM_PROMPT);
    }

    static void setCustomPrompt(Context ctx, String prompt) {
        AppSettings.write(ctx, AppSettings.Text.LLM_PROMPT, prompt);
    }

    /** The stored guessing setting, or "" for the default. */
    static String lookup(Context ctx) {
        return AppSettings.read(ctx, AppSettings.Text.LLM_LOOKUP);
    }

    static void setLookup(Context ctx, String value) {
        AppSettings.write(ctx, AppSettings.Text.LLM_LOOKUP, value);
    }

    /** Custom second Auto Fix instructions (B), or "" for the built-in ones. */
    static String customPromptB(Context ctx) {
        return AppSettings.read(ctx, AppSettings.Text.LLM_PROMPT_B);
    }

    static void setCustomPromptB(Context ctx, String prompt) {
        AppSettings.write(ctx, AppSettings.Text.LLM_PROMPT_B, prompt);
    }

    /** The Auto Fix A/B switch (off by default). */
    static boolean isAbOn(Context ctx) {
        return AppSettings.isOn(ctx, AppSettings.Switch.AUTO_FIX_AB);
    }

    static void setAbOn(Context ctx, boolean on) {
        AppSettings.set(ctx, AppSettings.Switch.AUTO_FIX_AB, on);
    }

    /** Custom voice edit instructions, or "" for the built-in ones. */
    static String customEditPrompt(Context ctx) {
        return AppSettings.read(ctx, AppSettings.Text.LLM_EDIT_PROMPT);
    }

    static void setCustomEditPrompt(Context ctx, String prompt) {
        AppSettings.write(ctx, AppSettings.Text.LLM_EDIT_PROMPT, prompt);
    }
}
