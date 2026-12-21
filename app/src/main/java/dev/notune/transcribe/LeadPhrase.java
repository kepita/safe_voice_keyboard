package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * The lead phrase of a language: a short recorded sentence in it
 * (assets/lead_phrase, see NOTICE.txt there), put before a short dictation
 * so the speech model hears that language first, and taken out of the text
 * again (src/lead.rs). Models that guess the language by themselves
 * (Parakeet) otherwise sometimes write a short French "Bisous" as "Бизу".
 */
final class LeadPhrase {
    private static final String TAG = "LeadPhrase";

    /** What each phrase says, by language. */
    static final Map<String, String> TEXTS = new HashMap<>();
    static {
        TEXTS.put("en", "This is a message in English.");
        TEXTS.put("fr", "Ceci est un message en français.");
    }

    private static final Map<String, float[]> loaded = new HashMap<>();

    private LeadPhrase() {}

    /** True if the language has a lead phrase. */
    static boolean has(String language) {
        return TEXTS.containsKey(language);
    }

    /** The phrase's audio, 16 kHz mono, or null (none for this language, or unreadable). */
    static synchronized float[] samples(Context c, String language) {
        if (!has(language)) return null;
        if (loaded.containsKey(language)) return loaded.get(language);
        float[] out = null;
        try (InputStream in = c.getAssets().open("lead_phrase/" + language + ".wav")) {
            out = pcm16(readAll(in));
        } catch (IOException e) {
            Log.w(TAG, "No lead phrase for " + language, e);
        }
        loaded.put(language, out);
        return out;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** The samples of a 16-bit PCM WAV file's "data" chunk, as floats. */
    static float[] pcm16(byte[] wav) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        if (wav.length < 12 || b.getInt(0) != 0x46464952 || b.getInt(8) != 0x45564157) {
            throw new IOException("not a WAV file");
        }
        int at = 12;
        while (at + 8 <= wav.length) {
            int id = b.getInt(at);
            int size = b.getInt(at + 4);
            if (id == 0x61746164) { // "data"
                int end = Math.min(wav.length, at + 8 + size);
                float[] out = new float[(end - at - 8) / 2];
                for (int i = 0; i < out.length; i++) out[i] = b.getShort(at + 8 + 2 * i) / 32768f;
                return out;
            }
            at += 8 + size + (size & 1);
        }
        throw new IOException("no data chunk");
    }
}
