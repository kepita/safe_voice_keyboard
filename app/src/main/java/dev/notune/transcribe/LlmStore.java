package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The on-device language model's files and settings, kept like the speech
 * models' (see {@link ModelStore}):
 *   - GGUF files imported into {@code filesDir/llm/} (excluded from backups:
 *     they are several GB and can be downloaded again);
 *   - {@code llm_model}: the selected file's name;
 *   - {@code llm_prompt}: custom clean-up instructions (developer mode only);
 *   - {@code llm_edit_prompt}: custom voice edit instructions (developer mode only);
 *   - {@code llm_prompt_b}: custom second Auto Fix instructions for A/B (developer mode only);
 *   - {@code llm_ab}: marker file, Auto Fix A/B on (developer mode only).
 */
final class LlmStore {
    private static final String TAG = "LlmStore";
    private static final String DIR = "llm";
    private static final String SELECTED_FILE = "llm_model";
    /** Custom clean-up instructions (developer mode only; see LlmEngine.prompt). */
    private static final String PROMPT_FILE = "llm_prompt";
    /** Custom voice edit instructions (developer mode only; see LlmEngine.editPrompt). */
    private static final String EDIT_PROMPT_FILE = "llm_edit_prompt";
    /** Custom second Auto Fix instructions, B (developer mode only; see LlmEngine.promptB). */
    private static final String PROMPT_B_FILE = "llm_prompt_b";
    /** Marker file: Auto Fix A/B on (developer mode only; see LlmEngine.isAbMode). */
    private static final String AB_FILE = "llm_ab";
    /** Guessing setting, "max,minMatch" (developer mode only; see LlmEngine.lookup). */
    private static final String LOOKUP_FILE = "llm_lookup";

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
        String stored = read(new File(ctx.getFilesDir(), SELECTED_FILE));
        if (names.contains(stored)) return stored;
        String fallback = names.isEmpty() ? "" : names.get(0);
        setSelected(ctx, fallback);
        return fallback;
    }

    static void setSelected(Context ctx, String name) {
        File f = new File(ctx.getFilesDir(), SELECTED_FILE);
        if (name == null || name.isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), name.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + SELECTED_FILE, e);
        }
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
        return read(new File(ctx.getFilesDir(), PROMPT_FILE));
    }

    static void setCustomPrompt(Context ctx, String prompt) {
        File f = new File(ctx.getFilesDir(), PROMPT_FILE);
        if (prompt == null || prompt.trim().isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), prompt.trim().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + PROMPT_FILE, e);
        }
    }

    /** The stored guessing setting, or "" for the default. */
    static String lookup(Context ctx) {
        return read(new File(ctx.getFilesDir(), LOOKUP_FILE));
    }

    static void setLookup(Context ctx, String value) {
        File f = new File(ctx.getFilesDir(), LOOKUP_FILE);
        if (value == null || value.isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + LOOKUP_FILE, e);
        }
    }

    /** Custom second Auto Fix instructions (B), or "" for the built-in ones. */
    static String customPromptB(Context ctx) {
        return read(new File(ctx.getFilesDir(), PROMPT_B_FILE));
    }

    static void setCustomPromptB(Context ctx, String prompt) {
        File f = new File(ctx.getFilesDir(), PROMPT_B_FILE);
        if (prompt == null || prompt.trim().isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), prompt.trim().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + PROMPT_B_FILE, e);
        }
    }

    /** The Auto Fix A/B switch (off by default). */
    static boolean isAbOn(Context ctx) {
        return new File(ctx.getFilesDir(), AB_FILE).exists();
    }

    static void setAbOn(Context ctx, boolean on) {
        File f = new File(ctx.getFilesDir(), AB_FILE);
        if (!on) {
            f.delete();
            return;
        }
        try {
            f.createNewFile();
        } catch (IOException e) {
            Log.e(TAG, "Failed to create " + AB_FILE, e);
        }
    }

    /** Custom voice edit instructions, or "" for the built-in ones. */
    static String customEditPrompt(Context ctx) {
        return read(new File(ctx.getFilesDir(), EDIT_PROMPT_FILE));
    }

    static void setCustomEditPrompt(Context ctx, String prompt) {
        File f = new File(ctx.getFilesDir(), EDIT_PROMPT_FILE);
        if (prompt == null || prompt.trim().isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), prompt.trim().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + EDIT_PROMPT_FILE, e);
        }
    }

    private static String read(File f) {
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }
}
