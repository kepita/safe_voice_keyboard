package dev.notune.transcribe;

import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.Test;

/** The lead phrases ship for English and French, readable as 16 kHz audio of a second or two. */
public class LeadPhraseTest {

    @Test
    public void thePhrasesAreThereAndShort() throws Exception {
        Path dir = Paths.get("src/main/assets/lead_phrase");
        if (!Files.isDirectory(dir)) dir = Paths.get("app/src/main/assets/lead_phrase");
        for (String language : LeadPhrase.TEXTS.keySet()) {
            float[] samples = LeadPhrase.pcm16(Files.readAllBytes(dir.resolve(language + ".wav")));
            double seconds = samples.length / 16000.0;
            assertTrue(language + ": " + seconds + " s", seconds > 0.8 && seconds < 2.5);
            float peak = 0;
            for (float s : samples) peak = Math.max(peak, Math.abs(s));
            assertTrue(language + " is silent", peak > 0.1f);
        }
    }
}
