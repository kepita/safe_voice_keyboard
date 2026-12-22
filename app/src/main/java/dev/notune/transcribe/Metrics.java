package dev.notune.transcribe;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Usage metrics, kept on the phone only: how each step goes (a dictation's
 * transcription, an Auto Fix, a voice edit), whether its text is then sent as
 * it is, edited first, or left, with lengths and timings, so the keyboard's
 * value can be measured per release.
 *
 * <p>Never personal data: an event holds numbers, yes/no values and labels
 * from fixed lists (enums, and the public file names of known models), never
 * any text, app name or exact time. {@link Event} has no way to add free text.
 * The log stays in the app's private storage (excluded from backups) until
 * the user copies or exports it from Advanced; the app has no internet access
 * anyway.
 */
final class Metrics {
    private static final String TAG = "Metrics";

    /** One event per line (JSON), oldest first. */
    static final String LOG_FILE = "metrics.jsonl";
    /** A random id made on first use: tells exports from different installs apart. */
    static final String ID_FILE = "metrics_install_id";
    /** Marker file: metrics turned off (they are on by default). */
    static final String OFF_FILE = "metrics_off";

    /** The log keeps the newest events up to this many (years of use). */
    private static final int MAX_EVENTS = 100_000;
    /** The log is trimmed once it grows past this size (about 100,000 events and some). */
    private static final long TRIM_BYTES = 40L * 1024 * 1024;

    /** File work happens here, one write at a time and in order. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private Metrics() {}

    // --- Fixed labels (the only text an event can hold) ---------------------

    enum Type { DICTATION, AUTO_FIX, VOICE_EDIT, SWITCH, AB_FIX, SUGGESTION, AB_TRANSCRIBE }

    /** A word suggestion tapped: which kind (never the word). */
    enum SuggestKind {
        /** Finished the word being typed. */
        COMPLETE,
        /** Fixed a slip in it. */
        FIX,
        /** The next word, after a space. */
        NEXT,
        /** Another word for a misheard dictated one. */
        SPOKEN
    }

    /**
     * Auto Fix A/B (debug): which answer went into the field. SAME: both gave
     * the same final text, shown as one card, and it was tapped. NO_EDIT: both
     * left the text as it is, so there was nothing to pick.
     */
    enum Pick { A, B, SAME, NO_EDIT, NEITHER }

    /** What the keyboard shows: a layout, the clipboard list, or another keyboard. */
    enum Layout { VOICE, LETTERS, NUMBERS, SYMBOLS, EMOJI, CLIPBOARD, OTHER_KEYBOARD }

    /** How a switch happened. */
    enum SwitchedBy {
        /** A tap on a key. */
        KEY,
        /** By itself: a number field, a new field, a recording starting. */
        AUTO
    }

    /** How a step ended right away. */
    enum Result {
        /** A dictation's text went in. */
        INSERTED,
        /** An Auto Fix or voice edit replaced the text. */
        APPLIED,
        /** The model returned the same text (still put back, and followed). */
        UNCHANGED,
        /** Nothing heard (a dictation, or a voice edit's instruction). */
        EMPTY,
        CANCELLED,
        ERROR,
        /** No text to work on. */
        NOTHING,
        TOO_LONG,
        /** The language model failed. */
        FAILED,
        /** The model gave no answer (Auto Fix), or one that looked wrong (voice edit), so it was not used. */
        REJECTED,
        /** Auto Fix before 0.3.1 only: the answer left out a large part of the text, so it was not used. */
        DROPPED,
        /** The text changed while the model worked, so it was left as it was. */
        CHANGED,
        /** A dictation came out in another language than yours and was spoken again instead. */
        OTHER_LANGUAGE
    }

    /** What happened in the field after the text went in. */
    enum Next { SUBMITTED, LEFT }

    /** How a submit was seen. */
    enum Via {
        /** The keyboard's Enter key sent, searched or went. */
        ENTER,
        /** The keyboard's Enter key moved on to the next field. */
        NEXT,
        /** The field emptied itself (the app's own send button). */
        FIELD_CLEARED
    }

    /** Changes the keyboard made to the field after the text went in. */
    enum Edit { KEY, DELETE, UNDO, PASTE, AUTO_FIX, VOICE_EDIT, SUGGESTION }

    /** One event: numbers, yes/no values and fixed labels only. */
    static final class Event {
        final JSONObject json = new JSONObject();
        final Type type;

        Event(Type type) {
            this.type = type;
            set("type", type.name().toLowerCase(Locale.ROOT));
        }

        Event put(String key, long value) {
            set(key, value);
            return this;
        }

        Event put(String key, double value) {
            // Two decimals are plenty for seconds and rates.
            set(key, Math.round(value * 100) / 100.0);
            return this;
        }

        /** A name the app chose (a model's label), never anything typed or said. */
        Event put(String key, String value) {
            set(key, value);
            return this;
        }

        Event put(String key, boolean value) {
            set(key, value);
            return this;
        }

        Event put(String key, Enum<?> value) {
            set(key, value.name().toLowerCase(Locale.ROOT));
            return this;
        }

        /** Length of a text, never the text: characters and words. */
        Event length(String text) {
            put("chars", text == null ? 0 : text.trim().length());
            put("words", words(text));
            return this;
        }

        /** The language model's timings and token counts for one request. */
        Event llm(LlmEngine.Result r) {
            if (r == null) return this;
            put("load_s", r.loadSecs);
            put("read_s", r.promptSecs);
            put("read_tokens", r.readTokens());
            put("kept_tokens", r.keptTokens);
            put("write_s", r.answerSecs);
            put("tokens", r.answerTokens);
            if (r.answerSecs > 0) put("tok_s", r.answerTokens / r.answerSecs);
            put("dict_fixes", r.dictFixes);
            return this;
        }

        /** The speech model that transcribed it (see {@link #speechModel}). */
        Event speechModel(Context ctx) {
            set("speech_model", Metrics.speechModel(ctx));
            return this;
        }

        private void set(String key, Object value) {
            try {
                json.put(key, value);
            } catch (JSONException e) {
                Log.w(TAG, "bad metric " + key, e);
            }
        }
    }

    /** Word count of a text (the text itself is never kept). */
    static int words(String text) {
        String t = text == null ? "" : text.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    // --- Switch, id, reset -----------------------------------------------------

    static boolean isEnabled(Context ctx) {
        return !new File(ctx.getFilesDir(), OFF_FILE).exists();
    }

    static void setEnabled(Context ctx, boolean on) {
        File marker = new File(ctx.getFilesDir(), OFF_FILE);
        if (on) {
            marker.delete();
        } else {
            try {
                marker.createNewFile();
            } catch (IOException e) {
                Log.e(TAG, "Failed to create " + OFF_FILE, e);
            }
        }
    }

    /**
     * This install's random id, made on first use (not tied to the phone or
     * the user). It stays through app updates; uninstalling, clearing the
     * app's data or Reset makes a new one.
     */
    static synchronized String installId(Context ctx) {
        File f = new File(ctx.getFilesDir(), ID_FILE);
        try {
            if (f.exists()) {
                String id = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
                if (!id.isEmpty()) return id;
            }
            String id = UUID.randomUUID().toString();
            Files.write(f.toPath(), id.getBytes(StandardCharsets.UTF_8));
            return id;
        } catch (IOException e) {
            Log.w(TAG, "install id", e);
            return "unknown";
        }
    }

    /** Deletes every event and the install id (a new one is made next time); then runs {@code done}. */
    static void reset(Context ctx, Runnable done) {
        Context app = ctx.getApplicationContext();
        WORKER.execute(() -> {
            new File(app.getFilesDir(), LOG_FILE).delete();
            synchronized (Metrics.class) {
                new File(app.getFilesDir(), ID_FILE).delete();
            }
            if (done != null) done.run();
        });
    }

    // --- Recording ---------------------------------------------------------------

    /** Adds an event (with the date, app version and build) to the log, if metrics are on. */
    static void record(Context ctx, Event event) {
        if (ctx == null || event == null || !isEnabled(ctx)) return;
        Context app = ctx.getApplicationContext();
        event.set("date", day(new Date()));
        event.set("version", versionName(app));
        event.set("build", LlmEngine.isDebugBuild(app) ? "debug" : "release");
        event.set("debug_mode", LlmEngine.isDeveloperMode(app));
        String line = event.json.toString() + "\n";
        WORKER.execute(() -> append(app, line));
    }

    /** The keyboard switched what it shows (never which other keyboard, nor the app). */
    static void recordSwitch(Context ctx, Layout from, Layout to, SwitchedBy by) {
        if (from == to) return;
        record(ctx, new Event(Type.SWITCH).put("from", from).put("to", to).put("via", by));
    }

    /** A word suggestion was tapped, on the letters or the Speak screen: its kind only. */
    static void recordSuggestion(Context ctx, Layout where, SuggestKind kind) {
        record(ctx, new Event(Type.SUGGESTION).put("to", where).put("kind", kind));
    }

    private static void append(Context app, String line) {
        File f = new File(app.getFilesDir(), LOG_FILE);
        try {
            Files.write(f.toPath(), line.getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            if (f.length() > TRIM_BYTES) trim(f);
        } catch (IOException e) {
            Log.w(TAG, "Failed to write " + LOG_FILE, e);
        }
    }

    /** Keeps the newest {@link #MAX_EVENTS} events. */
    private static void trim(File f) throws IOException {
        List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        if (lines.size() <= MAX_EVENTS) return;
        Files.write(f.toPath(), lines.subList(lines.size() - MAX_EVENTS, lines.size()),
                StandardCharsets.UTF_8);
    }

    /** Reads the log line by line, oldest first; on the caller's thread. */
    private interface EventVisitor {
        void visit(JSONObject event) throws IOException;
    }

    private static void forEachEvent(Context ctx, EventVisitor visitor) throws IOException {
        File f = new File(ctx.getFilesDir(), LOG_FILE);
        if (!f.exists()) return;
        try (BufferedReader in = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                try {
                    visitor.visit(new JSONObject(line));
                } catch (JSONException ignored) {
                    // A damaged line: skip it.
                }
            }
        }
    }

    static List<JSONObject> events(Context ctx) {
        List<JSONObject> events = new ArrayList<>();
        try {
            forEachEvent(ctx, events::add);
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + LOG_FILE, e);
        }
        return events;
    }

    // --- Labels --------------------------------------------------------------------

    /**
     * The speech model in use (the one of the language on the key; the
     * language itself is never recorded): "builtin", the public file name of
     * a known downloadable model, or "imported" for any other file (whose
     * name the user may have chosen).
     */
    static String speechModel(Context ctx) {
        return modelLabel(ModelStore.activeModel(ctx));
    }

    /**
     * A model file's name in the metrics: "builtin" for "" (the bundled
     * model), the public file name of a known downloadable model, or
     * "imported" (a name the user may have chosen).
     */
    static String modelLabel(String name) {
        if (name == null || name.isEmpty()) return "builtin";
        return KnownModels.find(name) != null ? name : "imported";
    }

    static String versionName(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    static String day(Date date) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date);
    }

    // --- Numbers per step (dashboard and summary) ------------------------------------

    /** One step's numbers; averages are NaN when there is nothing to average. */
    static final class Step {
        /** Every time the step ran; a recording cancelled before it did isn't counted. */
        int runs;
        /** Average words: a dictation's text, the text an Auto Fix or voice edit worked on. */
        double avgWords = Double.NaN;
        /** Success (kept: no corrections afterwards, sent or not) out of {@link #successOf}. */
        int success;
        int successOf;
        /** The stricter count, out of {@link #successOf}: sent with no edits at all. */
        int sent;
        /** Average seconds: wait for the text, or the model's time. */
        double avgSecs = Double.NaN;
        /** Language model writing speed (tokens per second), or NaN. */
        double avgTokPerSec = Double.NaN;
        /** Dictations: average recording length. */
        double avgRecSecs = Double.NaN;
        /** Auto Fix and voice edit: the model's answer was used. */
        int applied;
        /** Dictations: nothing heard, error. Dictations and voice edits: recordings cancelled. */
        int empty, cancelled, error;
        /** Dictations: kept rate by length (under 10, 10-29, 30-79, 80+ words). */
        final int[] byLengthKept = new int[4];
        final int[] byLengthTotal = new int[4];
        /** Edits made after the step, by kind (keys, deletes, undos, pastes, Auto Fix, voice edit). */
        final long[] edits = new long[6];

        double successRate() {
            return successOf == 0 ? Double.NaN : (double) success / successOf;
        }
    }

    /** Auto Fix A/B (debug): picks, and each side's average model time without loading. */
    static final class Ab {
        int runs, pickedA, pickedB, same, noEdit, neither;
        double avgSecsA = Double.NaN, avgSecsB = Double.NaN;
    }

    static final class Stats {
        int events;
        final Step dictation = new Step();
        final Step autoFix = new Step();
        final Step voiceEdit = new Step();
        final Ab ab = new Ab();
        /** Switches made with a key, by destination ({@link Layout} order). */
        final int[] switchesByKey = new int[Layout.values().length];
        /** Switches the keyboard made by itself, by destination. */
        final int[] switchesAuto = new int[Layout.values().length];
        /** Suggestions tapped, by kind ({@link SuggestKind} order). */
        final int[] suggestions = new int[SuggestKind.values().length];

        int switchesByKeyTotal() {
            int n = 0;
            for (int c : switchesByKey) n += c;
            return n;
        }

        int switchesAutoTotal() {
            int n = 0;
            for (int c : switchesAuto) n += c;
            return n;
        }
    }

    /** Length groups' lower limits, in words. */
    private static final int[] LENGTH_LIMITS = {10, 30, 80};
    private static final String[] LENGTH_NAMES = {"under 10 words", "10-29 words", "30-79 words", "80+ words"};

    /** Running sums, turned into a {@link Step}'s averages at the end. */
    private static final class Sums {
        double words, secs, tok, rec;
        int nWords, nSecs, nTok, nRec;

        void finish(Step s) {
            if (nWords > 0) s.avgWords = words / nWords;
            if (nSecs > 0) s.avgSecs = secs / nSecs;
            if (nTok > 0) s.avgTokPerSec = tok / nTok;
            if (nRec > 0) s.avgRecSecs = rec / nRec;
        }
    }

    /**
     * The numbers per step for the given events. A cancelled recording
     * (dictation or voice edit) is only counted as cancelled: it is neither a
     * use nor a failure, and isn't in any average. Success means kept: no
     * corrections afterwards (see {@link OutcomeTracker}), whether the text
     * was sent or the field left; {@link Step#sent} keeps the stricter count.
     * <ul>
     * <li>Transcription: success = inserted dictations kept, out of the
     * inserted ones; speed = wait from stop to text.</li>
     * <li>Auto Fix: success = taps whose result was kept, out of all taps
     * with text; speed = the model's time.</li>
     * <li>Voice edit: success = first voice edits on a text that were kept,
     * out of all first voice edits; speed = the model's time.</li>
     * </ul>
     */
    static Stats stats(List<JSONObject> events) {
        Stats st = new Stats();
        Sums d = new Sums(), f = new Sums(), v = new Sums();
        double abA = 0, abB = 0;
        int nA = 0, nB = 0;
        for (JSONObject e : events) {
            st.events++;
            String type = e.optString("type");
            String result = e.optString("result");
            boolean perfect = e.optBoolean("perfect", false);
            boolean kept = kept(e);
            if ("ab_fix".equals(type)) {
                Ab ab = st.ab;
                ab.runs++;
                String picked = e.optString("picked");
                if ("a".equals(picked)) ab.pickedA++;
                else if ("b".equals(picked)) ab.pickedB++;
                else if ("same".equals(picked)) ab.same++;
                else if ("no_edit".equals(picked)) ab.noEdit++;
                else ab.neither++;
                if (e.has("a_s")) { abA += e.optDouble("a_s"); nA++; }
                if (e.has("b_s")) { abB += e.optDouble("b_s"); nB++; }
            } else if ("suggestion".equals(type)) {
                for (SuggestKind k : SuggestKind.values()) {
                    if (k.name().toLowerCase(Locale.ROOT).equals(e.optString("kind"))) st.suggestions[k.ordinal()]++;
                }
                continue;
            } else if ("switch".equals(type)) {
                int to = layoutIndex(e.optString("to"));
                if (to < 0) continue;
                if ("auto".equals(e.optString("via"))) st.switchesAuto[to]++;
                else st.switchesByKey[to]++;
            } else if ("dictation".equals(type)) {
                Step s = st.dictation;
                if ("cancelled".equals(result)) {
                    s.cancelled++;
                    continue;
                }
                s.runs++;
                if ("empty".equals(result)) s.empty++;
                else if ("error".equals(result)) s.error++;
                if (e.has("rec_s")) { d.rec += e.optDouble("rec_s"); d.nRec++; }
                if (!"inserted".equals(result)) continue;
                s.successOf++;
                if (kept) s.success++;
                if (perfect) s.sent++;
                d.words += e.optInt("words"); d.nWords++;
                if (e.has("wait_s")) { d.secs += e.optDouble("wait_s"); d.nSecs++; }
                int g = 0;
                while (g < LENGTH_LIMITS.length && e.optInt("words") >= LENGTH_LIMITS[g]) g++;
                s.byLengthTotal[g]++;
                if (kept) s.byLengthKept[g]++;
                addEdits(s, e);
            } else if ("auto_fix".equals(type) || "voice_edit".equals(type)) {
                boolean fix = "auto_fix".equals(type);
                Step s = fix ? st.autoFix : st.voiceEdit;
                Sums sums = fix ? f : v;
                if ("cancelled".equals(result)) {
                    s.cancelled++;
                    continue;
                }
                s.runs++;
                if ("applied".equals(result) || "unchanged".equals(result)) s.applied++;
                if (e.has("words") && !"nothing".equals(result)) {
                    sums.words += e.optInt("words"); sums.nWords++;
                }
                if (e.has("secs")) { sums.secs += e.optDouble("secs"); sums.nSecs++; }
                if (e.has("tok_s")) { sums.tok += e.optDouble("tok_s"); sums.nTok++; }
                // A tap with no text to work on isn't an attempt.
                if (fix ? !"nothing".equals(result)
                        : e.optInt("nth", 1) == 1 && !"nothing".equals(result)) {
                    s.successOf++;
                    if (kept) s.success++;
                    if (perfect) s.sent++;
                }
                addEdits(s, e);
            }
        }
        if (nA > 0) st.ab.avgSecsA = abA / nA;
        if (nB > 0) st.ab.avgSecsB = abB / nB;
        d.finish(st.dictation);
        f.finish(st.autoFix);
        v.finish(st.voiceEdit);
        return st;
    }

    private static int layoutIndex(String name) {
        for (Layout l : Layout.values()) {
            if (l.name().toLowerCase(Locale.ROOT).equals(name)) return l.ordinal();
        }
        return -1;
    }

    /**
     * Whether the step's text was kept: no corrections afterwards. Events
     * from before the corrections count use their edits instead: deleting,
     * undo and voice edits (and Auto Fix, after an Auto Fix or voice edit).
     */
    static boolean kept(JSONObject e) {
        if (e.has("corrections")) return e.optInt("corrections") == 0;
        if (!e.has("next")) return false; // never followed (not inserted)
        long c = e.optLong("deletes") + e.optLong("undos") + e.optLong("voice_edits");
        if (!"dictation".equals(e.optString("type"))) c += e.optLong("auto_fixes");
        return c == 0;
    }

    private static void addEdits(Step s, JSONObject e) {
        s.edits[0] += e.optLong("keys");
        s.edits[1] += e.optLong("deletes");
        s.edits[2] += e.optLong("undos");
        s.edits[3] += e.optLong("pastes");
        s.edits[4] += e.optLong("auto_fixes");
        s.edits[5] += e.optLong("voice_edits");
    }

    /** Days the dashboard covers: today and the days before it. */
    static final int DASHBOARD_DAYS = 7;

    /**
     * The dashboard's numbers: the last {@link #DASHBOARD_DAYS} days (local
     * dates, as recorded), whatever the version or build. Reads the log: off
     * the main thread.
     */
    static Stats dashboard(Context ctx) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -(DASHBOARD_DAYS - 1));
        String since = day(cal.getTime()); // yyyy-MM-dd: compares as text
        List<JSONObject> mine = new ArrayList<>();
        try {
            forEachEvent(ctx, e -> {
                if (e.optString("date").compareTo(since) >= 0) mine.add(e);
            });
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + LOG_FILE, e);
        }
        return stats(mine);
    }

    // --- Export ----------------------------------------------------------------------

    /** CSV columns, in order. */
    private static final String[] COLUMNS = {
            "date", "version", "build", "debug_mode", "type", "result", "from", "to", "next", "via", "perfect",
            "words", "chars", "out_chars", "instr_words", "nth", "rec_s", "wait_s", "secs",
            "load_s", "read_s", "read_tokens", "kept_tokens", "write_s", "tokens", "tok_s", "edits", "corrections", "keys", "deletes", "undos",
            "pastes", "auto_fixes", "voice_edits", "suggestions", "more_dictations", "secs_to_end", "auto_fix",
            "dict_fixes", "speech_model", "picked", "kind", "a_s", "b_s", "a_out_chars", "b_out_chars",
            "a_model", "b_model",
    };

    /**
     * The summary for Copy: a header, then each app version's numbers per
     * step. Small enough for the clipboard. Reads the log: off the main thread.
     */
    static String summary(Context ctx) {
        List<JSONObject> events = events(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("Safe Voice Keyboard usage metrics (counts and timings only, never text)\n");
        sb.append("Install: ").append(installId(ctx)).append('\n');
        sb.append("Exported: ").append(day(new Date())).append(", app ").append(versionName(ctx))
                .append(LlmEngine.isDebugBuild(ctx) ? " (debug)" : " (release)").append('\n');
        sb.append("Events: ").append(events.size());
        if (!events.isEmpty()) sb.append(" since ").append(events.get(0).optString("date"));
        sb.append("\n");

        // Group by version and build, in the order they first appear.
        Map<String, List<JSONObject>> byVersion = new LinkedHashMap<>();
        for (JSONObject e : events) {
            String key = e.optString("version") + " (" + e.optString("build") + ")";
            List<JSONObject> list = byVersion.get(key);
            if (list == null) {
                list = new ArrayList<>();
                byVersion.put(key, list);
            }
            list.add(e);
        }
        for (Map.Entry<String, List<JSONObject>> entry : byVersion.entrySet()) {
            sb.append('\n').append("== ").append(entry.getKey()).append(" ==\n");
            Stats st = stats(entry.getValue());
            dictationSummary(sb, st.dictation);
            llmSummary(sb, "Auto Fix", "result kept, no corrections afterwards", st.autoFix);
            llmSummary(sb, "Voice edit", "first voice edit kept, no corrections afterwards", st.voiceEdit);
            switchSummary(sb, st);
            suggestionSummary(sb, st);
        }
        // Per model, across app versions: a model is the same whatever version ran it.
        String ab = ModelMatrix.of(events).text();
        if (!ab.isEmpty()) {
            sb.append("\n== Transcription A/B, per model (all versions) ==\n").append(ab).append('\n');
        }
        return sb.toString();
    }

    private static void switchSummary(StringBuilder sb, Stats st) {
        sb.append("Switches with a key: ").append(switchList(st.switchesByKey)).append('\n');
        sb.append("  By itself: ").append(switchList(st.switchesAuto)).append('\n');
    }

    private static void suggestionSummary(StringBuilder sb, Stats st) {
        int total = 0;
        for (int c : st.suggestions) total += c;
        if (total == 0) return;
        sb.append("Suggestion taps: complete ").append(st.suggestions[SuggestKind.COMPLETE.ordinal()])
                .append(", fix ").append(st.suggestions[SuggestKind.FIX.ordinal()])
                .append(", next ").append(st.suggestions[SuggestKind.NEXT.ordinal()])
                .append(", misheard ").append(st.suggestions[SuggestKind.SPOKEN.ordinal()]).append('\n');
    }

    private static String switchList(int[] counts) {
        List<String> parts = new ArrayList<>();
        for (Layout l : Layout.values()) {
            parts.add(l.name().toLowerCase(Locale.ROOT).replace('_', ' ') + " " + counts[l.ordinal()]);
        }
        return String.join(", ", parts);
    }

    private static void dictationSummary(StringBuilder sb, Step s) {
        sb.append("Transcription: ").append(s.runs).append(" dictations (inserted ").append(s.successOf)
                .append(", nothing heard ").append(s.empty)
                .append(", error ").append(s.error).append("), cancelled recordings ")
                .append(s.cancelled).append(" (not counted)\n");
        if (s.successOf == 0) return;
        sb.append("  Kept (no corrections afterwards, sent or not): ").append(share(s.success, s.successOf)).append('\n');
        sb.append("  Sent with no edits at all (strict): ").append(share(s.sent, s.successOf)).append('\n');
        sb.append(String.format(Locale.ROOT, "  Average %.1f words | recording %.1f s | wait for the text %.1f s%n",
                s.avgWords, nanToZero(s.avgRecSecs), nanToZero(s.avgSecs)));
        List<String> groups = new ArrayList<>();
        for (int g = 0; g < LENGTH_NAMES.length; g++) {
            if (s.byLengthTotal[g] == 0) continue;
            groups.add(LENGTH_NAMES[g] + " " + share(s.byLengthKept[g], s.byLengthTotal[g]));
        }
        sb.append("  Kept by length: ").append(String.join("; ", groups)).append('\n');
        editsSummary(sb, s);
    }

    private static void llmSummary(StringBuilder sb, String name, String successName, Step s) {
        sb.append(name).append(": ").append(s.runs).append(" uses, applied ").append(share(s.applied, s.runs));
        if (s.cancelled > 0) {
            sb.append(", cancelled recordings ").append(s.cancelled).append(" (not counted)");
        }
        sb.append('\n');
        if (s.runs == 0) return;
        sb.append("  Success (").append(successName).append("): ").append(share(s.success, s.successOf))
                .append('\n');
        sb.append("  Sent with no edits at all (strict): ").append(share(s.sent, s.successOf)).append('\n');
        sb.append(String.format(Locale.ROOT, "  Average %.1f words | model time %.1f s | %.1f tok/s%n",
                nanToZero(s.avgWords), nanToZero(s.avgSecs), nanToZero(s.avgTokPerSec)));
        editsSummary(sb, s);
    }

    private static void editsSummary(StringBuilder sb, Step s) {
        sb.append("  Edits afterwards: typing ").append(s.edits[0]).append(", deleting ").append(s.edits[1])
                .append(", undo/redo ").append(s.edits[2]).append(", paste ").append(s.edits[3])
                .append(", Auto Fix ").append(s.edits[4]).append(", voice edit ").append(s.edits[5])
                .append('\n');
    }

    private static double nanToZero(double d) {
        return Double.isNaN(d) ? 0 : d;
    }

    private static String share(int part, int whole) {
        return String.format(Locale.ROOT, "%d of %d (%d%%)", part, whole,
                whole == 0 ? 0 : Math.round(100f * part / whole));
    }

    /**
     * Writes every stored event as CSV (one row per event, for a
     * spreadsheet), streaming the log. Off the main thread.
     */
    static void writeCsv(Context ctx, OutputStream out) throws IOException {
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        w.write(String.join(",", COLUMNS));
        w.write('\n');
        forEachEvent(ctx, e -> {
            StringBuilder row = new StringBuilder();
            for (int i = 0; i < COLUMNS.length; i++) {
                if (i > 0) row.append(',');
                Object v = e.opt(COLUMNS[i]);
                // Values are numbers, true/false and fixed labels: nothing to quote.
                if (v != null) row.append(v);
            }
            row.append('\n');
            w.write(row.toString());
        });
        w.flush();
    }

    /** How many events are kept (for the Advanced section); reads the log. */
    static int count(Context ctx) {
        final int[] n = {0};
        try {
            forEachEvent(ctx, e -> n[0]++);
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + LOG_FILE, e);
        }
        return n[0];
    }
}
