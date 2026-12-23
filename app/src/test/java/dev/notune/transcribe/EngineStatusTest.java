package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.EnumSet;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The engine's status: the same codes on both sides, and what the keyboard makes of each. */
public class EngineStatusTest {

    private static final String TEXT = "Error: failed to open microphone: busy";

    @Test
    public void theEngineHasTheSameCodes() throws IOException {
        // Gradle runs the tests in the module directory (app/).
        Path root = Files.isDirectory(Paths.get("src/main")) ? Paths.get("..") : Paths.get(".");
        String rust = new String(Files.readAllBytes(root.resolve("src/status.rs")), StandardCharsets.UTF_8);
        Map<String, Integer> theirs = new TreeMap<>();
        Matcher m = Pattern.compile("(?m)^    ([A-Z]\\w+) = (\\d+),$").matcher(rust);
        while (m.find()) {
            // NoModel -> NO_MODEL
            theirs.put(m.group(1).replaceAll("(?<=[a-z])(?=[A-Z])", "_").toUpperCase(java.util.Locale.ROOT),
                    Integer.parseInt(m.group(2)));
        }
        Map<String, Integer> ours = new TreeMap<>();
        for (EngineStatus s : EngineStatus.values()) ours.put(s.name(), s.code);
        assertEquals(theirs, ours);
    }

    @Test
    public void everyCodeIsRead() {
        for (EngineStatus s : EngineStatus.values()) assertEquals(s, EngineStatus.of(s.code));
        // None the keyboard doesn't know: it goes on as it was.
        assertFalse(EngineStatus.of(99).busy());
        assertFalse(EngineStatus.of(-1).failed());
    }

    @Test
    public void whatEachMeans() {
        EnumSet<EngineStatus> busy = EnumSet.noneOf(EngineStatus.class);
        EnumSet<EngineStatus> failed = EnumSet.noneOf(EngineStatus.class);
        for (EngineStatus s : EngineStatus.values()) {
            if (s.busy()) busy.add(s);
            if (s.failed()) failed.add(s);
        }
        // A model loading in the background must not block the Speak key.
        assertEquals(EnumSet.of(EngineStatus.WAITING, EngineStatus.TRANSCRIBING), busy);
        assertEquals(EnumSet.of(EngineStatus.ERROR, EngineStatus.NO_MODEL), failed);
    }

    @Test
    public void whatTheSpeakKeySays() {
        SpeakNote noModel = SpeakNote.of(R.string.no_model_title, R.string.ime_no_model_hint);
        for (EngineStatus s : EngineStatus.values()) {
            for (boolean hasModel : new boolean[]{true, false}) {
                SpeakNote note = SpeakNote.after(s, TEXT, hasModel);
                String when = s + (hasModel ? "" : ", no model");
                switch (s) {
                    case ERROR:
                        assertEquals(when, SpeakNote.engine(TEXT), note);
                        break;
                    case CANCELED:
                        assertEquals(when, SpeakNote.of(R.string.ime_recording_discarded), note);
                        break;
                    case WAITING:
                    case TRANSCRIBING:
                        assertEquals(when, SpeakNote.NONE, note);
                        break;
                    default:
                        assertEquals(when, hasModel ? SpeakNote.NONE : noModel, note);
                }
            }
        }
    }

    @Test
    public void theEnginesWordsAreShownAsTheyAre() {
        assertEquals(TEXT, SpeakNote.engine(TEXT).in(null));
        assertEquals(null, SpeakNote.NONE.in(null));
        assertTrue(SpeakNote.NONE.equals(SpeakNote.of()));
    }
}
