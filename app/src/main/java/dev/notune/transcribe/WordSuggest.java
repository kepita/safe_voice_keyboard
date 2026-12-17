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

    /** One suggestion: the word as to be written, and whether it fixes a slip. */
    static final class Suggestion {
        final String word;
        final boolean fix;
        final double score;

        Suggestion(String word, boolean fix, double score) {
            this.word = word;
            this.fix = fix;
            this.score = score;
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

    /** French elisions, typed as two parts: l' + homme. */
    private static final Set<String> FR_CLITICS = new HashSet<>(java.util.Arrays.asList(
            "l", "d", "j", "c", "qu", "n", "s", "m", "t", "jusqu", "lorsqu", "puisqu"));

    private static final String[] AZERTY = {"azertyuiop", "qsdfghjklm", "wxcvbn'"};
    private static final String[] QWERTY = {"qwertyuiop", "asdfghjkl'", "zxcvbnm"};
    private static final Map<Character, float[]> AZERTY_POS = positions(AZERTY);
    private static final Map<Character, float[]> QWERTY_POS = positions(QWERTY);

    private static final Map<String, WordSuggest> loaded = new HashMap<>();
    private static final Set<String> loading = new HashSet<>();
    private static final ExecutorService loader = Executors.newSingleThreadExecutor();

    final String language;
    private final String[] words;
    private final String[] norms;
    /** The same without apostrophes: "jai" finds j'ai, "dont" finds don't. */
    private final String[] loose;
    private final byte[] zipf;
    private final Map<Character, int[]> byFirst;
    private final Map<String, Integer> byNorm = new HashMap<>();

    WordSuggest(String language, List<String> lines) {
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
        zipf = new byte[words.length];
        Map<Character, List<Integer>> first = new HashMap<>();
        for (int i = 0; i < words.length; i++) {
            norms[i] = norm(words[i]);
            loose[i] = norms[i].replace("'", "");
            zipf[i] = z.get(i);
            if (norms[i].isEmpty()) continue;
            byNorm.putIfAbsent(norms[i], i);
            first.computeIfAbsent(norms[i].charAt(0), k -> new ArrayList<>()).add(i);
        }
        byFirst = new HashMap<>();
        for (Map.Entry<Character, List<Integer>> e : first.entrySet()) {
            int[] a = new int[e.getValue().size()];
            for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
            byFirst.put(e.getKey(), a);
        }
    }

    /** The data set for EN or the MULTI language, or null (not loaded yet, or no data for it). */
    static WordSuggest get(Context ctx, String language) {
        if (!"en".equals(language) && !"fr".equals(language)) return null;
        synchronized (loaded) {
            WordSuggest s = loaded.get(language);
            if (s != null || loading.contains(language)) return s;
            loading.add(language);
        }
        Context app = ctx.getApplicationContext();
        loader.execute(() -> {
            List<String> lines = new ArrayList<>();
            try (InputStream in = app.getAssets().open("suggest/" + language + "_words.txt");
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) lines.add(line);
            } catch (IOException e) {
                Log.w(TAG, "No word list for " + language, e);
            }
            WordSuggest s = new WordSuggest(language, lines);
            synchronized (loaded) {
                loaded.put(language, s);
                loading.remove(language);
            }
        });
        return null;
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

    /** True if {@code word} is in the list (any case and accents). */
    boolean knows(String word) {
        return byNorm.containsKey(norm(word));
    }

    /**
     * Up to three words for {@code typed} (the letters before the cursor),
     * best first. {@code myWords} are the dictionary's own words.
     */
    List<Suggestion> typing(String typed, boolean qwerty, Collection<String> myWords) {
        if (typed == null || typed.isEmpty()) return Collections.emptyList();
        List<Suggestion> found = new ArrayList<>();
        collect(norm(typed), "", qwerty, myWords, found);
        // l'hom → l' + homme, for elided forms not in the list themselves
        int apos = typed.indexOf('\'') >= 0 ? typed.indexOf('\'') : typed.indexOf('\u2019');
        if ("fr".equals(language) && apos > 0 && apos < typed.length() - 1
                && FR_CLITICS.contains(norm(typed.substring(0, apos)))) {
            String clitic = typed.substring(0, apos + 1).replace('\u2019', '\'');
            List<Suggestion> after = new ArrayList<>();
            collect(norm(typed.substring(apos + 1)), clitic, qwerty, null, after);
            for (Suggestion s : after) {
                // Only before a vowel or h, and not on short words (j'à, j'au).
                String rest = norm(s.word.substring(clitic.length()));
                if (rest.length() >= 3 && "aeiouyh".indexOf(rest.charAt(0)) >= 0) {
                    found.add(new Suggestion(s.word, s.fix, s.score - ELISION_PENALTY));
                }
            }
        }
        found.sort((x, y) -> Double.compare(y.score, x.score));
        List<Suggestion> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Suggestion s : found) {
            if (!seen.add(norm(s.word))) continue;
            out.add(s);
            if (out.size() == SHOWN) break;
        }
        return out;
    }

    /** Every candidate for {@code a} (normalized), its word written after {@code prefix}. */
    private void collect(String a, String prefix, boolean qwerty, Collection<String> myWords,
                         List<Suggestion> found) {
        int len = a.length();
        if (len == 0) return;
        double budget = len <= 2 ? 0 : len <= 4 ? 1.0 : 2.0;
        Map<Character, float[]> pos = qwerty ? QWERTY_POS : AZERTY_POS;

        boolean noApostrophe = a.indexOf('\'') < 0;
        char c0 = a.charAt(0);
        List<Character> firsts = new ArrayList<>();
        firsts.add(c0);
        if (budget > 0) {
            for (Character c : pos.keySet()) {
                if (c != c0 && near(pos, c0, c)) firsts.add(c);
            }
        }
        for (char f : firsts) {
            int[] list = byFirst.get(f);
            if (list == null) continue;
            for (int i : list) {
                Suggestion s = score(a, budget, pos, words[i], noApostrophe ? loose[i] : norms[i], zipf[i] / 10.0, 0);
                if (s != null) found.add(prefix.isEmpty() ? s : new Suggestion(prefix + s.word, s.fix, s.score));
            }
        }
        if (myWords != null) {
            for (String w : myWords) {
                String n = norm(w);
                if (noApostrophe) n = n.replace("'", "");
                if (n.isEmpty() || !(n.charAt(0) == c0 || (budget > 0 && near(pos, c0, n.charAt(0))))) continue;
                Integer i = byNorm.get(norm(w));
                Suggestion s = score(a, budget, pos, w, n, i == null ? MY_WORD_BASE : zipf[i] / 10.0, MY_WORD);
                if (s != null) found.add(s);
            }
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
        return new Suggestion(word, cost > 0, s);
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

    /** Key centres in key widths: rows of ten, the third after a 1.5-wide shift key. */
    private static Map<Character, float[]> positions(String[] rows) {
        Map<Character, float[]> out = new HashMap<>();
        for (int r = 0; r < rows.length; r++) {
            float start = r == 2 ? 1.5f : 0f;
            for (int k = 0; k < rows[r].length(); k++) {
                out.put(rows[r].charAt(k), new float[]{start + k + 0.5f, r});
            }
        }
        return out;
    }
}
