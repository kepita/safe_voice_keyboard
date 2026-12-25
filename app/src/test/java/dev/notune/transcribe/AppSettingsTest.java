package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The settings' files. Phones and backups have them, so their names and what
 * they mean can't change: a new setting is added to the lists here, the
 * lines already there stay as they are.
 */
public class AppSettingsTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();
    private File dir;

    @Before
    public void setUp() {
        dir = folder.getRoot();
    }

    @Test
    public void switchesKeepTheirFilesAndDefaults() {
        Map<String, String> expected = new TreeMap<>();
        // The file, and what it means when it's there.
        expected.put("auto_record", "AUTO_RECORD on");
        expected.put("pause_audio_off", "PAUSE_AUDIO off");
        expected.put("stop_on_hide", "RECORD_IN_BACKGROUND off");
        expected.put("final_full_stop", "FINAL_FULL_STOP on");
        expected.put("full_stop_space_off", "SPACE_AFTER_FULL_STOP off");
        expected.put("metrics_off", "METRICS off");
        expected.put("llm_ab", "AUTO_FIX_AB on");
        expected.put("tap_select_off", "TAP_SELECT off");
        expected.put("developer_field_info", "FIELD_INFO on");
        expected.put("developer_mode", "DEVELOPER_MODE_ON on");
        expected.put("debug_mode_off", "DEVELOPER_MODE_OFF on");
        expected.put("onboarding_done", "ONBOARDING_DONE on");
        expected.put("settings_v1", "MIGRATED_V1 on");
        expected.put("pause_audio", "OLD_PAUSE_AUDIO on");
        expected.put("use_english_model", "OLD_USE_ENGLISH on");
        Map<String, String> now = new TreeMap<>();
        for (AppSettings.Switch s : AppSettings.Switch.values()) now.put(s.file, s + (s.byDefault ? " off" : " on"));
        assertEquals(expected, now);
    }

    @Test
    public void textsKeepTheirFiles() {
        Map<String, String> expected = new TreeMap<>();
        expected.put("active_model", "ACTIVE_MODEL");
        expected.put("model_language", "MODEL_LANGUAGE");
        expected.put("model_threads", "MODEL_THREADS");
        expected.put("ab_transcribe", "TRANSCRIPTION_AB");
        expected.put("theme_mode", "THEME");
        expected.put("llm_model", "LLM_MODEL");
        expected.put("llm_prompt", "LLM_PROMPT");
        expected.put("llm_prompt_b", "LLM_PROMPT_B");
        expected.put("llm_edit_prompt", "LLM_EDIT_PROMPT");
        expected.put("llm_lookup", "LLM_LOOKUP");
        expected.put("metrics_install_id", "METRICS_ID");
        expected.put("english_model", "OLD_ENGLISH_MODEL");
        Map<String, String> now = new TreeMap<>();
        for (AppSettings.Text t : AppSettings.Text.values()) now.put(t.file, t.toString());
        assertEquals(expected, now);
    }

    @Test
    public void aSwitchIsItsDefaultUntilChanged() {
        for (AppSettings.Switch s : AppSettings.Switch.values()) {
            File f = new File(dir, s.file);
            assertEquals(s.file, s.byDefault, AppSettings.isOn(dir, s));
            // The other way: a file, also when set twice.
            AppSettings.set(dir, s, !s.byDefault);
            AppSettings.set(dir, s, !s.byDefault);
            assertTrue(s.file, f.exists());
            assertEquals(s.file, !s.byDefault, AppSettings.isOn(dir, s));
            // Back to the default: no file.
            AppSettings.set(dir, s, s.byDefault);
            AppSettings.set(dir, s, s.byDefault);
            assertFalse(s.file, f.exists());
            assertEquals(s.file, s.byDefault, AppSettings.isOn(dir, s));
        }
    }

    @Test
    public void theFilesOfEarlierVersionsMeanTheSame() throws IOException {
        for (String name : new String[]{"auto_record", "stop_on_hide", "pause_audio_off", "full_stop_space_off"}) {
            assertTrue(new File(dir, name).createNewFile());
        }
        assertTrue(AppSettings.isOn(dir, AppSettings.Switch.AUTO_RECORD));
        assertFalse(AppSettings.isOn(dir, AppSettings.Switch.RECORD_IN_BACKGROUND));
        assertFalse(AppSettings.isOn(dir, AppSettings.Switch.PAUSE_AUDIO));
        assertFalse(AppSettings.isOn(dir, AppSettings.Switch.SPACE_AFTER_FULL_STOP));
        Files.write(new File(dir, "model_threads").toPath(), "4\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("4", AppSettings.read(dir, AppSettings.Text.MODEL_THREADS));
    }

    @Test
    public void textsAreKeptWhole() throws IOException {
        AppSettings.Text t = AppSettings.Text.LLM_PROMPT;
        assertEquals("", AppSettings.read(dir, t));
        assertTrue(AppSettings.write(dir, t, "  Corrige l’été :\n- « ça » 😀\n "));
        assertEquals("Corrige l’été :\n- « ça » 😀", AppSettings.read(dir, t));
        assertArrayEquals("Corrige l’été :\n- « ça » 😀".getBytes(StandardCharsets.UTF_8),
                Files.readAllBytes(new File(dir, "llm_prompt").toPath()));
    }

    @Test
    public void aBlankTextIsNone() {
        AppSettings.Text t = AppSettings.Text.ACTIVE_MODEL;
        for (String blank : new String[]{"", " \n", null}) {
            assertTrue(AppSettings.write(dir, t, "parakeet.gguf"));
            assertTrue(AppSettings.write(dir, t, blank));
            // No file: the engine loads the bundled model.
            assertFalse(new File(dir, "active_model").exists());
            assertEquals("", AppSettings.read(dir, t));
        }
        // Nothing there already: fine too.
        assertTrue(AppSettings.write(dir, t, null));
    }

    /** Every setting's file name. */
    private static List<String> names() {
        List<String> names = new ArrayList<>();
        for (AppSettings.Switch s : AppSettings.Switch.values()) names.add(s.file);
        for (AppSettings.Text t : AppSettings.Text.values()) names.add(t.file);
        return names;
    }

    private static Map<String, String> sources(String folder, String ending) throws IOException {
        // Gradle runs the tests in the module directory (app/).
        Path root = Files.isDirectory(Paths.get("src/main")) ? Paths.get("..") : Paths.get(".");
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> files = Files.list(root.resolve(folder))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(ending))::iterator) {
                out.put(p.getFileName().toString(), new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
            }
        }
        assertFalse(folder, out.isEmpty());
        return out;
    }

    @Test
    public void noNameIsWrittenTwice() throws IOException {
        List<String> names = names();
        assertEquals("two settings share a file", names.size(), new TreeSet<>(names).size());
        for (Map.Entry<String, String> source : sources("app/src/main/java/dev/notune/transcribe", ".java").entrySet()) {
            String file = source.getKey();
            if (file.equals("AppSettings.java")) continue;
            for (String name : names) {
                // Also the type of a metrics event: another thing with the same name.
                if (name.equals("ab_transcribe") && (file.equals("Metrics.java") || file.equals("ModelMatrix.java"))) {
                    continue;
                }
                assertFalse(name + " is in " + file + ": use AppSettings",
                        source.getValue().contains("\"" + name + "\""));
            }
        }
    }

    @Test
    public void theEngineReadsTheSameFiles() throws IOException {
        TreeSet<String> read = new TreeSet<>();
        Pattern constant = Pattern.compile("const \\w+_FILE: &str = \"(\\w+)\"");
        for (String source : sources("src", ".rs").values()) {
            Matcher m = constant.matcher(source);
            while (m.find()) read.add(m.group(1));
        }
        assertEquals(new TreeSet<>(Arrays.asList(
                AppSettings.Text.ACTIVE_MODEL.file, AppSettings.Text.MODEL_LANGUAGE.file,
                AppSettings.Text.MODEL_THREADS.file, AppSettings.Text.TRANSCRIPTION_AB.file)), read);
    }

    @Test
    public void backupsHaveEverySettingButThisPhonesOwn() {
        TreeSet<String> leftOut = new TreeSet<>();
        for (String name : names()) if (!Backup.isBackupName(name)) leftOut.add(name);
        // The models picked on this phone, its metrics id, and its first start.
        assertEquals(new TreeSet<>(Arrays.asList(
                "active_model", "english_model", "llm_model", "metrics_install_id", "onboarding_done")), leftOut);
    }

    @Test
    public void whatCantBeWrittenIsSaid() {
        assertFalse(AppSettings.write(new File(dir, "missing"), AppSettings.Text.THEME, "1"));
        // A switch stays as it was.
        AppSettings.set(new File(dir, "missing"), AppSettings.Switch.AUTO_RECORD, true);
        assertFalse(AppSettings.isOn(new File(dir, "missing"), AppSettings.Switch.AUTO_RECORD));
    }
}
