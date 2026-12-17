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

    /** Five quick replies: the 6th place on the Speak screen holds EN / MULTI and Read. */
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
    private static final String QWERTY = "qwerty";
    private static final String LIFT_TO_TYPE = "lift_to_type";
    private static final String FIX_ON_SPACE = "fix_on_space";
    private static final String LEARN_TYPING = "learn_typing";
    private static final String START_ON_SPEAK = "start_on_speak";
    /** Replies of the first Big keys build, before each voice model had its own: read as MULTI's. */
    private static final String OLD_REPLY = "reply_";
    private static final String REPLY_EN = "reply_en_";
    private static final String REPLY_MULTI = "reply_multi_";
    private static final String MULTI_LANGUAGE = "multi_language";

    /** The languages Big keys can speak: the app's translations. */
    static final String[] LANGUAGES = {"en", "fr", "de", "es", "it", "pt", "ru"};
    static final String DEFAULT_MULTI_LANGUAGE = "fr";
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

    /** AZERTY unless chosen otherwise; QWERTY by default where French isn't the phone's language. */
    static boolean isQwerty(Context c) {
        String v = load(c).getProperty(QWERTY);
        if (v != null) return v.equals("true");
        return !"fr".equals(Locale.getDefault().getLanguage());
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

    /** The language of Big keys with the MULTI voice model (French unless chosen otherwise). */
    static String multiLanguage(Context c) {
        String v = load(c).getProperty(MULTI_LANGUAGE, DEFAULT_MULTI_LANGUAGE);
        for (String l : LANGUAGES) {
            if (l.equals(v)) return v;
        }
        return DEFAULT_MULTI_LANGUAGE;
    }

    static void setMultiLanguage(Context c, String language) {
        Properties p = load(c);
        p.setProperty(MULTI_LANGUAGE, language);
        save(c, p);
    }

    /** Big keys' words follow the voice model: English for EN, the MULTI language otherwise. */
    static Locale locale(Context c, boolean english) {
        return Locale.forLanguageTag(english ? "en" : multiLanguage(c));
    }

    /** A context whose texts are in Big keys' language for this voice model. */
    static Context localized(Context base, Locale locale) {
        android.content.res.Configuration config =
                new android.content.res.Configuration(base.getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        return base.createConfigurationContext(config);
    }

    /**
     * The six quick replies of a voice model (each has its own): the user's
     * own, or the defaults of the language {@code c}'s resources are in.
     */
    static String[] replies(Context c, boolean english) {
        Properties p = load(c);
        String[] defaults = c.getResources().getStringArray(R.array.big_keys_default_replies);
        String[] out = new String[REPLY_COUNT];
        for (int i = 0; i < REPLY_COUNT; i++) {
            String v = own(p, english, i);
            out[i] = v != null ? v : i < defaults.length ? defaults[i] : "";
        }
        return out;
    }

    /** The user's own text for a reply, or null for the default. */
    private static String own(Properties p, boolean english, int i) {
        String v = p.getProperty((english ? REPLY_EN : REPLY_MULTI) + i);
        if (v == null && !english) v = p.getProperty(OLD_REPLY + i);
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

    static void setQwerty(Context c, boolean on) { set(c, QWERTY, on); }
    static void setLiftToType(Context c, boolean on) { set(c, LIFT_TO_TYPE, on); }
    static void setStartOnSpeak(Context c, boolean on) { set(c, START_ON_SPEAK, on); }
    /** An empty text goes back to the default reply. */
    static void setReply(Context c, boolean english, int i, String text) {
        Properties p = load(c);
        String key = (english ? REPLY_EN : REPLY_MULTI) + i;
        if (text == null || text.trim().isEmpty()) p.remove(key);
        else p.setProperty(key, text.trim());
        if (!english) p.remove(OLD_REPLY + i);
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
