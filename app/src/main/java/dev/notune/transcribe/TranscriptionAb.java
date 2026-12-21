package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Transcription A/B (developer mode): each dictation also goes through B,
 * and both texts show over the keys to pick from. A is what you use (the
 * model of the language on the key); B is another installed model, or the
 * same model without the phrase before short dictations, or without the
 * language hint. Kept in {@code ab_transcribe} (read by src/ab.rs), only
 * while developer mode is on. Results are counted per model ({@link ModelMatrix}).
 */
final class TranscriptionAb {
    private static final String TAG = "TranscriptionAb";
    static final String FILE = "ab_transcribe";
    /** B is A's model without the phrase before short dictations. */
    static final String NO_PHRASE = "no_phrase";
    /** B is A's model without the language hint. */
    static final String NO_HINT = "no_hint";

    private TranscriptionAb() {}

    /** On: developer mode, with Transcription A/B switched on. */
    static boolean isOn(Context c) {
        return DeveloperMode.isOn(c) && new File(c.getFilesDir(), FILE).exists();
    }

    /**
     * What B is: {@link #NO_PHRASE}, {@link #NO_HINT}, or a model
     * ({@link Languages#BUILTIN} or an imported file); null when off.
     */
    static String b(Context c) {
        File f = new File(c.getFilesDir(), FILE);
        if (!f.exists()) return null;
        try {
            String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim().split("\n");
            if (lines[0].trim().equals("model")) return lines.length > 1 ? lines[1].trim() : null;
            return lines[0].trim();
        } catch (IOException e) {
            return null;
        }
    }

    /** The file's text for B (see src/ab_config.rs). */
    static String fileText(String b) {
        return NO_PHRASE.equals(b) || NO_HINT.equals(b) ? b : "model\n" + b;
    }

    /** Switches it on with {@code b} as B, or off (null). */
    static void set(Context c, String b) {
        File f = new File(c.getFilesDir(), FILE);
        if (b == null) {
            f.delete();
            return;
        }
        try {
            Files.write(f.toPath(), fileText(b).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Could not save transcription A/B", e);
        }
    }

    /**
     * B's name in the results ({@link ModelMatrix}): a model's own name, or
     * A's with " · no phrase" / " · no hint" (a variant is its own entry).
     * {@code aId}: A's name, see {@link Metrics#modelLabel}.
     */
    static String bId(String b, String aId) {
        if (NO_PHRASE.equals(b)) return aId + " · no phrase";
        if (NO_HINT.equals(b)) return aId + " · no hint";
        return Metrics.modelLabel(Languages.BUILTIN.equals(b) ? "" : b);
    }

    /** A model's name as people know it: "Parakeet Ultra (built in)", files without ".gguf". */
    static String display(String id) {
        if (id == null) return "";
        String s = id.replace("builtin", "Parakeet Ultra (built in)");
        return s.replace(".gguf", "");
    }
}
