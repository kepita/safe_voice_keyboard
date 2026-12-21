package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The user's dictionary: words spelled their way ("My words", each with the
 * spellings the speech model writes instead, "heard as") and phrases that are
 * never written (removed, or replaced by another text).
 *
 * <p>Stored in {@code dictionary.json} in filesDir, on the phone only: the
 * backup rules leave it out, and metrics only count fixes, never the words.
 * The user can export it to a file of their choice and import one
 * ({@link #write}, {@link #read}, {@link #merge}).
 *
 * <p>{@link #apply} runs after every transcription as one find-and-replace:
 * matching ignores capitals and the spaces or hyphens between words ("Hoy
 * land", "Hoy-land" and "Hoyland" are the same), whole words only, longest
 * first. Each entry stores its languages (none = all languages); until voice
 * input has a language selection, the EN / MULTI switch picks the entries:
 * EN uses shared and English ones, MULTI shared ones and any entry that is
 * not English-only.
 */
final class Dictionary {
    private static final String TAG = "Dictionary";
    static final String FILE = "dictionary.json";
    static final String ENGLISH = "en";

    /** The choices for an entry's languages: the languages you can choose. */
    static final String[] LANGUAGES = Languages.OFFERED;

    /** A word spelled exactly as given, and the spellings it replaces. */
    static final class Word {
        String word;
        List<String> heardAs = new ArrayList<>();
        List<String> languages = new ArrayList<>();
    }

    /** A phrase never written: removed when {@code replacement} is empty. */
    static final class Never {
        String phrase;
        String replacement = "";
        List<String> languages = new ArrayList<>();
    }

    /** The whole dictionary, as stored. */
    static final class Data {
        final List<Word> words = new ArrayList<>();
        final List<Never> never = new ArrayList<>();
    }

    /** A text after the dictionary, and how many words it changed. */
    static final class Fixed {
        final String text;
        final int fixes;

        Fixed(String text, int fixes) {
            this.text = text;
            this.fixes = fixes;
        }
    }

    private Dictionary() {}

    // --- Storage ---------------------------------------------------------------------

    static Data load(Context ctx) {
        String text = SecureStore.read(ctx, FILE);
        if (text == null) return new Data();
        try {
            return parse(text);
        } catch (JSONException e) {
            Log.e(TAG, "Failed to read " + FILE, e);
            return new Data();
        }
    }

    static boolean save(Context ctx, Data data) {
        try {
            if (!SecureStore.write(ctx, FILE, toJson(data))) throw new IOException("write failed");
            synchronized (Dictionary.class) {
                cache.clear();
            }
            return true;
        } catch (IOException | JSONException e) {
            Log.e(TAG, "Failed to write " + FILE, e);
            return false;
        }
    }

    /** The dictionary from its JSON, as stored or exported; entries without text are skipped. */
    static Data parse(String json) throws JSONException {
        Data data = new Data();
        JSONObject root = new JSONObject(json);
        JSONArray words = root.optJSONArray("words");
        for (int i = 0; words != null && i < words.length(); i++) {
            JSONObject o = words.getJSONObject(i);
            Word w = new Word();
            w.word = o.optString("word").trim();
            w.heardAs = strings(o.optJSONArray("heard_as"));
            w.languages = strings(o.optJSONArray("languages"));
            if (!w.word.isEmpty()) data.words.add(w);
        }
        JSONArray never = root.optJSONArray("never");
        for (int i = 0; never != null && i < never.length(); i++) {
            JSONObject o = never.getJSONObject(i);
            Never n = new Never();
            n.phrase = o.optString("phrase").trim();
            n.replacement = o.optString("replacement").trim();
            n.languages = strings(o.optJSONArray("languages"));
            if (!n.phrase.isEmpty()) data.never.add(n);
        }
        return data;
    }

    /** The dictionary as JSON: the stored file, and the exported one. */
    static String toJson(Data data) throws JSONException {
        JSONArray words = new JSONArray();
        for (Word w : data.words) {
            words.put(new JSONObject()
                    .put("word", w.word)
                    .put("heard_as", new JSONArray(w.heardAs))
                    .put("languages", new JSONArray(w.languages)));
        }
        JSONArray never = new JSONArray();
        for (Never n : data.never) {
            never.put(new JSONObject()
                    .put("phrase", n.phrase)
                    .put("replacement", n.replacement)
                    .put("languages", new JSONArray(n.languages)));
        }
        JSONObject root = new JSONObject().put("version", 1)
                .put("words", words).put("never", never);
        return root.toString(1);
    }

    /** A separate copy, for Undo. */
    static Data copy(Data data) {
        try {
            return parse(toJson(data));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- Export and import -----------------------------------------------------------

    /** Files larger than this are not a dictionary. */
    static final int IMPORT_MAX_BYTES = 2 * 1024 * 1024;

    /** Writes an export file: the same JSON as the stored dictionary. */
    static void write(Data data, OutputStream out) throws IOException {
        try {
            out.write(toJson(data).getBytes(StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * Reads a file to import, with its entries merged by spelling (see
     * {@link #merge}). Throws if it isn't a dictionary: too large, not JSON,
     * or with neither a {@code words} nor a {@code never} list.
     */
    static Data read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bytes.write(buf, 0, n);
            if (bytes.size() > IMPORT_MAX_BYTES) throw new IOException("too large");
        }
        try {
            String json = bytes.toString("UTF-8");
            JSONObject root = new JSONObject(json);
            if (root.optJSONArray("words") == null && root.optJSONArray("never") == null) {
                throw new IOException("no words or never list");
            }
            Data clean = new Data();
            merge(clean, parse(json));
            return clean;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** What {@link #merge} changed. */
    static final class Merged {
        int wordsAdded;
        int phrasesAdded;
        int wordsUpdated;
    }

    /**
     * Adds {@code from}'s entries to {@code into}, matching by {@link #key}:
     * a new word or phrase is added; a word already there keeps its spelling
     * and languages and gains the new heard-as spellings; a phrase already
     * there is kept as it is. Nothing is removed.
     */
    static Merged merge(Data into, Data from) {
        Merged m = new Merged();
        Map<String, Word> words = new HashMap<>();
        for (Word w : into.words) words.putIfAbsent(key(w.word), w);
        for (Word w : from.words) {
            String k = key(w.word);
            if (k.isEmpty()) continue;
            Word have = words.get(k);
            boolean added = have == null;
            if (added) {
                have = new Word();
                have.word = w.word;
                have.languages = new ArrayList<>(w.languages);
                into.words.add(have);
                words.put(k, have);
                m.wordsAdded++;
            }
            Set<String> seen = new HashSet<>();
            seen.add(have.word.toLowerCase(Locale.ROOT));
            for (String h : have.heardAs) seen.add(h.toLowerCase(Locale.ROOT));
            boolean changed = false;
            for (String h : w.heardAs) {
                if (key(h).isEmpty() || !seen.add(h.toLowerCase(Locale.ROOT))) continue;
                have.heardAs.add(h);
                changed = true;
            }
            if (changed && !added) m.wordsUpdated++;
        }
        Set<String> phrases = new HashSet<>();
        for (Never n : into.never) phrases.add(key(n.phrase));
        for (Never n : from.never) {
            String k = key(n.phrase);
            if (k.isEmpty() || !phrases.add(k)) continue;
            Never copy = new Never();
            copy.phrase = n.phrase;
            copy.replacement = n.replacement;
            copy.languages = new ArrayList<>(n.languages);
            into.never.add(copy);
            m.phrasesAdded++;
        }
        return m;
    }

    private static List<String> strings(JSONArray a) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length(); i++) {
            String s = a.optString(i).trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    /**
     * Splits a list of spellings, as typed (commas) or dictated (each
     * dictation ends a sentence: "Hoy land. Goy land.").
     */
    static List<String> splitList(String text) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : text.split("[,;\\n]|[.!?\u2026](?=\\s|$)")) {
            s = s.trim().replaceAll("\\s+", " ");
            if (!s.isEmpty()) out.add(s);
        }
        return new ArrayList<>(out);
    }

    // --- Languages -------------------------------------------------------------------

    /** True if an entry with these languages (none = all) applies to {@code language}. */
    static boolean appliesTo(List<String> languages, String language) {
        return languages.isEmpty() || languages.contains(Languages.code(language));
    }

    /** Most words given to a speech model as a hint, and their total length. */
    static final int HINT_WORDS = 40;
    static final int HINT_CHARS = 400;

    /**
     * The dictionary hint: your words for {@code language} (those for all
     * languages and for it), the most recently added first, at most
     * {@link #HINT_WORDS} words and {@link #HINT_CHARS} letters in all. Speech
     * models that take a prompt (Whisper…) lean towards these spellings.
     */
    static List<String> hintWords(Data data, String language) {
        List<String> out = new ArrayList<>();
        int chars = 0;
        Set<String> seen = new HashSet<>();
        for (int i = data.words.size() - 1; i >= 0 && out.size() < HINT_WORDS; i--) {
            Word w = data.words.get(i);
            if (!appliesTo(w.languages, language)) continue;
            String word = w.word == null ? "" : w.word.trim();
            if (word.isEmpty() || !seen.add(word.toLowerCase(Locale.ROOT))) continue;
            if (chars + word.length() > HINT_CHARS) break;
            chars += word.length() + 2;
            out.add(word);
        }
        return out;
    }

    /** The language on the keyboard's language key. */
    static String languageNow(Context ctx) {
        return Languages.current(ctx);
    }

    /** A language's name in the phone's language, e.g. "Nederlands" → "Dutch". */
    static String languageName(String code) {
        String name = Locale.forLanguageTag(code).getDisplayLanguage();
        if (name.isEmpty()) return code;
        return name.substring(0, 1).toUpperCase(Locale.getDefault()) + name.substring(1);
    }

    // --- Language model instructions ------------------------------------------------

    /** Up to this many entries, the language model gets them all; above it, only those in the text. */
    static final int PROMPT_ALL_MAX = 100;

    /**
     * The dictionary's part of the Auto Fix and voice edit instructions, for
     * the language on the key: "" without entries. With up to
     * {@link #PROMPT_ALL_MAX} entries it is the same for every text, so the
     * model keeps it read with the instructions; above that only the entries
     * found in {@code text} go in ({@code text} null, when reading ahead: none).
     */
    static String promptBlock(Context ctx, String language, String text) {
        return promptBlock(load(ctx), language, text);
    }

    static String promptBlock(Data data, String language, String text) {
        List<Word> words = new ArrayList<>();
        for (Word w : data.words) {
            if (appliesTo(w.languages, language)) words.add(w);
        }
        List<Never> never = new ArrayList<>();
        for (Never n : data.never) {
            if (appliesTo(n.languages, language)) never.add(n);
        }
        if (words.size() + never.size() > PROMPT_ALL_MAX) {
            if (text == null) return "";
            words.removeIf(w -> !mentioned(text, w.word, w.heardAs));
            never.removeIf(n -> !mentioned(text, n.phrase, new ArrayList<>()));
        }
        StringBuilder sb = new StringBuilder();
        if (!words.isEmpty()) {
            sb.append("\n\nThe user's dictionary: always write these words exactly as spelled here, "
                    + "capitals included, also where the text has them misspelled or split into "
                    + "several words (in brackets, how they were transcribed before): ");
            for (int i = 0; i < words.size(); i++) {
                Word w = words.get(i);
                if (i > 0) sb.append("; ");
                sb.append(w.word);
                // Each other spelling once, and never the word itself again.
                java.util.Set<String> keys = new java.util.HashSet<>();
                keys.add(key(w.word));
                List<String> heard = new ArrayList<>();
                for (String h : w.heardAs) {
                    if (keys.add(key(h))) heard.add(h);
                }
                if (!heard.isEmpty()) sb.append(" (").append(String.join(", ", heard)).append(')');
            }
            sb.append('.');
        }
        if (!never.isEmpty()) {
            sb.append(words.isEmpty() ? "\n\n" : "\n").append("Never write these words or phrases: ");
            for (int i = 0; i < never.size(); i++) {
                Never n = never.get(i);
                if (i > 0) sb.append("; ");
                sb.append('"').append(n.phrase).append('"');
                if (n.replacement.isEmpty()) sb.append(" (leave it out)");
                else sb.append(" (write \"").append(n.replacement).append("\" instead)");
            }
            sb.append('.');
        }
        return sb.toString();
    }

    /** True if the word, or one of its other spellings, is in the text. */
    private static boolean mentioned(String text, String word, List<String> others) {
        List<String> phrases = new ArrayList<>(others);
        phrases.add(word);
        for (String phrase : phrases) {
            String key = key(phrase);
            if (key.isEmpty()) continue;
            Pattern p = Pattern.compile("(?<!" + LETTER + ")" + pattern(phrase, key) + "(?!" + LETTER + ")",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            if (p.matcher(text).find()) return true;
        }
        return false;
    }

    // --- Fixing texts ----------------------------------------------------------------

    private static final String LETTER = "[\\p{L}\\p{M}\\p{N}]";
    /** What may stand between the parts of a phrase: nothing, spaces, hyphens. */
    private static final String SEPARATORS = "[\\s\\-\u2010\u2011'\u2019]*";
    private static final Pattern PARTS = Pattern.compile(LETTER + "+");
    /** Phrases at least this long (in letters) match with spaces anywhere. */
    private static final int LOOSE_MIN = 4;

    /** The compiled find-and-replace for one switch position. */
    private static final class Compiled {
        final Pattern pattern;
        /** Matching key (letters only, lower case) → replacement; empty = remove. */
        final Map<String, String> replacements;

        Compiled(Pattern pattern, Map<String, String> replacements) {
            this.pattern = pattern;
            this.replacements = replacements;
        }
    }

    /** Cached per language; cleared on save. */
    private static final Map<String, Compiled> cache = new HashMap<>();
    private static long cachedStamp;

    /** Applies the dictionary to a transcription in {@code language} (the language on the key). */
    static Fixed apply(Context ctx, String text, String language) {
        if (text == null || text.isEmpty()) return new Fixed(text, 0);
        Compiled c = compiled(ctx, language);
        if (c == null) return new Fixed(text, 0);
        return apply(c, text);
    }

    private static synchronized Compiled compiled(Context ctx, String language) {
        File f = new File(ctx.getFilesDir(), FILE);
        long stamp = f.exists() ? f.lastModified() ^ (f.length() << 20) : 0;
        if (stamp != cachedStamp) {
            cache.clear();
            cachedStamp = stamp;
        }
        if (stamp == 0) return null;
        Compiled c = cache.get(language);
        if (c == null) {
            c = compile(load(ctx), language);
            cache.put(language, c);
        }
        return c.pattern == null ? null : c;
    }

    private static Compiled compile(Data data, String language) {
        Map<String, String> replacements = new HashMap<>();
        Map<String, String> patterns = new HashMap<>();
        // Never-write first: a word of My words wins over it on the same spelling.
        for (Never n : data.never) {
            if (!appliesTo(n.languages, language)) continue;
            String key = key(n.phrase);
            if (key.isEmpty()) continue;
            patterns.put(key, pattern(n.phrase, key));
            replacements.put(key, n.replacement);
        }
        for (Word w : data.words) {
            if (!appliesTo(w.languages, language)) continue;
            // The word itself fixes its capitals and spacing ("i phone" → "iPhone").
            String key = key(w.word);
            if (key.isEmpty()) continue;
            patterns.put(key, pattern(w.word, key));
            replacements.put(key, w.word);
            for (String heard : w.heardAs) {
                String k = key(heard);
                if (k.isEmpty()) continue;
                // Same letters as the word ("cool blue" for "Coolblue"): both
                // spellings match, which matters for short, strictly matched words.
                String p = pattern(heard, k);
                patterns.merge(k, p, (a, b) -> a.equals(b) ? a : a + "|" + b);
                replacements.put(k, w.word);
            }
        }
        if (patterns.isEmpty()) return new Compiled(null, replacements);
        // Longest first, so "hoy land" wins over "land" at the same place.
        List<String> keys = new ArrayList<>(patterns.keySet());
        keys.sort((a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
        StringBuilder re = new StringBuilder("(?<!" + LETTER + ")(?:");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) re.append('|');
            re.append(patterns.get(keys.get(i)));
        }
        re.append(")(?!" + LETTER + ")");
        Pattern p = Pattern.compile(re.toString(),
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        return new Compiled(p, replacements);
    }

    /** Matching key: the letters and digits only, in lower case. */
    static String key(String phrase) {
        StringBuilder sb = new StringBuilder();
        Matcher m = PARTS.matcher(phrase);
        while (m.find()) sb.append(m.group());
        return sb.toString().toLowerCase(Locale.ROOT);
    }

    /**
     * Longer phrases match with spaces or hyphens anywhere ("i phone" →
     * "iPhone", "Hoyland" → "Hoy land"); short ones only between their words.
     */
    private static String pattern(String phrase, String key) {
        return key.length() >= LOOSE_MIN ? loosePattern(key) : strictPattern(phrase);
    }

    /** The phrase's words in order, with or without spaces or hyphens between them. */
    private static String strictPattern(String phrase) {
        StringBuilder sb = new StringBuilder();
        Matcher m = PARTS.matcher(phrase.toLowerCase(Locale.ROOT));
        while (m.find()) {
            if (sb.length() > 0) sb.append(SEPARATORS);
            sb.append(m.group());
        }
        return sb.toString();
    }

    /** The letters in order, with or without spaces or hyphens anywhere between them. */
    private static String loosePattern(String key) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < key.length(); ) {
            int cp = key.codePointAt(i);
            if (sb.length() > 0) sb.append(SEPARATORS);
            sb.appendCodePoint(cp);
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    private static Fixed apply(Compiled c, String text) {
        Matcher m = c.pattern.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        int last = 0;
        int fixes = 0;
        boolean removed = false;
        // After removing the first word of a sentence, the next word gets its capital.
        boolean capitalizeNext = false;
        while (m.find()) {
            String found = m.group();
            String key = key(found);
            String replacement = c.replacements.get(key);
            if (replacement == null) continue;
            capitalizeNext = appendCapitalized(out, text.substring(last, m.start()), capitalizeNext);
            boolean sentenceStart = sentenceStart(text, m.start());
            if (replacement.isEmpty()) {
                removed = true;
                fixes++;
                if (sentenceStart) capitalizeNext = true;
            } else {
                String r = replacement;
                // A lower-case entry gets a capital at the start of a sentence;
                // one with capitals ("iPhone") is kept exactly.
                if ((sentenceStart || capitalizeNext) && r.equals(r.toLowerCase(Locale.ROOT))) {
                    r = r.substring(0, 1).toUpperCase(Locale.getDefault()) + r.substring(1);
                }
                capitalizeNext = false;
                if (!r.equals(found)) fixes++;
                out.append(r);
            }
            last = m.end();
        }
        if (fixes == 0) return new Fixed(text, 0);
        appendCapitalized(out, text.substring(last), capitalizeNext);
        String result = out.toString();
        if (removed) result = tidy(result);
        return new Fixed(result, fixes);
    }

    /** Appends a piece of text, giving its first letter a capital if asked; returns whether still pending. */
    private static boolean appendCapitalized(StringBuilder out, String piece, boolean capitalize) {
        if (!capitalize) {
            out.append(piece);
            return false;
        }
        for (int i = 0; i < piece.length(); i++) {
            char ch = piece.charAt(i);
            if (Character.isLetter(ch)) {
                out.append(piece, 0, i).append(Character.toUpperCase(ch)).append(piece, i + 1, piece.length());
                return false;
            }
        }
        out.append(piece);
        return true;
    }

    /** True if position {@code at} starts the text or a sentence. */
    private static boolean sentenceStart(String text, int at) {
        int i = at - 1;
        while (i >= 0 && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) i--;
        if (i < 0) return true;
        char ch = text.charAt(i);
        return ch == '.' || ch == '!' || ch == '?' || ch == '\u2026' || ch == '\n';
    }

    private static final Pattern SPACES = Pattern.compile("[ \\t]{2,}");
    private static final Pattern SPACE_BEFORE_MARK = Pattern.compile("[ \\t]+([,.])");
    private static final Pattern DOUBLE_COMMA = Pattern.compile(",(\\s*,)+");
    private static final Pattern COMMA_BEFORE_END = Pattern.compile(",\\s*([.!?\u2026])");
    private static final Pattern LEADING_MARKS = Pattern.compile("^[\\s,;:]+");
    private static final Pattern MARK_AFTER_END = Pattern.compile("([.!?\u2026])[ \\t]*[,;:]+");

    /** Cleans up after removals: doubled spaces, stray commas, a comma left at the start. */
    private static String tidy(String s) {
        s = SPACES.matcher(s).replaceAll(" ");
        s = SPACE_BEFORE_MARK.matcher(s).replaceAll("$1");
        s = DOUBLE_COMMA.matcher(s).replaceAll(",");
        s = COMMA_BEFORE_END.matcher(s).replaceAll("$1");
        s = MARK_AFTER_END.matcher(s).replaceAll("$1");
        s = LEADING_MARKS.matcher(s).replaceAll("");
        return s.trim();
    }
}
