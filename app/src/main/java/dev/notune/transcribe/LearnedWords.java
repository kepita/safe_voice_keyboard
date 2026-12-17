package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * What the keyboard learns from your typing and dictations, for word
 * suggestions: only counters, never sentences. A word with how often it was
 * written, a pair "à la → maison" and a triple "je rentre → à", each with a
 * number; nothing records their order, a date, an app or the text they came
 * from.
 *
 * <ul>
 * <li>A word with a digit or @ is never kept (codes, phone numbers,
 * addresses), and a pair or triple is kept only between known words: in
 * the word list, in My words, or already written twice. A one-off name
 * isn't linked to its neighbours.</li>
 * <li>Every month all counts are halved and those below 1 dropped, so
 * what was written once is gone within a month.</li>
 * <li>At most 5,000 words, 20,000 pairs and 20,000 triples per data set
 * (EN and MULTI): the least used go first.</li>
 * <li>Hidden words (held on a suggestion: "Don't suggest") are never
 * suggested or learned again until brought back in Settings.</li>
 * </ul>
 *
 * <p>Kept in {@code suggestions.json}, encrypted ({@link SecureStore}) and
 * left out of backups.
 */
final class LearnedWords {
    private static final String TAG = "LearnedWords";
    static final String FILE = "suggestions.json";
    static final int MAX_WORDS = 5000;
    static final int MAX_PAIRS = 20000;
    static final int MAX_TRIPLES = 20000;
    static final long MONTH_MS = 30L * 24 * 60 * 60 * 1000;
    /** A new word is offered, and linked to its neighbours, once written this often. */
    static final int KNOWN_AFTER = 2;

    /** One data set's counters (EN, or the MULTI language). */
    static final class Data {
        /** Lower case → times written. */
        final Map<String, Integer> words = new HashMap<>();
        /** Lower case → the way it's written, when not all lower case (Marc, iPhone). */
        final Map<String, String> forms = new HashMap<>();
        /** Word (or "^" for a sentence start) → next word → count. */
        final Map<String, Map<String, Integer>> pairs = new HashMap<>();
        /** "Word word" → next word → count. */
        final Map<String, Map<String, Integer>> triples = new HashMap<>();

        int count(String lower) {
            Integer c = words.get(lower);
            return c == null ? 0 : c;
        }

        String form(String lower) {
            String f = forms.get(lower);
            return f == null ? lower : f;
        }

        Map<String, Integer> after(String prev) {
            return pairs.get(prev);
        }

        Map<String, Integer> after(String prev2, String prev1) {
            return triples.get(prev2 + " " + prev1);
        }
    }

    private static LearnedWords instance;
    private static final ScheduledExecutorService io = Executors.newSingleThreadScheduledExecutor();

    private final Map<String, Data> sets = new HashMap<>();
    private final Set<String> hidden = new HashSet<>();
    private long halvedAt;
    private boolean saveScheduled;

    /** The learned words, read from the file the first time. */
    static synchronized LearnedWords get(Context ctx) {
        if (instance == null) {
            String text = SecureStore.read(ctx, FILE);
            instance = new LearnedWords();
            if (text != null) {
                try {
                    instance.parse(new JSONObject(text));
                } catch (JSONException e) {
                    Log.w(TAG, "Could not read " + FILE, e);
                }
            }
            if (instance.halvedAt == 0) instance.halvedAt = System.currentTimeMillis();
        }
        return instance;
    }

    /** The learned words if already read, else null (and reading starts in the background). */
    static LearnedWords peek(Context ctx) {
        synchronized (LearnedWords.class) {
            if (instance != null) return instance;
        }
        preload(ctx);
        return null;
    }

    /** Reads the file in the background, ready for the first suggestion. */
    static void preload(Context ctx) {
        Context app = ctx.getApplicationContext();
        io.execute(() -> get(app));
    }

    static String lower(String w) {
        return w.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
    }

    /** A word fit to keep: letters only (apostrophes and hyphens inside), no digit, no @. */
    static boolean keepable(String w) {
        if (w == null || w.isEmpty() || w.length() > 40) return false;
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            if (!Character.isLetter(c) && c != '\'' && c != '\u2019' && c != '-') return false;
        }
        return true;
    }

    synchronized Data data(String language) {
        return sets.computeIfAbsent(language, k -> new Data());
    }

    synchronized boolean isHidden(String word) {
        return hidden.contains(WordSuggest.norm(word));
    }

    synchronized Set<String> hiddenNorms() {
        return new HashSet<>(hidden);
    }

    synchronized List<String> hiddenWords() {
        List<String> out = new ArrayList<>(hidden);
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * {@code word} was written after {@code prev1} (and {@code prev2}), in
     * lower case, "^" for a sentence start, null or "" for none.
     * {@code known} says whether a word is in the list or My words.
     */
    synchronized void learn(String language, String prev2, String prev1, String word, boolean atStart,
                            Predicate<String> known) {
        if (!keepable(word)) return;
        halveIfDue(System.currentTimeMillis());
        Data d = data(language);
        String lw = lower(word);
        if (hidden.contains(WordSuggest.norm(word))) return;
        boolean wasKnown = known.test(word) || d.count(lw) >= KNOWN_AFTER;
        d.words.merge(lw, 1, Integer::sum);
        // A capital that isn't just the sentence's start: a name (Marc), iPhone.
        boolean capital = false;
        for (int i = atStart ? 1 : 0; i < word.length(); i++) {
            if (Character.isUpperCase(word.charAt(i))) capital = true;
        }
        if (capital) d.forms.put(lw, word);
        if (!wasKnown || prev1 == null || prev1.isEmpty()) {
            trim(d);
            return;
        }
        boolean p1ok = "^".equals(prev1) || (keepable(prev1) && (known.test(prev1) || d.count(prev1) >= KNOWN_AFTER));
        if (p1ok) {
            d.pairs.computeIfAbsent(prev1, k -> new HashMap<>()).merge(lw, 1, Integer::sum);
            boolean p2ok = prev2 != null && !prev2.isEmpty() && !"^".equals(prev1)
                    && ("^".equals(prev2) || (keepable(prev2) && (known.test(prev2) || d.count(prev2) >= KNOWN_AFTER)));
            if (p2ok) d.triples.computeIfAbsent(prev2 + " " + prev1, k -> new HashMap<>()).merge(lw, 1, Integer::sum);
        }
        trim(d);
    }

    /**
     * A dictated word turned out misheard (and was replaced): the count it
     * got from the dictation is taken back, with its pair and triple.
     */
    synchronized void unlearn(String language, String prev2, String prev1, String word) {
        Data d = sets.get(language);
        if (d == null || word == null || word.isEmpty()) return;
        String lw = lower(word);
        if (decrement(d.words, lw)) d.forms.remove(lw);
        if (prev1 == null || prev1.isEmpty()) return;
        decrementGram(d.pairs, prev1, lw);
        if (prev2 != null && !prev2.isEmpty() && !"^".equals(prev1)) decrementGram(d.triples, prev2 + " " + prev1, lw);
    }

    /** One less; true if it reached 0 and was removed. */
    private static boolean decrement(Map<String, Integer> m, String key) {
        Integer v = m.get(key);
        if (v == null) return false;
        if (v <= 1) {
            m.remove(key);
            return true;
        }
        m.put(key, v - 1);
        return false;
    }

    private static void decrementGram(Map<String, Map<String, Integer>> grams, String key, String next) {
        Map<String, Integer> m = grams.get(key);
        if (m == null) return;
        decrement(m, next);
        if (m.isEmpty()) grams.remove(key);
    }

    /** "Don't suggest": hidden, and taken out of everything learned. */
    synchronized void hide(String word) {
        String n = WordSuggest.norm(word);
        hidden.add(n);
        for (Data d : sets.values()) {
            for (Iterator<String> it = d.words.keySet().iterator(); it.hasNext(); ) {
                if (WordSuggest.norm(it.next()).equals(n)) it.remove();
            }
            d.forms.keySet().removeIf(k -> WordSuggest.norm(k).equals(n));
            removeWord(d.pairs, n);
            removeWord(d.triples, n);
        }
    }

    private static void removeWord(Map<String, Map<String, Integer>> grams, String n) {
        for (Iterator<Map.Entry<String, Map<String, Integer>>> it = grams.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Map<String, Integer>> e = it.next();
            boolean inKey = false;
            for (String part : e.getKey().split(" ")) {
                if (WordSuggest.norm(part).equals(n)) inKey = true;
            }
            if (inKey) {
                it.remove();
                continue;
            }
            e.getValue().keySet().removeIf(k -> WordSuggest.norm(k).equals(n));
            if (e.getValue().isEmpty()) it.remove();
        }
    }

    synchronized void bringBack(Collection<String> words) {
        for (String w : words) hidden.remove(WordSuggest.norm(w));
    }

    /** Settings › Forget what was learned: words, pairs, triples and hidden words. */
    synchronized void forget() {
        sets.clear();
        hidden.clear();
        halvedAt = System.currentTimeMillis();
    }

    /** Every month: all counts halved, those below 1 dropped. */
    synchronized void halveIfDue(long now) {
        if (halvedAt == 0) {
            halvedAt = now;
            return;
        }
        while (now - halvedAt >= MONTH_MS) {
            halvedAt += MONTH_MS;
            for (Data d : sets.values()) {
                halve(d.words);
                d.forms.keySet().retainAll(d.words.keySet());
                halveGrams(d.pairs);
                halveGrams(d.triples);
            }
        }
    }

    private static void halve(Map<String, Integer> m) {
        for (Iterator<Map.Entry<String, Integer>> it = m.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Integer> e = it.next();
            int v = e.getValue() / 2;
            if (v < 1) it.remove();
            else e.setValue(v);
        }
    }

    private static void halveGrams(Map<String, Map<String, Integer>> grams) {
        for (Iterator<Map.Entry<String, Map<String, Integer>>> it = grams.entrySet().iterator(); it.hasNext(); ) {
            Map<String, Integer> m = it.next().getValue();
            halve(m);
            if (m.isEmpty()) it.remove();
        }
    }

    /** Over the limits: the least used go first. */
    private static void trim(Data d) {
        if (d.words.size() > MAX_WORDS) {
            dropLowest(d.words, d.words.size() - MAX_WORDS * 9 / 10);
            d.forms.keySet().retainAll(d.words.keySet());
        }
        trimGrams(d.pairs, MAX_PAIRS);
        trimGrams(d.triples, MAX_TRIPLES);
    }

    private static void dropLowest(Map<String, Integer> m, int n) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(m.entrySet());
        list.sort((a, b) -> Integer.compare(a.getValue(), b.getValue()));
        for (int i = 0; i < n && i < list.size(); i++) m.remove(list.get(i).getKey());
    }

    private static int size(Map<String, Map<String, Integer>> grams) {
        int n = 0;
        for (Map<String, Integer> m : grams.values()) n += m.size();
        return n;
    }

    private static void trimGrams(Map<String, Map<String, Integer>> grams, int max) {
        int n = size(grams);
        if (n <= max) return;
        List<String[]> all = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> e : grams.entrySet()) {
            for (Map.Entry<String, Integer> f : e.getValue().entrySet()) {
                all.add(new String[]{e.getKey(), f.getKey(), String.valueOf(f.getValue())});
            }
        }
        all.sort((a, b) -> Integer.compare(Integer.parseInt(a[2]), Integer.parseInt(b[2])));
        int drop = n - max * 9 / 10;
        for (int i = 0; i < drop; i++) {
            Map<String, Integer> m = grams.get(all.get(i)[0]);
            if (m == null) continue;
            m.remove(all.get(i)[1]);
            if (m.isEmpty()) grams.remove(all.get(i)[0]);
        }
    }

    /** Written a couple of seconds after the last change, in the background. */
    void saveSoon(Context ctx) {
        Context app = ctx.getApplicationContext();
        synchronized (this) {
            if (saveScheduled) return;
            saveScheduled = true;
        }
        io.schedule(() -> {
            String json;
            synchronized (LearnedWords.this) {
                saveScheduled = false;
                json = toJson().toString();
            }
            SecureStore.write(app, FILE, json);
        }, 2, TimeUnit.SECONDS);
    }

    // --- File ---------------------------------------------------------------------

    synchronized JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("v", 1);
            o.put("halved", halvedAt);
            o.put("hidden", new JSONArray(hiddenWords()));
            JSONObject s = new JSONObject();
            for (Map.Entry<String, Data> e : sets.entrySet()) {
                Data d = e.getValue();
                JSONObject j = new JSONObject();
                j.put("words", new JSONObject(new HashMap<String, Object>(d.words)));
                j.put("forms", new JSONObject(new HashMap<String, Object>(d.forms)));
                j.put("pairs", grams(d.pairs));
                j.put("triples", grams(d.triples));
                s.put(e.getKey(), j);
            }
            o.put("sets", s);
        } catch (JSONException e) {
            Log.w(TAG, "Could not write " + FILE, e);
        }
        return o;
    }

    private static JSONObject grams(Map<String, Map<String, Integer>> grams) throws JSONException {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, Map<String, Integer>> e : grams.entrySet()) {
            o.put(e.getKey(), new JSONObject(new HashMap<String, Object>(e.getValue())));
        }
        return o;
    }

    void parse(JSONObject o) {
        halvedAt = o.optLong("halved", 0);
        JSONArray h = o.optJSONArray("hidden");
        if (h != null) for (int i = 0; i < h.length(); i++) hidden.add(WordSuggest.norm(h.optString(i)));
        JSONObject s = o.optJSONObject("sets");
        if (s == null) return;
        for (Iterator<String> it = s.keys(); it.hasNext(); ) {
            String lang = it.next();
            JSONObject j = s.optJSONObject(lang);
            if (j == null) continue;
            Data d = data(lang);
            readCounts(j.optJSONObject("words"), d.words);
            JSONObject f = j.optJSONObject("forms");
            if (f != null) for (Iterator<String> k = f.keys(); k.hasNext(); ) {
                String key = k.next();
                d.forms.put(key, f.optString(key, key));
            }
            readGrams(j.optJSONObject("pairs"), d.pairs);
            readGrams(j.optJSONObject("triples"), d.triples);
        }
    }

    private static void readCounts(JSONObject o, Map<String, Integer> out) {
        if (o == null) return;
        for (Iterator<String> k = o.keys(); k.hasNext(); ) {
            String key = k.next();
            int v = o.optInt(key, 0);
            if (v > 0) out.put(key, v);
        }
    }

    private static void readGrams(JSONObject o, Map<String, Map<String, Integer>> out) {
        if (o == null) return;
        for (Iterator<String> k = o.keys(); k.hasNext(); ) {
            String key = k.next();
            Map<String, Integer> m = new HashMap<>();
            readCounts(o.optJSONObject(key), m);
            if (!m.isEmpty()) out.put(key, m);
        }
    }
}
