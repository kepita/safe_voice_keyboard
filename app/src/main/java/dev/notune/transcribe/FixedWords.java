package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Add a fixed word": when letters typed over a dictated word make a word
 * the speech model got wrong, the keyboard offers to add it to the
 * dictionary, with the dictated spelling as "heard as", in the language of
 * the voice model that misheard it. A word said no to goes to the exclusion
 * list (dictionary_exclusions.json, on the phone only and left out of
 * backups), where a switch can still add it.
 */
final class FixedWords {
    private static final String TAG = "FixedWords";
    static final String EXCLUSIONS_FILE = "dictionary_exclusions.json";

    /** A word said no to, with how it was heard ("" for none) and its language. */
    static final class Excluded {
        final String word;
        final String heard;
        final String language;

        Excluded(String word, String heard, String language) {
            this.word = word;
            this.heard = heard;
            this.language = language;
        }
    }

    /**
     * What to offer: the word, and the heard-as spelling to save with it (""
     * for none). {@code known}: the word is in the dictionary already, and
     * only this new heard-as spelling is offered.
     */
    static final class Offer {
        final String word;
        final String heard;
        final String language;
        final boolean known;

        Offer(String word, String heard, String language) {
            this(word, heard, language, false);
        }

        Offer(String word, String heard, String language, boolean known) {
            this.word = word;
            this.heard = heard;
            this.language = language;
            this.known = known;
        }
    }

    private FixedWords() {}

    /**
     * Whether to offer {@code word}, typed over the dictated {@code heard}:
     * <ul>
     * <li>not when they only differ in capitals, spaces or hyphens, or the word
     * was said no to;</li>
     * <li>a word already in the dictionary for this language: only a new
     * heard-as spelling is offered, never a common word or one it has;</li>
     * <li>heard as a common word: never as heard-as (it would change that word
     * in every dictation): offered as a word to keep, unless the word is
     * common too (then it was a grammar fix, and nothing is offered).</li>
     * </ul>
     * {@code nameLike}: the word was typed with a capital inside a sentence,
     * so it is a name even if the list has it (Marc, Rose).
     */
    static Offer decide(Context ctx, String word, String heard, String language, boolean nameLike) {
        word = word.trim();
        heard = heard.trim().replaceAll("\\s+", " ");
        if (word.length() < 2 || heard.isEmpty() || !word.matches(".*\\p{L}.*")) return null;
        if (Dictionary.key(word).equals(Dictionary.key(heard))) return null;
        if (isExcluded(ctx, word)) return null;
        boolean heardCommon = CommonWords.isCommon(ctx, language, heard);
        Dictionary.Word have = entry(ctx, word, language);
        if (have != null) {
            if (heardCommon) return null;
            String key = Dictionary.key(heard);
            for (String h : have.heardAs) {
                if (Dictionary.key(h).equals(key)) return null;
            }
            return new Offer(have.word, heard, language, true);
        }
        if (heardCommon && !nameLike && CommonWords.isCommon(ctx, language, word)) return null;
        return new Offer(word, heardCommon ? "" : heard, language);
    }

    /** The dictionary's entry for this word in this language (or every language), or null. */
    private static Dictionary.Word entry(Context ctx, String word, String language) {
        String key = Dictionary.key(word);
        for (Dictionary.Word w : Dictionary.load(ctx).words) {
            if (Dictionary.key(w.word).equals(key)
                    && Dictionary.appliesTo(w.languages, Dictionary.ENGLISH.equals(language))) {
                return w;
            }
        }
        return null;
    }

    /**
     * Adds the word to My words. A word already there (for another
     * language) gets this language and heard-as too: one entry.
     */
    static boolean addToDictionary(Context ctx, String word, String heard, String language) {
        Dictionary.Data data = Dictionary.load(ctx);
        String key = Dictionary.key(word);
        Dictionary.Word have = null;
        for (Dictionary.Word w : data.words) {
            if (Dictionary.key(w.word).equals(key)) {
                have = w;
                break;
            }
        }
        if (have == null) {
            have = new Dictionary.Word();
            have.word = word;
            have.languages.add(language);
            data.words.add(have);
        } else if (!have.languages.isEmpty() && !have.languages.contains(language)) {
            have.languages.add(language);
        }
        if (!heard.isEmpty()) {
            boolean seen = heard.equalsIgnoreCase(have.word);
            for (String h : have.heardAs) seen |= h.equalsIgnoreCase(heard);
            if (!seen) have.heardAs.add(heard);
        }
        return Dictionary.save(ctx, data);
    }

    // --- The exclusion list ----------------------------------------------------------

    static List<Excluded> exclusions(Context ctx) {
        List<Excluded> out = new ArrayList<>();
        File f = new File(ctx.getFilesDir(), EXCLUSIONS_FILE);
        if (!f.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String word = o.optString("word").trim();
                if (!word.isEmpty()) {
                    out.add(new Excluded(word, o.optString("heard").trim(), o.optString("language").trim()));
                }
            }
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Could not read " + EXCLUSIONS_FILE, e);
        }
        return out;
    }

    static boolean isExcluded(Context ctx, String word) {
        String key = Dictionary.key(word);
        for (Excluded e : exclusions(ctx)) {
            if (Dictionary.key(e.word).equals(key)) return true;
        }
        return false;
    }

    /** Said no: not offered again, kept in the exclusion list. */
    static void exclude(Context ctx, String word, String heard, String language) {
        List<Excluded> list = exclusions(ctx);
        String key = Dictionary.key(word);
        for (Excluded e : list) {
            if (Dictionary.key(e.word).equals(key)) return;
        }
        list.add(new Excluded(word, heard, language));
        save(ctx, list);
    }

    /** The exclusion list's switch turned on: added after all, and off the list. */
    static void include(Context ctx, Excluded excluded) {
        addToDictionary(ctx, excluded.word, excluded.heard, excluded.language);
        List<Excluded> list = exclusions(ctx);
        String key = Dictionary.key(excluded.word);
        list.removeIf(e -> Dictionary.key(e.word).equals(key));
        save(ctx, list);
    }

    private static void save(Context ctx, List<Excluded> list) {
        try {
            JSONArray a = new JSONArray();
            for (Excluded e : list) {
                a.put(new JSONObject().put("word", e.word).put("heard", e.heard).put("language", e.language));
            }
            Files.write(new File(ctx.getFilesDir(), EXCLUSIONS_FILE).toPath(),
                    a.toString(1).getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Could not save " + EXCLUSIONS_FILE, e);
        }
    }

    /** A language's own name in the keyboard's language: "français", "anglais". */
    static String languageName(String language, Locale in) {
        String name = Locale.forLanguageTag(language).getDisplayLanguage(in);
        return name.isEmpty() ? language : name;
    }
}
