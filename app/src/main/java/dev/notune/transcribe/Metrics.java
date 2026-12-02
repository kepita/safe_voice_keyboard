package dev.notune.transcribe;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Usage metrics, kept on the phone only: how dictations go (inserted, sent as
 * they are, edited first, or left), with their lengths and timings, so the
 * keyboard's value can be measured per release.
 *
 * <p>Never personal data: an event holds numbers, yes/no values and labels
 * from fixed lists (enums, and the public file names of known models), never
 * any text, app name or exact time. {@link Event} has no way to add free text.
 * The log stays in the app's private storage (excluded from backups) until
 * the user copies it from Advanced; the app has no internet access anyway.
 */
final class Metrics {
    private static final String TAG = "Metrics";

    /** One event per line (JSON), oldest first. */
    static final String LOG_FILE = "metrics.jsonl";
    /** A random id made on first use: tells exports from different installs apart. */
    static final String ID_FILE = "metrics_install_id";
    /** Marker file: metrics turned off (they are on by default). */
    static final String OFF_FILE = "metrics_off";

    /** The log keeps at most this many events, and none older than {@link #MAX_DAYS}. */
    private static final int MAX_EVENTS = 5000;
    private static final int MAX_DAYS = 90;

    /** File work happens here, one write at a time and in order. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private Metrics() {}

    // --- Fixed labels (the only text an event can hold) ---------------------

    enum Type { DICTATION }

    /** What became of a dictation right away. */
    enum Result { INSERTED, EMPTY, CANCELLED, ERROR }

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
    enum Edit { KEY, DELETE, UNDO, PASTE, AUTO_FIX, VOICE_EDIT }

    /** One event: numbers, yes/no values and fixed labels only. */
    static final class Event {
        final JSONObject json = new JSONObject();

        Event(Type type) {
            set("type", type.name().toLowerCase(Locale.ROOT));
        }

        Event put(String key, long value) {
            set(key, value);
            return this;
        }

        Event put(String key, double value) {
            // Two decimals are plenty for seconds.
            set(key, Math.round(value * 100) / 100.0);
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
            String t = text == null ? "" : text.trim();
            put("chars", t.length());
            put("words", t.isEmpty() ? 0 : t.split("\\s+").length);
            return this;
        }

        /** The speech model that transcribed it (see {@link #speechModel}). */
        Event speechModel(Context ctx) {
            set("speech_model", Metrics.speechModel(ctx));
            return this;
        }

        long getLong(String key) {
            return json.optLong(key, 0);
        }

        private void set(String key, Object value) {
            try {
                json.put(key, value);
            } catch (JSONException e) {
                Log.w(TAG, "bad metric " + key, e);
            }
        }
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

    /** This install's random id, made on first use (not tied to the phone or the user). */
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

    /** Deletes every event and the install id (a new one is made next time). */
    static void reset(Context ctx) {
        Context app = ctx.getApplicationContext();
        WORKER.execute(() -> {
            new File(app.getFilesDir(), LOG_FILE).delete();
            synchronized (Metrics.class) {
                new File(app.getFilesDir(), ID_FILE).delete();
            }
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
        event.set("debug_mode", LlmEngine.isDebugMode(app));
        String line = event.json.toString() + "\n";
        WORKER.execute(() -> append(app, line));
    }

    private static void append(Context app, String line) {
        File f = new File(app.getFilesDir(), LOG_FILE);
        try {
            Files.write(f.toPath(), line.getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            // Trim now and then, not on every write.
            if (f.length() > 400_000) trim(f);
        } catch (IOException e) {
            Log.w(TAG, "Failed to write " + LOG_FILE, e);
        }
    }

    /** Keeps the newest {@link #MAX_EVENTS} events of the last {@link #MAX_DAYS} days. */
    private static void trim(File f) throws IOException {
        List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, -MAX_DAYS);
        String oldest = day(cal.getTime());
        List<String> kept = new ArrayList<>();
        for (String line : lines) {
            try {
                if (new JSONObject(line).optString("date").compareTo(oldest) >= 0) kept.add(line);
            } catch (JSONException ignored) {
                // A damaged line: drop it.
            }
        }
        if (kept.size() > MAX_EVENTS) kept = kept.subList(kept.size() - MAX_EVENTS, kept.size());
        Files.write(f.toPath(), kept, StandardCharsets.UTF_8);
    }

    /** All events, oldest first; on the caller's thread (it reads a file). */
    static List<JSONObject> events(Context ctx) {
        File f = new File(ctx.getFilesDir(), LOG_FILE);
        List<JSONObject> events = new ArrayList<>();
        if (!f.exists()) return events;
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                try {
                    events.add(new JSONObject(line));
                } catch (JSONException ignored) {
                    // A damaged line: skip it.
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + LOG_FILE, e);
        }
        return events;
    }

    // --- Labels --------------------------------------------------------------------

    /**
     * The speech model in use: "builtin", "english-builtin", the public file
     * name of a known downloadable model, or "imported" for any other file
     * (whose name the user may have chosen).
     */
    static String speechModel(Context ctx) {
        boolean english = ModelStore.hasEnglishModel(ctx) && ModelStore.useEnglish(ctx);
        String name = english ? ModelStore.englishModel(ctx) : ModelStore.activeModel(ctx);
        if (english && ModelStore.ENGLISH_BUILTIN.equals(name)) return "english-builtin";
        if (name == null || name.isEmpty()) return "builtin";
        return KnownModels.find(name) != null ? name : "imported";
    }

    private static String versionName(Context ctx) {
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    private static String day(Date date) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(date);
    }

    // --- Export ----------------------------------------------------------------------

    /** CSV columns, in order. */
    private static final String[] COLUMNS = {
            "date", "version", "build", "debug_mode", "type", "result", "next", "via", "perfect",
            "words", "chars", "rec_s", "wait_s", "edits", "keys", "deletes", "undos", "pastes",
            "auto_fixes", "voice_edits", "more_dictations", "secs_to_end", "auto_fix", "speech_model",
    };

    /**
     * The export: a readable summary per app version, then every event as
     * CSV (for a spreadsheet). Reads the log: call it off the main thread.
     */
    static String report(Context ctx) {
        List<JSONObject> events = events(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append("Ultra Voice Keyboard usage metrics (counts and timings only, never text)\n");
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
            dictationSummary(sb, entry.getValue());
        }

        sb.append("\nCSV\n").append(String.join(",", COLUMNS)).append('\n');
        for (JSONObject e : events) {
            for (int i = 0; i < COLUMNS.length; i++) {
                if (i > 0) sb.append(',');
                Object v = e.opt(COLUMNS[i]);
                if (v != null) sb.append(v);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static void dictationSummary(StringBuilder sb, List<JSONObject> events) {
        int total = 0, inserted = 0, empty = 0, cancelled = 0, error = 0;
        int perfect = 0, editedSent = 0, left = 0;
        long keys = 0, deletes = 0, undos = 0, pastes = 0, fixes = 0, voiceEdits = 0;
        List<Double> rec = new ArrayList<>();
        List<Double> wait = new ArrayList<>();
        // Length groups: inserted dictations, and the perfect ones among them.
        int[] groupLimits = {10, 30, 80};
        String[] groupNames = {"under 10 words", "10-29 words", "30-79 words", "80+ words"};
        int[] groupTotal = new int[groupNames.length];
        int[] groupPerfect = new int[groupNames.length];
        for (JSONObject e : events) {
            if (!"dictation".equals(e.optString("type"))) continue;
            total++;
            String result = e.optString("result");
            if ("empty".equals(result)) empty++;
            else if ("cancelled".equals(result)) cancelled++;
            else if ("error".equals(result)) error++;
            if (e.has("rec_s")) rec.add(e.optDouble("rec_s"));
            if (!"inserted".equals(result)) continue;
            inserted++;
            if (e.has("wait_s")) wait.add(e.optDouble("wait_s"));
            boolean isPerfect = e.optBoolean("perfect", false);
            if (isPerfect) perfect++;
            else if ("submitted".equals(e.optString("next"))) editedSent++;
            else left++;
            keys += e.optLong("keys");
            deletes += e.optLong("deletes");
            undos += e.optLong("undos");
            pastes += e.optLong("pastes");
            fixes += e.optLong("auto_fixes");
            voiceEdits += e.optLong("voice_edits");
            int words = e.optInt("words");
            int g = 0;
            while (g < groupLimits.length && words >= groupLimits[g]) g++;
            groupTotal[g]++;
            if (isPerfect) groupPerfect[g]++;
        }
        sb.append("Dictations: ").append(total)
                .append(" (inserted ").append(inserted)
                .append(", nothing heard ").append(empty)
                .append(", cancelled ").append(cancelled)
                .append(", error ").append(error).append(")\n");
        if (inserted == 0) return;
        sb.append("Perfect (sent with no edits): ").append(share(perfect, inserted)).append('\n');
        sb.append("Sent after edits: ").append(share(editedSent, inserted))
                .append(" | Not sent (left the field): ").append(share(left, inserted)).append('\n');
        sb.append(String.format(Locale.ROOT, "Median recording %.1f s | median wait for the text %.1f s%n",
                median(rec), median(wait)));
        List<String> groups = new ArrayList<>();
        for (int g = 0; g < groupNames.length; g++) {
            if (groupTotal[g] == 0) continue;
            groups.add(groupNames[g] + " " + share(groupPerfect[g], groupTotal[g]));
        }
        sb.append("Perfect by length: ").append(String.join("; ", groups)).append('\n');
        sb.append("Edits after dictations: typing ").append(keys).append(", deleting ").append(deletes)
                .append(", undo/redo ").append(undos).append(", paste ").append(pastes)
                .append(", Auto Fix ").append(fixes).append(", voice edit ").append(voiceEdits).append('\n');
    }

    private static String share(int part, int whole) {
        return String.format(Locale.ROOT, "%d of %d (%d%%)", part, whole,
                whole == 0 ? 0 : Math.round(100f * part / whole));
    }

    private static double median(List<Double> values) {
        if (values.isEmpty()) return 0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    /** How many events are kept (for the Advanced section); reads the log. */
    static int count(Context ctx) {
        return events(ctx).size();
    }
}
