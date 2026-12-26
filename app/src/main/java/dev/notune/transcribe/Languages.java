package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * The languages you speak, in your order, and the one on the keyboard's
 * language key. Each language has its own speech model: the one you chose
 * for it in Settings › Languages, or else the best installed model that
 * covers it. The language on the key decides the model and its language
 * hint, the keys' language, the word suggestions and which dictionary words
 * apply.
 *
 * <p>Kept in {@code languages.properties} in the app's files: the language
 * codes only, never anything you write. The speech engine reads the key's
 * model and hint from the {@code active_model} and {@code model_language}
 * files, which {@link #apply} writes (see src/config.rs).
 */
final class Languages {
    private static final String TAG = "Languages";
    static final String FILE_NAME = "languages.properties";
    private static final String KEY_LANGUAGES = "languages";
    private static final String KEY_CURRENT = "current";
    private static final String KEY_MODEL = "model.";
    private static final String KEY_LAYOUT = "layout.";
    private static final String KEY_ONLY_MINE = "only_mine";
    private static final String KEY_LEAD = "lead_phrase";
    /** A language's model value for the bundled model (imported models end in .gguf). */
    static final String BUILTIN = "builtin";

    /** The languages you can choose: what the speech models write, by code. */
    static final String[] OFFERED = {
            "en", "fr", "nl", "de", "es", "it", "pt", "pl", "ro", "sv", "da", "fi", "cs", "sk",
            "sl", "hr", "hu", "bg", "el", "et", "lv", "lt", "mt", "ru", "uk", "ca", "gl", "eu",
            "no", "is", "ga", "cy", "sq", "sr", "bs", "mk", "be", "tr", "ar", "he", "fa", "ur",
            "hi", "bn", "ta", "te", "th", "vi", "id", "ms", "tl", "zh", "ja", "ko", "sw", "af",
            "ka", "hy", "az", "kk",
    };

    /** The 25 European languages of Parakeet TDT v3 and Parakeet Ultra (the bundled model). */
    static final Set<String> PARAKEET_EUROPEAN = new HashSet<>(Arrays.asList(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it",
            "lv", "lt", "mt", "pl", "pt", "ro", "sk", "sl", "es", "sv", "ru", "uk"));
    private static final Set<String> SENSEVOICE = new HashSet<>(Arrays.asList("zh", "en", "ja", "ko", "yue"));
    private static final Set<String> COHERE_2 = new HashSet<>(Arrays.asList(
            "en", "fr", "de", "it", "es", "pt", "el", "nl", "pl", "zh", "ja", "ko", "vi", "ar"));
    private static final Set<String> ENGLISH_ONLY = Collections.singleton("en");

    private Languages() {}

    // --- The choice ---------------------------------------------------------------

    /** Your languages, the one on the key, the models you chose and "Only my languages". */
    static final class State {
        final List<String> languages = new ArrayList<>();
        String current;
        /** Language → the model you chose for it; absent = automatic. */
        final Map<String, String> models = new LinkedHashMap<>();
        /** Language → its letters' layout; absent = the language's usual one (see {@link #layoutOf}). */
        final Map<String, KeyLayout> layouts = new LinkedHashMap<>();
        boolean onlyMine = true;
        /** A short dictation goes after a phrase in the key's language ({@link LeadPhrase}). */
        boolean leadPhrase = true;

        /** The language on the key (the first one if the key's isn't chosen any more). */
        String current() {
            if (current != null && languages.contains(current)) return current;
            return languages.isEmpty() ? "en" : languages.get(0);
        }

        /** The language after the key's, round your languages. */
        String next() {
            if (languages.isEmpty()) return current();
            int i = languages.indexOf(current());
            return languages.get((i + 1) % languages.size());
        }

        State copy() {
            State s = new State();
            s.languages.addAll(languages);
            s.current = current;
            s.models.putAll(models);
            s.layouts.putAll(layouts);
            s.onlyMine = onlyMine;
            s.leadPhrase = leadPhrase;
            return s;
        }
    }

    static State parse(Properties p) {
        State s = new State();
        for (String code : p.getProperty(KEY_LANGUAGES, "").split(",")) {
            code = code.trim();
            if (!code.isEmpty() && !s.languages.contains(code)) s.languages.add(code);
        }
        s.current = p.getProperty(KEY_CURRENT);
        for (String name : p.stringPropertyNames()) {
            if (name.startsWith(KEY_MODEL)) s.models.put(name.substring(KEY_MODEL.length()), p.getProperty(name));
            KeyLayout layout = name.startsWith(KEY_LAYOUT) ? KeyLayout.of(p.getProperty(name)) : null;
            if (layout != null) s.layouts.put(name.substring(KEY_LAYOUT.length()), layout);
        }
        s.onlyMine = !"false".equals(p.getProperty(KEY_ONLY_MINE));
        s.leadPhrase = !"false".equals(p.getProperty(KEY_LEAD));
        return s;
    }

    static Properties toProperties(State s) {
        Properties p = new Properties();
        p.setProperty(KEY_LANGUAGES, String.join(",", s.languages));
        p.setProperty(KEY_CURRENT, s.current());
        for (Map.Entry<String, String> e : s.models.entrySet()) {
            if (s.languages.contains(e.getKey())) p.setProperty(KEY_MODEL + e.getKey(), e.getValue());
        }
        for (Map.Entry<String, KeyLayout> e : s.layouts.entrySet()) {
            if (s.languages.contains(e.getKey())) p.setProperty(KEY_LAYOUT + e.getKey(), e.getValue().label());
        }
        p.setProperty(KEY_ONLY_MINE, Boolean.toString(s.onlyMine));
        p.setProperty(KEY_LEAD, Boolean.toString(s.leadPhrase));
        return p;
    }

    /** A language tag's code as the list uses it: "fr-BE" → "fr", "nb" → "no", "iw" → "he". */
    static String code(String tag) {
        String p = LanguageCheck.primary(tag);
        switch (p) {
            case "nb": case "nn": return "no";
            case "iw": return "he";
            case "in": return "id";
            case "fil": return "tl";
            default: return p;
        }
    }

    /** The phone's languages (its language settings, in order), as codes the list has. */
    static List<String> fromPhone(List<String> tags) {
        List<String> out = new ArrayList<>();
        for (String tag : tags) {
            String c = code(tag);
            if (Arrays.asList(OFFERED).contains(c) && !out.contains(c)) out.add(c);
        }
        if (out.isEmpty()) out.add("en");
        return out;
    }

    /**
     * The choice of someone who used the EN / MULTI key (before 0.24): the
     * MULTI language with the main model, and English with the English model
     * if one was set; the key on the one last used. Null when nothing was set
     * (a new install: the phone's languages then).
     *
     * @param multiLanguage the old "Language with MULTI", null if never set
     * @param englishModel  the English model ("builtin" or a file), "" for none
     * @param useEnglish    EN was on
     * @param activeModel   the main model's file, "" for the bundled one
     */
    static State migrate(String multiLanguage, String englishModel, boolean useEnglish, String activeModel) {
        boolean english = englishModel != null && !englishModel.isEmpty();
        boolean main = activeModel != null && !activeModel.isEmpty();
        if (multiLanguage == null && !english && !main) return null;
        State s = new State();
        String multi = multiLanguage == null ? "fr" : multiLanguage;
        s.languages.add(multi);
        if (main) s.models.put(multi, activeModel);
        if (english) {
            if (!s.languages.contains("en")) s.languages.add("en");
            s.models.put("en", englishModel);
        }
        s.current = english && useEnglish ? "en" : multi;
        return s;
    }

    // --- Letters ----------------------------------------------------------------

    /**
     * A language's letters: the layout set for it, else the one chosen for
     * every language before 0.24.1 ({@code before}: the old AZERTY / QWERTY
     * setting, null if never set), else its usual one ({@link KeyLayout#forLanguage}).
     */
    static KeyLayout layoutOf(State s, String language, KeyLayout before) {
        KeyLayout set = s.layouts.get(language);
        if (set != null) return set;
        return before != null ? before : KeyLayout.forLanguage(language);
    }

    /** Adds a language at the end, on its usual letters (whatever the old setting was). */
    static void add(State s, String language) {
        if (s.languages.contains(language)) return;
        s.languages.add(language);
        s.layouts.put(language, KeyLayout.forLanguage(language));
    }

    // --- Models -----------------------------------------------------------------

    /** The languages a model writes; null when not known (it may write any). */
    static Set<String> coverage(String model) {
        String n = model.toLowerCase(Locale.ROOT);
        if (n.equals(BUILTIN) || n.contains("parakeet-ultra") || n.contains("parakeet-tdt-0.6b-v3")) {
            return PARAKEET_EUROPEAN;
        }
        if (n.contains("parakeet-unified-en") || n.contains("parakeet-tdt-0.6b-v2")
                || n.contains("parakeet-tdt_ctc-110m") || n.matches(".*[-_.]en[-_.].*")) {
            return ENGLISH_ONLY;
        }
        if (n.contains("sensevoice")) return SENSEVOICE;
        if (n.contains("cohere-transcribe-2.0")) return COHERE_2;
        return null;
    }

    /** True if the model is known to write the language. */
    static boolean knownToCover(String model, String language) {
        Set<String> c = coverage(model);
        return c != null && c.contains(code(language));
    }

    /** True unless the model is known not to write the language. */
    static boolean mayCover(String model, String language) {
        Set<String> c = coverage(model);
        return c == null || c.contains(code(language));
    }

    /** How good a model is, lower is better (the best of each kind first). */
    private static int rank(String model) {
        String n = model.toLowerCase(Locale.ROOT);
        if (n.contains("parakeet-unified-en")) return n.contains("q8") ? 0 : 1;
        if (n.contains("parakeet-tdt-0.6b-v2")) return 2;
        if (n.contains("parakeet-ultra")) return n.contains("q8") ? 3 : 4;
        if (n.equals(BUILTIN)) return 4;
        // Cohere Transcribe 2.0: better than Parakeet Ultra in long dictations
        // only, slower, and it can't take your words; its Nano is a little less
        // accurate (docs/models.md). So each is used where you choose it.
        if (n.contains("cohere-transcribe-2.0")) return n.contains("nano") ? 8 : 5;
        if (n.contains("parakeet-tdt-0.6b-v3")) return n.contains("q8") ? 6 : 7;
        // Best (Q8_0) wrote 29 of 36 English and French clips exactly, Light 26
        // (tools/transcription-bench).
        if (n.contains("nemotron")) return n.contains("q8") ? 9 : 10;
        if (n.contains("whisper") && n.contains("large")) return 11;
        if (n.contains("sensevoice")) return 12;
        if (n.contains("whisper")) return 13;
        if (n.contains("parakeet-tdt_ctc-110m")) return 14;
        return 15;
    }

    /**
     * The installed models for a language, best first: those known to write
     * it, then those that may (unknown imports, Whisper). {@code imported}:
     * the imported files; {@code builtin}: the bundled model is there.
     */
    static List<String> modelsFor(String language, List<String> imported, boolean builtin) {
        List<String> all = new ArrayList<>();
        if (builtin) all.add(BUILTIN);
        all.addAll(imported);
        List<String> known = new ArrayList<>();
        List<String> maybe = new ArrayList<>();
        for (String m : all) {
            if (knownToCover(m, language)) known.add(m);
            else if (mayCover(m, language)) maybe.add(m);
        }
        known.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        maybe.sort((a, b) -> Integer.compare(rank(a), rank(b)));
        known.addAll(maybe);
        return known;
    }

    /**
     * The model a language uses: the one chosen for it while it is still
     * installed, else the best installed one for it, else any installed model
     * (the bundled one first), else {@link #BUILTIN} (nothing installed).
     */
    static String modelOf(State s, String language, List<String> imported, boolean builtin) {
        String chosen = s.models.get(language);
        if (chosen != null && (chosen.equals(BUILTIN) ? builtin : imported.contains(chosen))) return chosen;
        List<String> fit = modelsFor(language, imported, builtin);
        if (!fit.isEmpty()) return fit.get(0);
        if (builtin || imported.isEmpty()) return BUILTIN;
        return imported.get(0);
    }

    /**
     * After an import: {@code model} is for this language ({@code yes}) or
     * not. When not, but it would be the automatic choice, the next best one
     * is chosen for the language instead (with no other, it stays).
     */
    static void use(State s, String language, String model, boolean yes, List<String> imported, boolean builtin) {
        if (yes) {
            s.models.put(language, model);
            return;
        }
        if (model.equals(s.models.get(language))) s.models.remove(language);
        if (!model.equals(modelOf(s, language, imported, builtin))) return;
        for (String other : modelsFor(language, imported, builtin)) {
            if (!other.equals(model)) {
                s.models.put(language, other);
                return;
            }
        }
    }

    // --- On the phone -------------------------------------------------------------

    private static State cached;
    private static long cachedStamp = -1;

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE_NAME);
    }

    private static long stampOf(File f) {
        return f.exists() ? f.lastModified() ^ (f.length() << 24) : 0;
    }

    /** Your choice (a copy: change it and {@link #save} it). Made from the old settings the first time. */
    static synchronized State get(Context c) {
        File f = file(c);
        long stamp = stampOf(f);
        if (cached != null && stamp == cachedStamp) return cached.copy();
        State s;
        if (f.exists()) {
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) {
                p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.w(TAG, "Could not read the languages", e);
            }
            s = parse(p);
        } else {
            s = BigKeysPrefs.migrateLanguages(c);
            Properties p = new Properties();
            if (s == null) {
                // A new install: the phone's languages, to be checked (the home card asks).
                s = new State();
                s.languages.addAll(fromPhone(phoneTags()));
                p = toProperties(s);
            } else {
                // From EN / MULTI: languages chosen already.
                p = toProperties(s);
                p.setProperty("confirmed", "true");
            }
            store(c, p);
            ModelStore.forgetEnglishModel(c);
        }
        if (s.languages.isEmpty()) s.languages.addAll(fromPhone(phoneTags()));
        cached = s;
        cachedStamp = stampOf(f);
        return s.copy();
    }

    /** Changes when your languages are saved (their letters, models…): the keyboard rebuilds its keys then. */
    static long stamp(Context c) {
        return stampOf(file(c));
    }

    /** True once the languages were saved (the home screen card asks to check them until then). */
    static boolean confirmed(Context c) {
        return "true".equals(read(c).getProperty("confirmed"));
    }

    static synchronized void save(Context c, State s) {
        Properties p = toProperties(s);
        p.setProperty("confirmed", "true");
        store(c, p);
        cached = null;
        apply(c);
    }

    private static void write(Context c, State s) {
        Properties p = toProperties(s);
        if (confirmed(c)) p.setProperty("confirmed", "true");
        store(c, p);
    }

    private static Properties read(Context c) {
        Properties p = new Properties();
        File f = file(c);
        if (!f.exists()) return p;
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Could not read the languages", e);
        }
        return p;
    }

    private static void store(Context c, Properties p) {
        try (FileOutputStream out = new FileOutputStream(file(c))) {
            java.io.Writer w = new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8);
            p.store(w, null);
            w.flush();
        } catch (IOException e) {
            Log.w(TAG, "Could not save the languages", e);
        }
    }

    /** The phone's language settings, in order. */
    static List<String> phoneTags() {
        List<String> tags = new ArrayList<>();
        android.os.LocaleList list = android.os.LocaleList.getDefault();
        for (int i = 0; i < list.size(); i++) tags.add(list.get(i).toLanguageTag());
        if (tags.isEmpty()) tags.add(Locale.getDefault().toLanguageTag());
        return tags;
    }

    /** The language on the key. */
    static String current(Context c) {
        return get(c).current();
    }

    /** Your languages, in your order. */
    static List<String> chosen(Context c) {
        return get(c).languages;
    }

    /** Puts the next language on the key; returns it. */
    static synchronized String rotate(Context c) {
        State s = get(c);
        s.current = s.next();
        write(c, s);
        cached = null;
        apply(c);
        return s.current;
    }

    static boolean onlyMine(Context c) {
        return get(c).onlyMine;
    }

    static boolean leadPhrase(Context c) {
        return get(c).leadPhrase;
    }

    /** A language's letters (AZERTY, QWERTY or QWERTZ). */
    static KeyLayout layout(Context c, String language) {
        return layoutOf(get(c), language, BigKeysPrefs.layoutBefore(c));
    }

    /** The model a language uses now ({@link #BUILTIN} or an imported file). */
    static String model(Context c, String language) {
        return modelOf(get(c), language, ModelStore.importedModels(c), ModelStore.hasBuiltinModel(c));
    }

    /**
     * Points the speech engine at the key's language: its model and its
     * language hint. Only writes what changed; the engine reloads on its
     * next use if the model did.
     */
    static void apply(Context c) {
        String language = current(c);
        String model = model(c, language);
        String file = BUILTIN.equals(model) ? "" : model;
        if (!file.equals(ModelStore.activeModel(c))) ModelStore.setActiveModel(c, file);
        if (!language.equals(AppSettings.read(c, AppSettings.Text.MODEL_LANGUAGE))) {
            AppSettings.write(c, AppSettings.Text.MODEL_LANGUAGE, language);
        }
    }

    /** A language's name in the phone's language: "fr" → "French". */
    static String name(String code) {
        return name(code, Locale.getDefault());
    }

    /** A language's name in {@code in}'s language, with a capital. */
    static String name(String code, Locale in) {
        String n = Locale.forLanguageTag(code).getDisplayLanguage(in);
        if (n.isEmpty() || n.equals(code)) return code;
        return n.substring(0, 1).toUpperCase(in) + n.substring(1);
    }

    /** A language's name as written inside a sentence ("allemand" in French, "German" in English). */
    static String nameInSentence(String code, Locale in) {
        String n = Locale.forLanguageTag(code).getDisplayLanguage(in);
        return n.isEmpty() ? code : n;
    }

    /** The key's label: "FR", "EN". */
    static String label(String code) {
        return code.toUpperCase(Locale.ROOT);
    }
}
