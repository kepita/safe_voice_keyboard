package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.Test;

/** The lead phrases: one per language, each with its text, readable as a second or two of 16 kHz audio. */
public class LeadPhraseTest {

    private static Path dir() {
        Path dir = Paths.get("src/main/assets/lead_phrase");
        return Files.isDirectory(dir) ? dir : Paths.get("app/src/main/assets/lead_phrase");
    }

    @Test
    public void everyPhraseHasItsTextAndEveryTextItsPhrase() throws Exception {
        Set<String> files;
        try (Stream<Path> s = Files.list(dir())) {
            files = s.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".wav"))
                    .map(n -> n.substring(0, n.length() - 4)).collect(Collectors.toSet());
        }
        assertEquals(LeadPhrase.TEXTS.keySet(), files);
        assertEquals(39, files.size());
        Set<String> offered = new HashSet<>(Arrays.asList(Languages.OFFERED));
        for (String language : files) assertTrue(language + " isn't offered", offered.contains(language));
    }

    @Test
    public void thePhrasesAreShortAndNotSilent() throws Exception {
        for (String language : LeadPhrase.TEXTS.keySet()) {
            float[] samples = LeadPhrase.pcm16(Files.readAllBytes(dir().resolve(language + ".wav")));
            double seconds = samples.length / 16000.0;
            assertTrue(language + ": " + seconds + " s", seconds > 0.8 && seconds < 3.0);
            float peak = 0;
            for (float s : samples) peak = Math.max(peak, Math.abs(s));
            assertTrue(language + " is silent", peak > 0.1f);
        }
    }
}
