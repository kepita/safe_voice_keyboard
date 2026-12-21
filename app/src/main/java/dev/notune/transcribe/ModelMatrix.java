package dev.notune.transcribe;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Transcription A/B's results, per speech model (Parakeet Ultra, Whisper,
 * Nemotron…), never per side: a model counts the same whether it was A or B,
 * and whatever app version ran it. From the "ab_transcribe" usage events,
 * which hold the two models' names, their times and which text was kept,
 * never the texts.
 *
 * <p>Each model's row: the A/B dictations it took part in, how often its text
 * was kept (picked, or the same as the other's), lost (the other's picked) or
 * neither, and its transcription time. The matrix: for each pair, how often
 * each one won against the other.
 */
final class ModelMatrix {

    /** Up to this long a recording counts as short (the phrase before short dictations applies). */
    static final double SHORT_SECS = 4.0;

    static final class Row {
        final String model;
        int dictations, won, same, lost, neither;
        /** Short recordings only: taken part, kept. */
        int shortDictations, shortKept;
        final List<Double> secs = new ArrayList<>();

        Row(String model) {
            this.model = model;
        }

        /** Its text went in: picked, or the same as the other's. */
        int kept() {
            return won + same;
        }

        double keptRate() {
            return dictations == 0 ? Double.NaN : (double) kept() / dictations;
        }

        double shortKeptRate() {
            return shortDictations == 0 ? Double.NaN : (double) shortKept / shortDictations;
        }

        double median() {
            if (secs.isEmpty()) return Double.NaN;
            List<Double> s = new ArrayList<>(secs);
            Collections.sort(s);
            int n = s.size();
            return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
        }

        double average() {
            if (secs.isEmpty()) return Double.NaN;
            double sum = 0;
            for (double v : secs) sum += v;
            return sum / secs.size();
        }
    }

    /** One pair's head-to-head: wins of each, same text, neither. */
    static final class Versus {
        final String first, second;
        int firstWins, secondWins, same, neither;

        Versus(String first, String second) {
            this.first = first;
            this.second = second;
        }

        int runs() {
            return firstWins + secondWins + same + neither;
        }

        /** Wins of {@code model} in this pair. */
        int winsOf(String model) {
            return model.equals(first) ? firstWins : model.equals(second) ? secondWins : 0;
        }
    }

    /** Rows by model, most dictations first. */
    final List<Row> rows = new ArrayList<>();
    /** Each pair once, in the order first met. */
    final List<Versus> pairs = new ArrayList<>();

    private ModelMatrix() {}

    Row row(String model) {
        for (Row r : rows) if (r.model.equals(model)) return r;
        return null;
    }

    Versus versus(String x, String y) {
        for (Versus v : pairs) {
            if ((v.first.equals(x) && v.second.equals(y)) || (v.first.equals(y) && v.second.equals(x))) return v;
        }
        return null;
    }

    static ModelMatrix of(List<JSONObject> events) {
        ModelMatrix m = new ModelMatrix();
        Map<String, Row> rows = new LinkedHashMap<>();
        for (JSONObject e : events) {
            if (!"ab_transcribe".equals(e.optString("type"))) continue;
            String a = e.optString("a_model", "");
            String b = e.optString("b_model", "");
            if (a.isEmpty() || b.isEmpty()) continue;
            String picked = e.optString("picked");
            boolean isShort = e.has("rec_s") ? e.optDouble("rec_s") <= SHORT_SECS : e.optBoolean("short", false);
            side(rows, a, picked, "a", "b", e.has("a_s") ? e.optDouble("a_s") : Double.NaN, isShort);
            if (!b.equals(a)) {
                side(rows, b, picked, "b", "a", e.has("b_s") ? e.optDouble("b_s") : Double.NaN, isShort);
                Versus v = m.versus(a, b);
                if (v == null) {
                    v = new Versus(a, b);
                    m.pairs.add(v);
                }
                switch (picked) {
                    case "a": if (v.first.equals(a)) v.firstWins++; else v.secondWins++; break;
                    case "b": if (v.first.equals(b)) v.firstWins++; else v.secondWins++; break;
                    case "same": v.same++; break;
                    default: v.neither++;
                }
            }
        }
        m.rows.addAll(rows.values());
        m.rows.sort((x, y) -> Integer.compare(y.dictations, x.dictations));
        return m;
    }

    /** One model's side of one A/B dictation ({@code me} "a" or "b"). */
    private static void side(Map<String, Row> rows, String model, String picked, String me, String other,
                             double secs, boolean isShort) {
        Row r = rows.get(model);
        if (r == null) {
            r = new Row(model);
            rows.put(model, r);
        }
        r.dictations++;
        boolean kept = picked.equals(me) || "same".equals(picked);
        if (picked.equals(me)) r.won++;
        else if ("same".equals(picked)) r.same++;
        else if (picked.equals(other)) r.lost++;
        else r.neither++;
        if (isShort) {
            r.shortDictations++;
            if (kept) r.shortKept++;
        }
        if (!Double.isNaN(secs)) r.secs.add(secs);
    }

    private static String pct(double rate) {
        return Double.isNaN(rate) ? "–" : Math.round(rate * 100) + "%";
    }

    private static String secs(double s) {
        return Double.isNaN(s) ? "–" : String.format(Locale.ROOT, "%.2f s", s);
    }

    /**
     * The results as text, for the developer section and Copy summary: one
     * line per model, then one per pair. Empty without any A/B dictation.
     */
    String text() {
        if (rows.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Row r : rows) {
            sb.append(r.model).append('\n')
                    .append("  kept ").append(r.kept()).append(" of ").append(r.dictations)
                    .append(" (").append(pct(r.keptRate())).append(")")
                    .append(" · won ").append(r.won).append(" · same ").append(r.same)
                    .append(" · lost ").append(r.lost).append(" · neither ").append(r.neither).append('\n')
                    .append("  short (≤ 4 s): kept ").append(r.shortKept).append(" of ").append(r.shortDictations)
                    .append(" (").append(pct(r.shortKeptRate())).append(")").append('\n')
                    .append("  time: median ").append(secs(r.median())).append(" · average ").append(secs(r.average()))
                    .append('\n');
        }
        if (!pairs.isEmpty()) sb.append("Head to head\n");
        for (Versus v : pairs) {
            sb.append("  ").append(v.first).append(' ').append(v.firstWins).append(" – ")
                    .append(v.secondWins).append(' ').append(v.second)
                    .append(" · same ").append(v.same).append(" · neither ").append(v.neither).append('\n');
        }
        return sb.toString().trim();
    }
}
