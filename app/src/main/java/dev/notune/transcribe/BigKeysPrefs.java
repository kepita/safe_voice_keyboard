package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Properties;

/**
 * The keyboard's settings (Big keys, the only keyboard): one small properties file in the app's files dir,
 * like the other settings files, read by the keyboard service each time it
 * opens. The quick replies are the user's own phrases for the speak
 * screen; they stay on the phone and never go into the metrics.
 */
final class BigKeysPrefs {
    private static final String TAG = "BigKeysPrefs";
    private static final String FILE_NAME = "big_keys.properties";

    /** Five quick replies: the 6th place on the Speak screen holds the language key and Read. */
    static final int REPLY_COUNT = 5;
    static final int EMOJI_COUNT = 4;

    /** What the favourite emoji keys go round, in this order. */
    static final String[] EMOJI_CHOICES = {"❤️", "😘", "👍", "😂", "🙏", "😊", "🌹", "👋", "🎉", "😢"};

    /** The 0.4 and 0.5 size choice (Large = true), read only to start the slider there. */
    private static final String LARGE = "large";
    private static final String HEIGHT = "height_percent";

    /**
     * The keyboard's height, in percent of the screen's: the Settings
     * slider's range and default.
     */
    static final int HEIGHT_MIN = 30;
    static final int HEIGHT_MAX = 60;
    static final int HEIGHT_DEFAULT = 36;
    /** Before 0.24.1: QWERTY (true) or AZERTY (false) for every language. */
    private static final String QWERTY = "qwerty";
    private static final String LIFT_TO_TYPE = "lift_to_type";
    private static final String FIX_ON_SPACE = "fix_on_space";
    private static final String LEARN_TYPING = "learn_typing";
    private static final String START_ON_SPEAK = "start_on_speak";
    /** Replies of the first Big keys build, before each voice model had its own: read as MULTI's. */
    private static final String OLD_REPLY = "reply_";
    /** A language's replies: "reply_fr_0". English's were EN's ("reply_en_0") already. */
    private static final String REPLY = "reply_";
    /** Before 0.24: MULTI's replies, and MULTI's language (read as that language's replies). */
    private static final String REPLY_MULTI = "reply_multi_";
    private static final String MULTI_LANGUAGE = "multi_language";
    private static final String DEFAULT_MULTI_LANGUAGE = "fr";
    private static final String EMOJI = "emoji_";

    private BigKeysPrefs() {}

    /**
     * The keyboard's height in percent of the screen's height, from the
     * Settings slider; before it was set, what Big keys'
     * old size choice gave (Normal 36 %, Large 44 %).
     */
    static int heightPercent(Context c) {
        Properties p = load(c);
        String v = p.getProperty(HEIGHT);
        if (v == null) return p.getProperty(LARGE, "false").equals("true") ? 44 : HEIGHT_DEFAULT;
        try {
            return Math.max(HEIGHT_MIN, Math.min(HEIGHT_MAX, Integer.parseInt(v.trim())));
        } catch (NumberFormatException e) {
            return HEIGHT_DEFAULT;
        }
    }

    /** Held delete: one more word this often, in milliseconds (the Settings slider). */
    static final int DELETE_REPEAT_MIN = 100;
    static final int DELETE_REPEAT_MAX = 600;
    static final int DELETE_REPEAT_DEFAULT = 250;
    private static final String DELETE_REPEAT = "delete_repeat_ms";

    static int deleteRepeatMs(Context c) {
        String v = load(c).getProperty(DELETE_REPEAT);
        if (v == null) return DELETE_REPEAT_DEFAULT;
        try {
            return Math.max(DELETE_REPEAT_MIN, Math.min(DELETE_REPEAT_MAX, Integer.parseInt(v.trim())));
        } catch (NumberFormatException e) {
            return DELETE_REPEAT_DEFAULT;
        }
    }

    static void setDeleteRepeatMs(Context c, int ms) {
        Properties p = load(c);
        p.setProperty(DELETE_REPEAT,
                Integer.toString(Math.max(DELETE_REPEAT_MIN, Math.min(DELETE_REPEAT_MAX, ms))));
        save(c, p);
    }

    static void setHeightPercent(Context c, int percent) {
        Properties p = load(c);
        p.setProperty(HEIGHT, Integer.toString(Math.max(HEIGHT_MIN, Math.min(HEIGHT_MAX, percent))));
        p.remove(LARGE);
        save(c, p);
    }

    /**
     * The letters chosen for every language before 0.24.1 (Settings ›
     * Keyboard's AZERTY / QWERTY), or null if never chosen. The languages you
     * had keep it; each language now has its own ({@link Languages#layout}).
     */
    static KeyLayout layoutBefore(Context c) {
        String v = load(c).getProperty(QWERTY);
        if (v == null) return null;
        return v.equals("true") ? KeyLayout.QWERTY : KeyLayout.AZERTY;
    }

    static boolean liftToType(Context c) {
        return load(c).getProperty(LIFT_TO_TYPE, "true").equals("true");
    }

    /** The space bar replaces a clear slip with the best suggestion (off by default). */
    static boolean fixOnSpace(Context c) {
        return load(c).getProperty(FIX_ON_SPACE, "false").equals("true");
    }

    static void setFixOnSpace(Context c, boolean on) { set(c, FIX_ON_SPACE, on); }

    /** Suggestions learn the words you write, kept on the phone (on by default). */
    static boolean learnTyping(Context c) {
        return load(c).getProperty(LEARN_TYPING, "true").equals("true");
    }

    static void setLearnTyping(Context c, boolean on) { set(c, LEARN_TYPING, on); }

    static boolean startOnSpeak(Context c) {
        return load(c).getProperty(START_ON_SPEAK, "true").equals("true");
    }

    /**
     * Your languages from the EN / MULTI settings of before 0.24 (see
     * {@link Languages#migrate}), or null if none was set.
     */
    static Languages.State migrateLanguages(Context c) {
        return Languages.migrate(load(c).getProperty(MULTI_LANGUAGE), ModelStore.ensureValidEnglishSelection(c),
                ModelStore.useEnglish(c), ModelStore.activeModel(c));
    }

    /** Big keys' words are in the language on the language key. */
    static Locale locale(String language) {
        return Locale.forLanguageTag(language);
    }

    /** A context whose texts are in Big keys' language (English where the app has no translation). */
    static Context localized(Context base, Locale locale) {
        android.content.res.Configuration config =
                new android.content.res.Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        return base.createConfigurationContext(config);
    }

    /**
     * The quick replies of a language (each has its own): the user's own, or
     * the defaults of the language {@code c}'s resources are in.
     */
    static String[] replies(Context c, String language) {
        Properties p = load(c);
        String[] defaults = c.getResources().getStringArray(R.array.big_keys_default_replies);
        String[] out = new String[REPLY_COUNT];
        for (int i = 0; i < REPLY_COUNT; i++) {
            String v = own(p, language, i);
            out[i] = v != null ? v : i < defaults.length ? defaults[i] : "";
        }
        return out;
    }

    /** The user's own text for a reply, or null for the default. */
    private static String own(Properties p, String language, int i) {
        String v = p.getProperty(REPLY + language + "_" + i);
        if (v == null && language.equals(p.getProperty(MULTI_LANGUAGE, DEFAULT_MULTI_LANGUAGE))) {
            // Written with MULTI before 0.24 (or in the first build).
            v = p.getProperty(REPLY_MULTI + i);
            if (v == null) v = p.getProperty(OLD_REPLY + i);
        }
        return v != null && !v.trim().isEmpty() ? v.trim() : null;
    }

    static String[] emoji(Context c) {
        Properties p = load(c);
        String[] out = new String[EMOJI_COUNT];
        for (int i = 0; i < EMOJI_COUNT; i++) {
            out[i] = p.getProperty(EMOJI + i, EMOJI_CHOICES[i]);
        }
        return out;
    }

    static void setLiftToType(Context c, boolean on) { set(c, LIFT_TO_TYPE, on); }
    static void setStartOnSpeak(Context c, boolean on) { set(c, START_ON_SPEAK, on); }
    /** An empty text goes back to the default reply. */
    static void setReply(Context c, String language, int i, String text) {
        Properties p = load(c);
        String key = REPLY + language + "_" + i;
        if (text == null || text.trim().isEmpty()) p.remove(key);
        else p.setProperty(key, text.trim());
        if (language.equals(p.getProperty(MULTI_LANGUAGE, DEFAULT_MULTI_LANGUAGE))) {
            p.remove(REPLY_MULTI + i);
            p.remove(OLD_REPLY + i);
        }
        save(c, p);
    }

    static void setEmoji(Context c, int i, String emoji) {
        Properties p = load(c);
        p.setProperty(EMOJI + i, emoji);
        save(c, p);
    }

    /** Changes when any setting changes: the keyboard rebuilds its view then. */
    static long stamp(Context c) {
        File f = file(c);
        return saves * 31 + (f.exists() ? f.lastModified() : 0);
    }

    /** Saves in this process (the app and the keyboard share it). */
    private static volatile long saves;

    private static void set(Context c, String key, boolean on) {
        Properties p = load(c);
        p.setProperty(key, on ? "true" : "false");
        save(c, p);
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    private static Properties load(Context c) {
        Properties p = new Properties();
        File f = file(c);
        if (!f.exists()) return p;
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Could not read the Big keys settings", e);
        }
        return p;
    }

    private static void save(Context c, Properties p) {
        try (FileOutputStream out = new FileOutputStream(file(c))) {
            java.io.Writer w = new java.io.OutputStreamWriter(out, java.nio.charset.StandardCharsets.UTF_8);
            p.store(w, null);
            w.flush();
            saves++;
        } catch (IOException e) {
            Log.w(TAG, "Could not save the Big keys settings", e);
        }
    }
}
