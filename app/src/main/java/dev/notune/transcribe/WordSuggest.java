package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Word suggestions while typing on the letters: words that start like the
 * one being typed, and close words for a slip of the finger, where a key
 * next to the right one costs less than a key far away.
 *
 * <p>The words come from {@code assets/suggest/{en,fr}_words.txt} (about
 * 50,000 each, with their frequency on the Zipf scale ×10; see
 * {@code tools/suggest/build_data.py}), read once in the background. The
 * score of a word is how common it is, plus 2 for one of the dictionary's
 * own words, minus 2.5 per unit of typing slip and 0.1 per letter still
 * missing, plus 1 for exactly the word typed.
 */
final class WordSuggest {
    private static final String TAG = "WordSuggest";

    /** One suggestion: the word as to be written, and whether it fixes a slip (and how big, in units). */
    static final class Suggestion {
        final String word;
        final boolean fix;
        final double score;
        final double cost;
        /** Letters of the word still to type (0: the typed letters make the whole word). */
        final int left;

        Suggestion(String word, boolean fix, double score) {
            this(word, fix, score, 0, 0);
        }

        Suggestion(String word, boolean fix, double score, double cost, int left) {
            this.word = word;
            this.fix = fix;
            this.score = score;
            this.cost = cost;
            this.left = left;
        }

        @Override
        public String toString() {
            return word + (fix ? "*" : "") + String.format(Locale.ROOT, " %.1f", score);
        }
    }

    // Slip costs, in units; each unit takes 2.5 off the score.
    static final double NEAR = 0.5;
    static final double OTHER = 1.0;
    static final double MISSING = 0.8;
    static final double EXTRA = 0.8;
    static final double SWAPPED = 0.6;
    static final double DOUBLED = 0.3;
    static final double UNIT = 2.5;
    static final double PER_MISSING_LETTER = 0.1;
    static final double EXACT = 1.0;
    static final double MY_WORD = 2.0;
    /** How common a dictionary word that isn't in the list counts as. */
    static final double MY_WORD_BASE = 3.0;
    /** l' + a word, for elisions not in the list (the common ones are: j'ai, c'est). */
    static final double ELISION_PENALTY = 2.0;
    static final int SHOWN = 3;
    /** Your own words: 1.5 × log2(1 + times written), at most this. */
    static final double YOURS_MAX = 4.0;
    /** Following the word(s) before, from the shipped pairs and triples: at most this. */
    static final double SHIPPED_CONTEXT = 6.0;
    /** Following them in what you wrote: 1.5 × log2(1 + 2 × triples + pairs), at most this. */
    static final double YOUR_CONTEXT = 5.0;
    static final double CONTEXT_MAX = 8.0;
    /** Next words: how common counts less, the words before count more. */
    static final double NEXT_FREQUENCY = 0.4;
    static final double NEXT_CONTEXT = 1.5;
    /** A real spoken word is only swapped for one that sounds at least this much like it. */
    static final double SOUND_ALIKE = 0.3;

    /** French elisions, typed as two parts: l' + homme. */
    private static final Set<String> FR_CLITICS = new HashSet<>(java.util.Arrays.asList(
            "l", "d", "j", "c", "qu", "n", "s", "m", "t", "jusqu", "lorsqu", "puisqu"));


    private static final Map<String, WordSuggest> loaded = new HashMap<>();
    private static final Set<String> loading = new HashSet<>();
    private static final ExecutorService loader = Executors.newSingleThreadExecutor();

    final String language;
    private final String[] words;
    private final String[] norms;
    /** The same without apostrophes: "jai" finds j'ai, "dont" finds don't. */
    private final String[] loose;
    /** Lower case, accents kept: the key for the pairs, triples and your counts. */
    private final String[] lowers;
    private final byte[] zipf;
    private final Map<Character, int[]> byFirst;
    private final Map<String, Integer> byNorm = new HashMap<>();
    /** Lower case (accents kept) → index, for the pairs and triples. */
    private final Map<String, Integer> byLower = new HashMap<>();
    /** Word (or "^") → followers, each (index << 32 | count); and their total. */
    private final Map<String, long[]> pairs = new HashMap<>();
    private final Map<String, Long> pairTotals = new HashMap<>();
    /** "Word word" → followers, the same way. */
    private final Map<String, long[]> triples = new HashMap<>();
    private final Map<String, Long> tripleTotals = new HashMap<>();

    WordSuggest(String language, List<String> lines) {
        this(language, lines, Collections.emptyList(), Collections.emptyList());
    }

    WordSuggest(String language, List<String> lines, List<String> pairLines, List<String> tripleLines) {
        this.language = language;
        List<String> w = new ArrayList<>();
        List<Byte> z = new ArrayList<>();
        for (String line : lines) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            try {
                z.add((byte) Math.min(127, Integer.parseInt(line.substring(tab + 1).trim())));
                w.add(line.substring(0, tab));
            } catch (NumberFormatException ignored) {
                // a broken line: skipped
            }
        }
        words = w.toArray(new String[0]);
        norms = new String[words.length];
        loose = new String[words.length];
        lowers = new String[words.length];
        zipf = new byte[words.length];
        Map<Character, List<Integer>> first = new HashMap<>();
        for (int i = 0; i < words.length; i++) {
            norms[i] = norm(words[i]);
            loose[i] = norms[i].replace("'", "");
            zipf[i] = z.get(i);
            if (norms[i].isEmpty()) continue;
            byNorm.putIfAbsent(norms[i], i);
            lowers[i] = LearnedWords.lower(words[i]);
            byLower.putIfAbsent(lowers[i], i);
            first.computeIfAbsent(norms[i].charAt(0), k -> new ArrayList<>()).add(i);
        }
        byFirst = new HashMap<>();
        for (Map.Entry<Character, List<Integer>> e : first.entrySet()) {
            int[] a = new int[e.getValue().size()];
            for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
            byFirst.put(e.getKey(), a);
        }
        readGrams(pairLines, pairs, pairTotals);
        readGrams(tripleLines, triples, tripleTotals);
    }

    /** "a b<TAB>count" lines: everything before the last word is the key. */
    private void readGrams(List<String> lines, Map<String, long[]> out, Map<String, Long> totals) {
        Map<String, List<Long>> m = new HashMap<>();
        for (String line : lines) {
            int tab = line.indexOf('\t');
            int space = tab < 0 ? -1 : line.lastIndexOf(' ', tab);
            if (space <= 0) continue;
            Integer idx = byLower.get(line.substring(space + 1, tab));
            if (idx == null) continue;
            long count;
            try {
                count = Long.parseLong(line.substring(tab + 1).trim());
            } catch (NumberFormatException e) {
                continue;
            }
            String key = line.substring(0, space);
            m.computeIfAbsent(key, k -> new ArrayList<>()).add(((long) idx << 32) | (count & 0xffffffffL));
            totals.merge(key, count, Long::sum);
        }
        for (Map.Entry<String, List<Long>> e : m.entrySet()) {
            long[] a = new long[e.getValue().size()];
            for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
            out.put(e.getKey(), a);
        }
    }

    /** A language's data set, or null (not loaded yet, or no data for it: only English and French have some). */
    static WordSuggest get(Context ctx, String language) {
        if (!"en".equals(language) && !"fr".equals(language)) return null;
        synchronized (loaded) {
            WordSuggest s = loaded.get(language);
            if (s != null || loading.contains(language)) return s;
            loading.add(language);
        }
        Context app = ctx.getApplicationContext();
        loader.execute(() -> {
            WordSuggest s = new WordSuggest(language, asset(app, language + "_words.txt"),
                    asset(app, language + "_pairs.txt"), asset(app, language + "_triples.txt"));
            synchronized (loaded) {
                loaded.put(language, s);
                loading.remove(language);
            }
        });
        return null;
    }

    private static List<String> asset(Context app, String name) {
        List<String> lines = new ArrayList<>();
        try (InputStream in = app.getAssets().open("suggest/" + name);
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) lines.add(line);
        } catch (IOException e) {
            Log.w(TAG, "No " + name, e);
        }
        return lines;
    }

    /** Lower case, accents off: "Été" and "ete" are the same. Apostrophes and hyphens stay. */
    static String norm(String s) {
        String d = Normalizer.normalize(s.toLowerCase(Locale.ROOT).replace('\u2019', '\''), Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) b.append(c);
        }
        return b.toString();
    }

    /**
     * How common {@code word} is, written exactly so (any case; accents and
     * apostrophes count), on the Zipf scale; -1 if the list doesn't have it.
     */
    double frequency(String word) {
        Integer i = byLower.get(LearnedWords.lower(word));
        return i == null ? -1 : zipf[i] / 10.0;
    }

    /**
     * Whether the list writes {@code word} with a capital (Tuesday, London):
     * null if it doesn't have it.
     */
    Boolean isName(String word) {
        Integer i = byLower.get(LearnedWords.lower(word));
        return i == null ? null : Character.isUpperCase(words[i].codePointAt(0));
    }

    /** True if {@code word} is in the list (any case and accents). */
    boolean knows(String word) {
        return byNorm.containsKey(norm(word));
    }

    /**
     * Up to three words for {@code typed} (the letters before the cursor),
     * best first. {@code myWords} are the dictionary's own words.
     */
    List<Suggestion> typing(String typed, KeyLayout layout, Collection<String> myWords) {
        return typing(null, null, typed, layout, myWords, null, Collections.emptySet());
    }

    /**
     * As above, after {@code prev2 prev1} (lower case; "^" for a sentence
     * start), with what you wrote ({@code mine}) and the hidden words.
     */
    List<Suggestion> typing(String prev2, String prev1, String typed, KeyLayout layout, Collection<String> myWords,
                            LearnedWords.Data mine, Set<String> hidden) {
        return typing(prev2, prev1, typed, layout, myWords, mine, hidden, SHOWN);
    }

    /** As above, up to {@code limit} words (the Speak screen's reply keys show five or six). */
    List<Suggestion> typing(String prev2, String prev1, String typed, KeyLayout layout, Collection<String> myWords,
                            LearnedWords.Data mine, Set<String> hidden, int limit) {
        return typing(prev2, prev1, typed, null, layout, myWords, mine, hidden, limit);
    }

    /**
     * As above, typed in the middle of a sentence, before {@code next} (the
     * word after the cursor, or null): words often followed by it count more
     * ("I wnt| to go" → want), as for a tapped word ({@link #touched}).
     */
    List<Suggestion> typing(String prev2, String prev1, String typed, String next, KeyLayout layout,
                            Collection<String> myWords, LearnedWords.Data mine, Set<String> hidden, int limit) {
        if (typed == null || typed.isEmpty()) return Collections.emptyList();
        Map<String, Double> context = context(prev2, prev1, mine);
        String nextLower = next == null || next.isEmpty() ? null : LearnedWords.lower(next);
        List<Suggestion> found = new ArrayList<>();
        collect(norm(typed), "", layout, myWords, mine, context, nextLower, found);
        // l'hom → l' + homme, for elided forms not in the list themselves
        int apos = typed.indexOf('\'') >= 0 ? typed.indexOf('\'') : typed.indexOf('\u2019');
        if ("fr".equals(language) && apos > 0 && apos < typed.length() - 1
                && FR_CLITICS.contains(norm(typed.substring(0, apos)))) {
            String clitic = typed.substring(0, apos + 1).replace('\u2019', '\'');
            List<Suggestion> after = new ArrayList<>();
            collect(norm(typed.substring(apos + 1)), clitic, layout, null, null, Collections.emptyMap(), nextLower, after);
            for (Suggestion s : after) {
                // Only before a vowel or h, and not on short words (j'à, j'au).
                String rest = norm(s.word.substring(clitic.length()));
                if (rest.length() >= 3 && "aeiouyh".indexOf(rest.charAt(0)) >= 0) {
                    found.add(new Suggestion(s.word, s.fix, s.score - ELISION_PENALTY, s.cost, s.left));
                }
            }
        }
        found.sort((x, y) -> Double.compare(y.score, x.score));
        List<Suggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Suggestion s : found) {
            String n = norm(s.word);
            if (hidden.contains(n) || !seen.add(n)) continue;
            out.add(s);
            if (out.size() == limit) break;
        }
        return out;
    }

    /**
     * Words to write next, after {@code prev2 prev1} (lower case; "^" alone
     * for a sentence start), best first: those that followed these words,
     * in the shipped pairs and triples and in what you wrote, then the most
     * common words to fill up.
     */
    List<Suggestion> next(String prev2, String prev1, int limit, Collection<String> myWords,
                          LearnedWords.Data mine, Set<String> hidden) {
        return next(prev2, prev1, null, limit, myWords, mine, hidden);
    }

    /**
     * As above, in the middle of a sentence, before {@code next} (the word
     * after the cursor, or null): of the words that follow the words before,
     * those often followed by it come first ("I | to go" → want). Only words
     * that fit after the words before: "eh bien" doesn't make "je eh".
     */
    List<Suggestion> next(String prev2, String prev1, String next, int limit, Collection<String> myWords,
                          LearnedWords.Data mine, Set<String> hidden) {
        if (prev1 == null || prev1.isEmpty()) prev1 = "^";
        Map<String, Double> context = context(prev2, prev1, mine);
        String nextLower = next == null || next.isEmpty() ? null : LearnedWords.lower(next);
        Set<String> dict = new HashSet<>();
        if (myWords != null) for (String w : myWords) dict.add(LearnedWords.lower(w));
        List<Suggestion> found = new ArrayList<>();
        for (String lw : context.keySet()) {
            Integer i = byLower.get(lw);
            String word = i != null ? words[i] : mine != null ? mine.form(lw) : lw;
            double f = i != null ? zipf[i] / 10.0 : 0;
            Double c = context.get(lw);
            double s = f * NEXT_FREQUENCY + yours(lw, mine, dict) + (c == null ? 0 : c) * NEXT_CONTEXT
                    + (nextLower == null ? 0 : followedBy(lw, nextLower) * NEXT_CONTEXT);
            found.add(new Suggestion(word, false, s));
        }
        found.sort((x, y) -> Double.compare(y.score, x.score));
        List<Suggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        seen.add(norm(prev1));
        if (nextLower != null) seen.add(norm(nextLower));
        for (Suggestion s : found) {
            String n = norm(s.word);
            if (hidden.contains(n) || !seen.add(n)) continue;
            out.add(s);
            if (out.size() == limit) return out;
        }
        for (int i = 0; i < words.length && out.size() < limit; i++) {
            String n = norms[i];
            if (n.length() < 2 && !"a".equals(n) && !"i".equals(n) && !"y".equals(n)) continue;
            if (hidden.contains(n) || !seen.add(n)) continue;
            out.add(new Suggestion(words[i], false, zipf[i] / 10.0 * NEXT_FREQUENCY));
        }
        return out;
    }

    /**
     * Other words for a misheard spoken word ({@code heard}, the last of a
     * dictation, after {@code prev2 prev1}): a spoken word can be wrong in
     * every letter and in its length, so the words before count most
     * (× 2), how common a word is a little (× 0.3), and how it sounds at
     * most 1. Empty when none beats the heard word itself by 1 point: then
     * it was probably right.
     */
    List<Suggestion> spoken(String prev2, String prev1, String heard, int limit, Collection<String> myWords,
                            LearnedWords.Data mine, Set<String> hidden) {
        if (heard == null || heard.isEmpty()) return Collections.emptyList();
        if (prev1 == null || prev1.isEmpty()) prev1 = "^";
        Map<String, Double> context = context(prev2, prev1, mine);
        Set<String> dict = new HashSet<>();
        if (myWords != null) for (String w : myWords) dict.add(LearnedWords.lower(w));
        String heardLower = LearnedWords.lower(heard);
        String heardSound = sound(heard, language);
        Set<String> candidates = new HashSet<>(context.keySet());
        candidates.add(heardLower);
        List<Suggestion> found = new ArrayList<>();
        double own = Double.NEGATIVE_INFINITY;
        // A real word is only swapped for one that sounds like it; a word
        // the list doesn't know may have been heard completely wrong.
        boolean real = knows(heard);
        for (String lw : candidates) {
            Integer i = byLower.get(lw);
            String word = i != null ? words[i] : lw.equals(heardLower) ? heard : mine != null ? mine.form(lw) : lw;
            double f = i != null ? zipf[i] / 10.0 : 0;
            Double c = context.get(lw);
            String s = sound(word, language);
            int longer = Math.max(1, Math.max(s.length(), heardSound.length()));
            double alike = Math.max(0, 1.0 - levenshtein(s, heardSound) / (double) longer);
            double score = (c == null ? 0 : c) * 2 + yours(lw, mine, dict) + f * 0.3 + alike;
            if (lw.equals(heardLower)) {
                own = score;
                continue;
            }
            if (real && alike < SOUND_ALIKE) continue;
            found.add(new Suggestion(word, true, score));
        }
        found.sort((x, y) -> Double.compare(y.score, x.score));
        if (found.isEmpty() || found.get(0).score - own < 1.0) return Collections.emptyList();
        List<Suggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Suggestion s : found) {
            String n = norm(s.word);
            if (hidden.contains(n) || !seen.add(n)) continue;
            out.add(s);
            if (out.size() == limit) break;
        }
        return out;
    }

    /** How many spellings close to a touched word are looked at. */
    static final int TOUCHED_NEAR = 12;
    /** How alike a touched word's others must sound (unless spelled close to it), and how much that counts. */
    static final double TOUCHED_ALIKE = 0.5;
    static final double TOUCHED_SOUND_WEIGHT = 2.0;
    /** Another form of the touched word (switch → switched): the same start, of at least this many letters. */
    static final int FORM_STEM = 4;
    static final double FORM_BONUS = 1.5;

    /**
     * Other words for a word the cursor is on ({@link TouchedWord}: tapped
     * or selected), after {@code prev2 prev1} and before {@code next}, best
     * first, never the word itself: words that often come there, sound like
     * it or are spelled close to it, scored as {@link #spoken} (the words
     * before × 2, how common × 0.3) but with how it sounds counting double,
     * plus how often a word is followed by {@code next}. Unlike {@link #spoken} there is no
     * bar to clear: the word was touched to be changed.
     */
    List<Suggestion> touched(String prev2, String prev1, String word, String next, KeyLayout layout, int limit,
                             Collection<String> myWords, LearnedWords.Data mine, Set<String> hidden) {
        if (word == null || word.isEmpty()) return Collections.emptyList();
        if (prev1 == null || prev1.isEmpty()) prev1 = "^";
        Map<String, Double> context = context(prev2, prev1, mine);
        Set<String> dict = new HashSet<>();
        if (myWords != null) for (String w : myWords) dict.add(LearnedWords.lower(w));
        String lower = LearnedWords.lower(word);
        String wordSound = sound(word, language);
        Map<String, String> candidates = new HashMap<>();
        for (String lw : context.keySet()) {
            Integer i = byLower.get(lw);
            candidates.put(lw, i != null ? words[i] : mine != null ? mine.form(lw) : lw);
        }
        // Spelled close to it (a slip, an accent) or another form of it
        // (switch → switched, switching): always worth showing.
        Set<String> near = new HashSet<>();
        for (Suggestion s : typing(prev2, prev1, word, layout, myWords, mine, hidden, TOUCHED_NEAR)) {
            String lw = LearnedWords.lower(s.word);
            candidates.putIfAbsent(lw, s.word);
            near.add(lw);
        }
        if (myWords != null) for (String w : myWords) candidates.putIfAbsent(LearnedWords.lower(w), w);
        String nextLower = next == null || next.isEmpty() ? null : LearnedWords.lower(next);
        List<Suggestion> found = new ArrayList<>();
        for (Map.Entry<String, String> e : candidates.entrySet()) {
            String lw = e.getKey();
            if (lw.equals(lower)) continue;
            String w = e.getValue();
            String sd = sound(w, language);
            int longer = Math.max(1, Math.max(sd.length(), wordSound.length()));
            double alike = Math.max(0, 1.0 - levenshtein(sd, wordSound) / (double) longer);
            // Only words that sound or are spelled like it: the words before
            // alone would offer any common word.
            if (alike < TOUCHED_ALIKE && !near.contains(lw)) continue;
            Integer i = byLower.get(lw);
            double f = i != null ? zipf[i] / 10.0 : 0;
            Double c = context.get(lw);
            double score = (c == null ? 0 : c) * 2 + yours(lw, mine, dict) + f * 0.3 + alike * TOUCHED_SOUND_WEIGHT
                    + (nextLower == null ? 0 : followedBy(lw, nextLower))
                    + (sameStem(norm(w), norm(word)) ? FORM_BONUS : 0);
            found.add(new Suggestion(w, true, score));
        }
        found.sort((x, y) -> Double.compare(y.score, x.score));
        List<Suggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Suggestion s : found) {
            String n = norm(s.word);
            if (hidden.contains(n) || !seen.add(n)) continue;
            out.add(s);
            if (out.size() == limit) break;
        }
        return out;
    }

    /** True if one word starts with the other, or both share a start of {@link #FORM_STEM} letters or more. */
    private static boolean sameStem(String a, String b) {
        int n = Math.min(a.length(), b.length());
        int i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i >= FORM_STEM || (i == n && n >= 3);
    }

    /**
     * The word right after the cursor, past spaces ("  to go" → "to"), when
     * typing in the middle of a sentence; null at the end of the text, or
     * when a mark comes first (". Next" is another sentence).
     */
    static String wordAfter(String after) {
        if (after == null) return null;
        java.util.regex.Matcher m = WORD_AFTER.matcher(after);
        return m.lookingAt() ? m.group(1) : null;
    }

    private static final java.util.regex.Pattern WORD_AFTER =
            java.util.regex.Pattern.compile("[ \\t]*(\\p{L}[\\p{L}'\u2019-]*)");

    /** At most this much, the word after the cursor lifts a word being typed. */
    static final double BEFORE_NEXT_MAX = 2.0;

    /**
     * What the word after the cursor adds to a word being typed: a little
     * ({@link #BEFORE_NEXT_MAX} at most, a quarter of the words before's
     * weight), enough to order the words your letters fit, never to bring in
     * one they hardly fit ("vai| au" stays vais, never gauche).
     */
    private double before(String lw, String nextLower) {
        return nextLower == null ? 0 : Math.min(BEFORE_NEXT_MAX, followedBy(lw, nextLower) / 4);
    }

    /** How strongly {@code lw} is followed by {@code nextLower} in the shipped pairs, as the context counts it. */
    private double followedBy(String lw, String nextLower) {
        long[] followers = pairs.get(lw);
        Long total = pairTotals.get(lw);
        Integer j = byLower.get(nextLower);
        if (followers == null || total == null || total == 0 || j == null) return 0;
        for (long f : followers) {
            if ((int) (f >>> 32) == j) {
                return Math.min(CONTEXT_MAX, SHIPPED_CONTEXT * Math.sqrt(0.7 * (f & 0xffffffffL) / (double) total));
            }
        }
        return 0;
    }

    /**
     * How a word sounds, roughly: silent letters dropped and spellings of
     * one sound folded, so "méson" and "maison" both give "mezon".
     */
    static String sound(String word, String language) {
        String s = norm(word).replaceAll("[^a-z]", "");
        if ("fr".equals(language)) {
            s = s.replace("eau", "o").replace("au", "o")
                    .replace("ai", "e").replace("ei", "e")
                    .replaceAll("(er|ez|et)$", "e")
                    .replace("ph", "f")
                    .replaceAll("qu|ck|c(?=[aou])", "k")
                    .replaceAll("(?<=[aeiouy])s(?=[aeiouy])", "z")
                    .replaceAll("[stxdp]$", "")
                    .replaceAll("e$", "");
        } else {
            s = s.replace("ph", "f").replace("wh", "w").replace("ck", "k")
                    .replaceAll("(ey|ay)$", "a")
                    .replaceAll("(ew|ou|oo)$", "u")
                    .replaceAll("e$", "");
        }
        return s.replaceAll("(.)\\1+", "$1");
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int sub = prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                cur[j] = Math.min(sub, Math.min(prev[j] + 1, cur[j - 1] + 1));
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()];
    }

    /** Your own words: written often, or in My words. */
    private static double yours(String lw, LearnedWords.Data mine, Set<String> dict) {
        double y = 0;
        if (mine != null) {
            int c = mine.count(lw);
            if (c > 0) y = Math.min(YOURS_MAX, 1.5 * Math.log(1 + c) / Math.log(2));
        }
        if (dict != null && dict.contains(lw)) y += MY_WORD;
        return y;
    }

    /**
     * How well each word follows {@code prev2 prev1}, lower case → points:
     * the shipped pairs and triples by their share of what follows (a
     * triple counts fully, a pair 0.7), plus what you wrote.
     */
    Map<String, Double> context(String prev2, String prev1, LearnedWords.Data mine) {
        Map<String, Double> out = new HashMap<>();
        if (prev1 == null || prev1.isEmpty()) return out;
        Map<String, Double> share = new HashMap<>();
        addShares(pairs.get(prev1), pairTotals.get(prev1), 0.7, share);
        if (prev2 != null && !prev2.isEmpty() && !"^".equals(prev1)) {
            String key = prev2 + " " + prev1;
            addShares(triples.get(key), tripleTotals.get(key), 1.0, share);
        }
        for (Map.Entry<String, Double> e : share.entrySet()) {
            out.put(e.getKey(), SHIPPED_CONTEXT * Math.sqrt(e.getValue()));
        }
        if (mine != null) {
            Map<String, Integer> p = mine.after(prev1);
            Map<String, Integer> t = prev2 == null || prev2.isEmpty() || "^".equals(prev1) ? null : mine.after(prev2, prev1);
            Set<String> keys = new HashSet<>();
            if (p != null) keys.addAll(p.keySet());
            if (t != null) keys.addAll(t.keySet());
            for (String k : keys) {
                int pc = p == null || p.get(k) == null ? 0 : p.get(k);
                int tc = t == null || t.get(k) == null ? 0 : t.get(k);
                double v = Math.min(YOUR_CONTEXT, 1.5 * Math.log(1 + 2.0 * tc + pc) / Math.log(2));
                out.merge(k, v, Double::sum);
            }
        }
        out.replaceAll((k, v) -> Math.min(CONTEXT_MAX, v));
        return out;
    }

    private void addShares(long[] followers, Long total, double weight, Map<String, Double> share) {
        if (followers == null || total == null || total == 0) return;
        for (long f : followers) {
            String lw = lowers[(int) (f >>> 32)];
            double s = weight * (f & 0xffffffffL) / (double) total;
            share.merge(lw, s, Math::max);
        }
    }

    /** Every candidate for {@code a} (normalized), its word written after {@code prefix}. */
    private void collect(String a, String prefix, KeyLayout layout, Collection<String> myWords,
                         LearnedWords.Data mine, Map<String, Double> context, String nextLower,
                         List<Suggestion> found) {
        int len = a.length();
        if (len == 0) return;
        double budget = len <= 2 ? 0 : len <= 4 ? 1.0 : 2.0;
        Map<Character, float[]> pos = layout.positions;

        boolean noApostrophe = a.indexOf('\'') < 0;
        char c0 = a.charAt(0);
        List<Character> firsts = new ArrayList<>();
        firsts.add(c0);
        if (budget > 0) {
            for (Character c : pos.keySet()) {
                if (c != c0 && near(pos, c0, c)) firsts.add(c);
            }
        }
        Set<String> dict = new HashSet<>();
        if (myWords != null) for (String w : myWords) dict.add(LearnedWords.lower(w));
        for (char f : firsts) {
            int[] list = byFirst.get(f);
            if (list == null) continue;
            for (int i : list) {
                String b = noApostrophe ? loose[i] : norms[i];
                if (!b.startsWith(a) && budget == 0) continue;
                String lw = lowers[i];
                Double c = context.get(lw);
                double bonus = yours(lw, mine, null) + (c == null ? 0 : c) + before(lw, nextLower);
                Suggestion s = score(a, budget, pos, words[i], b, zipf[i] / 10.0, bonus);
                if (s != null) found.add(prefix.isEmpty() ? s : new Suggestion(prefix + s.word, s.fix, s.score, s.cost, s.left));
            }
        }
        // My words, and words you've written often that aren't in the list.
        Set<String> extra = new HashSet<>();
        if (myWords != null) extra.addAll(myWords);
        if (mine != null) {
            for (Map.Entry<String, Integer> e : mine.words.entrySet()) {
                if (e.getValue() >= LearnedWords.KNOWN_AFTER && !byLower.containsKey(e.getKey())) {
                    extra.add(mine.form(e.getKey()));
                }
            }
        }
        for (String w : extra) {
            String n = norm(w);
            if (noApostrophe) n = n.replace("'", "");
            if (n.isEmpty() || !(n.charAt(0) == c0 || (budget > 0 && near(pos, c0, n.charAt(0))))) continue;
            String lw = LearnedWords.lower(w);
            Integer i = byNorm.get(norm(w));
            Double c = context.get(lw);
            double base = i != null ? zipf[i] / 10.0 : dict.contains(lw) ? MY_WORD_BASE : 0;
            Suggestion s = score(a, budget, pos, w, n, base, yours(lw, mine, dict) + (c == null ? 0 : c)
                    + before(lw, nextLower));
            if (s != null) found.add(s);
        }
    }

    private static Suggestion score(String a, double budget, Map<Character, float[]> pos,
                                     String word, String b, double frequency, double bonus) {
        int len = a.length();
        double cost;
        int missing;
        if (b.startsWith(a)) {
            cost = 0;
            missing = b.length() - len;
        } else {
            if (budget == 0 || b.length() < len - (int) (budget / EXTRA)) return null;
            double[] best = prefixCost(a, b, budget, pos);
            if (best == null) return null;
            cost = best[0];
            missing = (int) best[1];
        }
        double s = frequency + bonus - UNIT * cost - PER_MISSING_LETTER * missing;
        if (cost == 0 && missing == 0 && (frequency > 0 || bonus > 0)) s += EXACT;
        return new Suggestion(word, cost > 0, s, cost, missing);
    }

    /**
     * The cheapest way to type {@code b}'s start ({@code a}'s length, one
     * letter more or less) as {@code a}: {cost, letters of b left}, or null
     * above the budget.
     */
    static double[] prefixCost(String a, String b, double budget, Map<Character, float[]> pos) {
        int n = a.length();
        int m = Math.min(b.length(), n + 1);
        double[][] d = new double[n + 1][m + 1];
        for (int j = 0; j <= m; j++) d[0][j] = j * MISSING;
        for (int i = 1; i <= n; i++) {
            d[i][0] = i * EXTRA;
            double rowMin = d[i][0];
            char x = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                char y = b.charAt(j - 1);
                double sub = x == y ? 0 : near(pos, x, y) ? NEAR : OTHER;
                double v = d[i - 1][j - 1] + sub;
                v = Math.min(v, d[i - 1][j] + (i > 1 && a.charAt(i - 2) == x ? DOUBLED : EXTRA));
                v = Math.min(v, d[i][j - 1] + (j > 1 && b.charAt(j - 2) == y ? DOUBLED : MISSING));
                if (i > 1 && j > 1 && x == b.charAt(j - 2) && a.charAt(i - 2) == y) {
                    v = Math.min(v, d[i - 2][j - 2] + SWAPPED);
                }
                d[i][j] = v;
                rowMin = Math.min(rowMin, v);
            }
            if (rowMin > budget) return null;
        }
        double best = Double.MAX_VALUE;
        int at = -1;
        for (int k = Math.max(1, n - 1); k <= m; k++) {
            if (d[n][k] < best) {
                best = d[n][k];
                at = k;
            }
        }
        if (at < 0 || best > budget + 1e-9) return null;
        return new double[]{best, b.length() - at};
    }

    private static boolean near(Map<Character, float[]> pos, char a, char b) {
        float[] p = pos.get(a);
        float[] q = pos.get(b);
        if (p == null || q == null) return false;
        double dx = p[0] - q[0];
        double dy = p[1] - q[1];
        return Math.sqrt(dx * dx + dy * dy) < 1.6;
    }
}
