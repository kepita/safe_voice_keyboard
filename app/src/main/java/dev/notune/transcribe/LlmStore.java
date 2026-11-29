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
 *   - {@code llm_cleanup}: present while dictations are cleaned up;
 *   - {@code llm_prompt}: custom clean-up instructions (debug builds only).
 */
final class LlmStore {
    private static final String TAG = "LlmStore";
    private static final String DIR = "llm";
    private static final String SELECTED_FILE = "llm_model";
    private static final String CLEANUP_FILE = "llm_cleanup";
    /** Custom clean-up instructions (debug builds only; see LlmEngine.prompt). */
    private static final String PROMPT_FILE = "llm_prompt";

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

    /** True while dictations are cleaned up by the language model (needs a model). */
    static boolean isCleanupEnabled(Context ctx) {
        return new File(ctx.getFilesDir(), CLEANUP_FILE).exists() && hasModel(ctx);
    }

    static void setCleanupEnabled(Context ctx, boolean enabled) {
        File f = new File(ctx.getFilesDir(), CLEANUP_FILE);
        if (!enabled) {
            f.delete();
            return;
        }
        try {
            f.createNewFile();
        } catch (IOException e) {
            Log.e(TAG, "Failed to create " + CLEANUP_FILE, e);
        }
    }

    /** The stored switch value, whether or not a model is there. */
    static boolean cleanupSwitch(Context ctx) {
        return new File(ctx.getFilesDir(), CLEANUP_FILE).exists();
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

    private static String read(File f) {
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }
}
