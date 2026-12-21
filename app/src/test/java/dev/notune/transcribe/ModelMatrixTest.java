package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.json.JSONObject;
import org.junit.Test;

/** Transcription A/B's results: per model, whichever side it was on and whatever app version ran it. */
public class ModelMatrixTest {

    private static final String PARAKEET = "builtin";
    private static final String WHISPER = "whisper-large-v3-turbo-Q8_0.gguf";
    private static final String NEMOTRON = "nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf";
    private static final String NO_PHRASE = "builtin · no phrase";

    private static JSONObject ab(String a, String b, String picked, double aSecs, double bSecs, double recSecs) {
        try {
            JSONObject e = new JSONObject();
            e.put("type", "ab_transcribe");
            e.put("a_model", a);
            e.put("b_model", b);
            e.put("picked", picked);
            if (!Double.isNaN(aSecs)) e.put("a_s", aSecs);
            if (!Double.isNaN(bSecs)) e.put("b_s", bSecs);
            e.put("rec_s", recSecs);
            e.put("version", "0.28.0");
            return e;
        } catch (Exception x) {
            throw new AssertionError(x);
        }
    }

    @Test
    public void aModelCountsTheSameOnEitherSide() {
        List<JSONObject> events = new ArrayList<>();
        events.add(ab(PARAKEET, WHISPER, "a", 0.4, 1.3, 2));   // Parakeet as A wins
        events.add(ab(WHISPER, PARAKEET, "b", 1.2, 0.5, 2));   // Parakeet as B wins
        events.add(ab(WHISPER, PARAKEET, "a", 1.1, 0.4, 9));   // Whisper as A wins
        ModelMatrix m = ModelMatrix.of(events);
        ModelMatrix.Row p = m.row(PARAKEET), w = m.row(WHISPER);
        assertEquals(3, p.dictations);
        assertEquals(2, p.won);
        assertEquals(1, p.lost);
        assertEquals(3, w.dictations);
        assertEquals(1, w.won);
        assertEquals(2, w.lost);
        ModelMatrix.Versus v = m.versus(WHISPER, PARAKEET);
        assertEquals(2, v.winsOf(PARAKEET));
        assertEquals(1, v.winsOf(WHISPER));
        assertEquals(1, m.pairs.size());
    }

    @Test
    public void sameAndNeither() {
        List<JSONObject> events = new ArrayList<>();
        events.add(ab(PARAKEET, NEMOTRON, "same", 0.4, 0.6, 1));
        events.add(ab(PARAKEET, NEMOTRON, "neither", 0.4, 0.6, 1));
        events.add(ab(NEMOTRON, PARAKEET, "a", 0.6, 0.4, 1));
        ModelMatrix m = ModelMatrix.of(events);
        ModelMatrix.Row p = m.row(PARAKEET), n = m.row(NEMOTRON);
        // The same text counts as kept for both; neither for none.
        assertEquals(1, p.kept());
        assertEquals(2, n.kept());
        assertEquals(1, p.neither);
        assertEquals(1, p.lost);
        assertEquals(1.0 / 3, p.keptRate(), 1e-9);
        assertEquals(2.0 / 3, n.keptRate(), 1e-9);
        ModelMatrix.Versus v = m.versus(PARAKEET, NEMOTRON);
        assertEquals(1, v.same);
        assertEquals(1, v.neither);
        assertEquals(3, v.runs());
    }

    @Test
    public void times() {
        List<JSONObject> events = new ArrayList<>();
        events.add(ab(PARAKEET, WHISPER, "a", 0.3, 1.0, 1));
        events.add(ab(PARAKEET, WHISPER, "a", 0.5, 2.0, 1));
        events.add(ab(PARAKEET, WHISPER, "a", 0.4, Double.NaN, 1)); // B gave no time: left out of B's
        events.add(ab(PARAKEET, WHISPER, "a", 0.6, 3.0, 1));
        ModelMatrix m = ModelMatrix.of(events);
        assertEquals(0.45, m.row(PARAKEET).median(), 1e-9);
        assertEquals(0.45, m.row(PARAKEET).average(), 1e-9);
        assertEquals(2.0, m.row(WHISPER).median(), 1e-9);
        assertEquals(2.0, m.row(WHISPER).average(), 1e-9);
        assertEquals(3, m.row(WHISPER).secs.size());
    }

    @Test
    public void shortDictationsApart() {
        List<JSONObject> events = new ArrayList<>();
        events.add(ab(PARAKEET, NO_PHRASE, "a", 0.5, 0.4, 2));   // short: the phrase won
        events.add(ab(PARAKEET, NO_PHRASE, "a", 0.5, 0.4, 3.9));
        events.add(ab(PARAKEET, NO_PHRASE, "b", 0.9, 0.8, 12));  // long: the same model without it
        ModelMatrix m = ModelMatrix.of(events);
        ModelMatrix.Row p = m.row(PARAKEET), np = m.row(NO_PHRASE);
        assertEquals(2, p.shortDictations);
        assertEquals(2, p.shortKept);
        assertEquals(0, np.shortKept);
        assertEquals(1, np.kept());
        // A variant is its own entry, beside the model.
        assertEquals(2, m.rows.size());
    }

    @Test
    public void otherEventsAndBrokenOnesAreLeftOut() throws Exception {
        List<JSONObject> events = new ArrayList<>();
        JSONObject dictation = new JSONObject();
        dictation.put("type", "dictation");
        dictation.put("speech_model", PARAKEET);
        events.add(dictation);
        JSONObject fix = new JSONObject();
        fix.put("type", "ab_fix");
        fix.put("picked", "a");
        events.add(fix);
        events.add(ab("", WHISPER, "a", 1, 1, 1));
        ModelMatrix m = ModelMatrix.of(events);
        assertTrue(m.rows.isEmpty());
        assertTrue(m.pairs.isEmpty());
        assertEquals("", m.text());
    }

    @Test
    public void allAppVersionsTogether() throws Exception {
        List<JSONObject> events = new ArrayList<>();
        JSONObject older = ab(PARAKEET, WHISPER, "a", 0.4, 1.3, 2);
        older.put("version", "0.28.0");
        JSONObject newer = ab(PARAKEET, WHISPER, "a", 0.4, 1.3, 2);
        newer.put("version", "0.29.4");
        events.add(older);
        events.add(newer);
        assertEquals(2, ModelMatrix.of(events).row(PARAKEET).won);
    }

    @Test
    public void mostUsedModelFirstAndText() {
        List<JSONObject> events = new ArrayList<>();
        events.add(ab(PARAKEET, WHISPER, "a", 0.4, 1.3, 2));
        events.add(ab(PARAKEET, NEMOTRON, "b", 0.4, 0.7, 2));
        events.add(ab(NEMOTRON, WHISPER, "same", 0.7, 1.3, 2));
        events.add(ab(PARAKEET, WHISPER, "a", 0.4, 1.3, 2));
        ModelMatrix m = ModelMatrix.of(events);
        assertEquals(PARAKEET, m.rows.get(0).model);
        assertEquals(3, m.pairs.size());
        String text = m.text();
        assertTrue(text, text.startsWith(PARAKEET + "\n  kept 2 of 3 (67%)"));
        assertTrue(text, text.contains("Head to head\n  " + PARAKEET + " 2 – 0 " + WHISPER));
        assertTrue(text, text.contains(PARAKEET + " 0 – 1 " + NEMOTRON));
        assertTrue(text, text.contains(NEMOTRON + " 0 – 0 " + WHISPER + " · same 1"));
        assertNull(m.versus(PARAKEET, "other"));
    }

    /**
     * Thousands of A/B dictations among five models, sides swapped at random:
     * every count, rate, time and head-to-head cell equals what a separate,
     * plain count of the same events gives.
     */
    @Test
    public void heavyRandomComparison() {
        String[] models = {PARAKEET, WHISPER, NEMOTRON, NO_PHRASE, "SenseVoiceSmall-Q8_0.gguf"};
        String[] picks = {"a", "b", "same", "neither"};
        Random rnd = new Random(20261221);
        List<JSONObject> events = new ArrayList<>();
        Map<String, int[]> expect = new HashMap<>(); // dictations, won, same, lost, neither, short, shortKept
        Map<String, List<Double>> times = new HashMap<>();
        Map<String, int[]> pair = new HashMap<>(); // "x|y" sorted: xWins, yWins, same, neither
        for (String m : models) {
            expect.put(m, new int[7]);
            times.put(m, new ArrayList<>());
        }
        int n = 20000;
        for (int i = 0; i < n; i++) {
            int ia = rnd.nextInt(models.length), ib;
            do ib = rnd.nextInt(models.length); while (ib == ia);
            String a = models[ia], b = models[ib];
            String picked = picks[rnd.nextInt(picks.length)];
            double as = Math.round(rnd.nextDouble() * 300) / 100.0, bs = Math.round(rnd.nextDouble() * 300) / 100.0;
            double rec = Math.round(rnd.nextDouble() * 1500) / 100.0;
            events.add(ab(a, b, picked, as, bs, rec));
            boolean isShort = rec <= ModelMatrix.SHORT_SECS;
            for (int side = 0; side < 2; side++) {
                String me = side == 0 ? a : b;
                String mine = side == 0 ? "a" : "b", theirs = side == 0 ? "b" : "a";
                int[] c = expect.get(me);
                c[0]++;
                boolean kept = picked.equals(mine) || picked.equals("same");
                if (picked.equals(mine)) c[1]++;
                else if (picked.equals("same")) c[2]++;
                else if (picked.equals(theirs)) c[3]++;
                else c[4]++;
                if (isShort) {
                    c[5]++;
                    if (kept) c[6]++;
                }
                times.get(me).add(side == 0 ? as : bs);
            }
            boolean aFirst = a.compareTo(b) < 0;
            String key = aFirst ? a + "|" + b : b + "|" + a;
            int[] p = pair.computeIfAbsent(key, k -> new int[4]);
            if (picked.equals("a")) p[aFirst ? 0 : 1]++;
            else if (picked.equals("b")) p[aFirst ? 1 : 0]++;
            else if (picked.equals("same")) p[2]++;
            else p[3]++;
        }
        ModelMatrix m = ModelMatrix.of(events);
        assertEquals(models.length, m.rows.size());
        int total = 0;
        for (String model : models) {
            ModelMatrix.Row r = m.row(model);
            assertNotNull(model, r);
            int[] c = expect.get(model);
            assertEquals(model, c[0], r.dictations);
            assertEquals(model, c[1], r.won);
            assertEquals(model, c[2], r.same);
            assertEquals(model, c[3], r.lost);
            assertEquals(model, c[4], r.neither);
            assertEquals(model, c[5], r.shortDictations);
            assertEquals(model, c[6], r.shortKept);
            assertEquals(model, r.dictations, r.won + r.same + r.lost + r.neither);
            List<Double> t = new ArrayList<>(times.get(model));
            Collections.sort(t);
            double median = t.size() % 2 == 1 ? t.get(t.size() / 2) : (t.get(t.size() / 2 - 1) + t.get(t.size() / 2)) / 2;
            assertEquals(model, median, r.median(), 1e-9);
            double sum = 0;
            for (double v : t) sum += v;
            assertEquals(model, sum / t.size(), r.average(), 1e-9);
            total += r.dictations;
        }
        // Each dictation has two models.
        assertEquals(2 * n, total);
        assertEquals(models.length * (models.length - 1) / 2, m.pairs.size());
        int runs = 0;
        for (ModelMatrix.Versus v : m.pairs) {
            boolean firstFirst = v.first.compareTo(v.second) < 0;
            String key = firstFirst ? v.first + "|" + v.second : v.second + "|" + v.first;
            int[] p = pair.get(key);
            String lo = firstFirst ? v.first : v.second, hi = firstFirst ? v.second : v.first;
            assertEquals(key, p[0], v.winsOf(lo));
            assertEquals(key, p[1], v.winsOf(hi));
            assertEquals(key, p[2], v.same);
            assertEquals(key, p[3], v.neither);
            runs += v.runs();
        }
        assertEquals(n, runs);
        // Wins in the matrix add up to each model's wins.
        for (String model : models) {
            int wins = 0;
            for (ModelMatrix.Versus v : m.pairs) wins += v.winsOf(model);
            assertEquals(model, m.row(model).won, wins);
        }
    }
}
