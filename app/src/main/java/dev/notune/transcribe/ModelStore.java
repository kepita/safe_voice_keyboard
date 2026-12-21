package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Which speech models the app can use: the bundled Parakeet model (absent in
 * F-Droid builds) and GGUF files imported into {@code files/models/}. The
 * engine loads the {@code active_model} marker file's model: the file name of
 * an imported model, absent/empty = bundled model. {@link Languages#apply}
 * writes it: the model of the language on the keyboard's language key.
 */
public final class ModelStore {
    private static final String TAG = "ModelStore";
    private static final String ACTIVE_MODEL_FILE = "active_model";
    /** Before 0.24: the English model, an imported file name or {@link #ENGLISH_BUILTIN}. */
    private static final String ENGLISH_MODEL_FILE = "english_model";
    /** {@code english_model} value for the bundled model (never ends in .gguf). */
    static final String ENGLISH_BUILTIN = "builtin";
    /** Before 0.24: voice input used the English model (EN on). */
    private static final String USE_ENGLISH_FILE = "use_english_model";
    /** Asset directory of the bundled model (see src/assets.rs). */
    private static final String BUILTIN_ASSET_DIR = "builtin-model";

    /** Engine status when there is nothing to load (NO_MODEL_STATUS in src/engine.rs). */
    public static final String NO_MODEL_STATUS = "Error: no speech model installed";

    /** The bundled model: the "Download recommended model" button when it isn't bundled. */
    public static final String RECOMMENDED_URL =
            "https://huggingface.co/handy-computer/parakeet-ultra-gguf/resolve/main/parakeet-ultra-Q4_K_M.gguf";

    private static Boolean builtin;

    private ModelStore() {}

    /** True if this build bundles a model (F-Droid builds don't). */
    public static synchronized boolean hasBuiltinModel(Context ctx) {
        if (builtin == null) {
            boolean found = false;
            try {
                String[] names = ctx.getAssets().list(BUILTIN_ASSET_DIR);
                if (names != null) {
                    for (String name : names) {
                        if (isGguf(name)) found = true;
                    }
                }
            } catch (IOException e) {
                Log.w(TAG, "Failed to list bundled model assets", e);
            }
            builtin = found;
        }
        return builtin;
    }

    public static boolean hasAnyModel(Context ctx) {
        return hasBuiltinModel(ctx) || !importedModels(ctx).isEmpty();
    }

    public static File modelsDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "models");
        dir.mkdirs();
        return dir;
    }

    /** File names of the imported models, sorted for display. */
    public static List<String> importedModels(Context ctx) {
        List<String> names = new ArrayList<>();
        File[] files = modelsDir(ctx).listFiles((dir, name) -> isGguf(name));
        if (files != null) {
            for (File f : files) names.add(f.getName());
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    static boolean isGguf(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".gguf");
    }

    /** The selected imported model, or "" for the bundled one. */
    public static String activeModel(Context ctx) {
        File f = new File(ctx.getFilesDir(), ACTIVE_MODEL_FILE);
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** Selects an imported model; null or "" selects the bundled one. */
    public static void setActiveModel(Context ctx, String fileName) {
        File f = new File(ctx.getFilesDir(), ACTIVE_MODEL_FILE);
        if (fileName == null || fileName.isEmpty()) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), fileName.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + ACTIVE_MODEL_FILE, e);
        }
    }

    // --- Before 0.24: the English model -----------------------------------------
    // Read once, to turn EN / MULTI into your languages (Languages.get), then removed.

    /** The English model of before 0.24 if it still exists ({@link #ENGLISH_BUILTIN} or a file), else "". */
    static String ensureValidEnglishSelection(Context ctx) {
        String english = readFile(new File(ctx.getFilesDir(), ENGLISH_MODEL_FILE));
        if (english.isEmpty()) return english;
        boolean exists = ENGLISH_BUILTIN.equals(english)
                ? hasBuiltinModel(ctx)
                : importedModels(ctx).contains(english);
        return exists ? english : "";
    }

    /** EN was on before 0.24. */
    static boolean useEnglish(Context ctx) {
        return new File(ctx.getFilesDir(), USE_ENGLISH_FILE).exists();
    }

    /** Removes the EN / MULTI files once your languages were made from them. */
    static void forgetEnglishModel(Context ctx) {
        new File(ctx.getFilesDir(), ENGLISH_MODEL_FILE).delete();
        new File(ctx.getFilesDir(), USE_ENGLISH_FILE).delete();
    }

    private static String readFile(File f) {
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    /** An engine status for display, with the no-model error translated. */
    public static String displayStatus(Context ctx, String status) {
        return NO_MODEL_STATUS.equals(status) ? ctx.getString(R.string.no_model_short) : status;
    }
}
