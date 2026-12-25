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

    /** What each phrase says, by language ("This is a message in English." in each; see NOTICE.txt). */
    static final Map<String, String> TEXTS = new HashMap<>();
    static {
        TEXTS.put("af", "Hierdie is 'n boodskap in Afrikaans.");
        TEXTS.put("ar", "هذه رسالة باللغة العربية.");
        TEXTS.put("bg", "Това е съобщение на български.");
        TEXTS.put("bn", "এটি বাংলায় একটি বার্তা।");
        TEXTS.put("ca", "Aquest és un missatge en català.");
        TEXTS.put("cs", "Toto je zpráva v češtině.");
        TEXTS.put("cy", "Dyma neges yn Gymraeg.");
        TEXTS.put("da", "Dette er en besked på dansk.");
        TEXTS.put("de", "Das ist eine Nachricht auf Deutsch.");
        TEXTS.put("el", "Αυτό είναι ένα μήνυμα στα ελληνικά.");
        TEXTS.put("en", "This is a message in English.");
        TEXTS.put("es", "Este es un mensaje en español.");
        TEXTS.put("et", "See on sõnum eesti keeles.");
        TEXTS.put("eu", "Hau euskarazko mezu bat da.");
        TEXTS.put("fa", "این یک پیام به زبان فارسی است.");
        TEXTS.put("fi", "Tämä on viesti suomeksi.");
        TEXTS.put("fr", "Ceci est un message en français.");
        TEXTS.put("hu", "Ez egy üzenet magyarul.");
        TEXTS.put("it", "Questo è un messaggio in italiano.");
        TEXTS.put("ja", "これは日本語のメッセージです。");
        TEXTS.put("kk", "Бұл қазақ тіліндегі хабарлама.");
        TEXTS.put("lt", "Tai žinutė lietuvių kalba.");
        TEXTS.put("lv", "Šī ir ziņa latviešu valodā.");
        TEXTS.put("nl", "Dit is een bericht in het Nederlands.");
        TEXTS.put("no", "Dette er en melding på norsk.");
        TEXTS.put("pl", "To jest wiadomość po polsku.");
        TEXTS.put("pt", "Esta é uma mensagem em português.");
        TEXTS.put("ro", "Acesta este un mesaj în limba română.");
        TEXTS.put("ru", "Это сообщение на русском языке.");
        TEXTS.put("sk", "Toto je správa v slovenčine.");
        TEXTS.put("sl", "To je sporočilo v slovenščini.");
        TEXTS.put("sq", "Ky është një mesazh në shqip.");
        TEXTS.put("sv", "Det här är ett meddelande på svenska.");
        TEXTS.put("ta", "இது தமிழில் ஒரு செய்தி.");
        TEXTS.put("te", "ఇది తెలుగులో ఒక సందేశం.");
        TEXTS.put("uk", "Це повідомлення українською мовою.");
        TEXTS.put("ur", "یہ اردو میں ایک پیغام ہے۔");
        TEXTS.put("vi", "Đây là một tin nhắn bằng tiếng Việt.");
        TEXTS.put("zh", "这是一条中文消息。");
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
        // A read that failed isn't remembered: the next dictation tries again.
        if (out != null) loaded.put(language, out);
        return out;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /**
     * The samples of a mono WAV file, as floats: 16-bit PCM, or 4-bit IMA
     * ADPCM (the phrases' format: a quarter of the size, nearly the same sound).
     */
    static float[] pcm16(byte[] wav) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        if (wav.length < 12 || b.getInt(0) != 0x46464952 || b.getInt(8) != 0x45564157) {
            throw new IOException("not a WAV file");
        }
        int format = -1;
        int blockAlign = 0;
        int frames = -1;
        int at = 12;
        while (at + 8 <= wav.length) {
            int id = b.getInt(at);
            int size = b.getInt(at + 4);
            int body = at + 8;
            if (id == 0x20746d66) { // "fmt "
                format = b.getShort(body) & 0xffff;
                if ((b.getShort(body + 2) & 0xffff) != 1) throw new IOException("not mono");
                blockAlign = b.getShort(body + 12) & 0xffff;
            } else if (id == 0x74636166) { // "fact": the number of samples
                frames = b.getInt(body);
            } else if (id == 0x61746164) { // "data"
                int end = Math.min(wav.length, body + size);
                if (format == 1) {
                    float[] out = new float[(end - body) / 2];
                    for (int i = 0; i < out.length; i++) out[i] = b.getShort(body + 2 * i) / 32768f;
                    return out;
                }
                if (format == 0x11 && blockAlign > 4) return imaAdpcm(b, body, end, blockAlign, frames);
                throw new IOException("unsupported WAV format " + format);
            }
            at = body + size + (size & 1);
        }
        throw new IOException("no data chunk");
    }

    private static final int[] IMA_STEPS = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
            73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408,
            449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630,
            9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    };
    private static final int[] IMA_INDEX = {-1, -1, -1, -1, 2, 4, 6, 8};

    /**
     * Mono IMA ADPCM ("WAV IMA"): blocks of a 4-byte header (the first
     * sample and the step index) then two 4-bit samples per byte, low first.
     */
    private static float[] imaAdpcm(ByteBuffer b, int start, int end, int blockAlign, int frames) {
        int perBlock = (blockAlign - 4) * 2 + 1;
        int blocks = (end - start + blockAlign - 1) / blockAlign;
        int total = frames >= 0 ? frames : blocks * perBlock;
        float[] out = new float[total];
        int n = 0;
        for (int block = start; block + 4 <= end && n < total; block += blockAlign) {
            int predictor = b.getShort(block);
            int index = Math.max(0, Math.min(88, b.get(block + 2) & 0xff));
            out[n++] = predictor / 32768f;
            int stop = Math.min(end, block + blockAlign);
            for (int i = block + 4; i < stop && n < total; i++) {
                int bits = b.get(i) & 0xff;
                for (int half = 0; half < 2 && n < total; half++) {
                    int nibble = half == 0 ? bits & 0x0f : bits >> 4;
                    // The exact form of the classic shift-and-add (as ffmpeg decodes it).
                    int diff = ((2 * (nibble & 7) + 1) * IMA_STEPS[index]) >> 3;
                    predictor += (nibble & 8) != 0 ? -diff : diff;
                    predictor = Math.max(-32768, Math.min(32767, predictor));
                    index = Math.max(0, Math.min(88, index + IMA_INDEX[nibble & 7]));
                    out[n++] = predictor / 32768f;
                }
            }
        }
        return n == total ? out : java.util.Arrays.copyOf(out, n);
    }
}
