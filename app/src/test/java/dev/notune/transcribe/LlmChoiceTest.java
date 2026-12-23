package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The language model recommended for a phone: Gemma 4 E2B from 8 GB of memory, Qwen3.5 2B below. */
public class LlmChoiceTest {

    private static final long GIB = 1024L * 1024 * 1024;

    private static long gib(double gb) {
        return (long) (gb * GIB);
    }

    @Test
    public void whatPhonesReportIsRoundedUpToWhatTheyAreSoldWith() {
        // Phones report a little less than they are sold with.
        assertEquals(8, LlmChoice.advertisedGb(gib(7.4)));
        assertEquals(8, LlmChoice.advertisedGb(gib(7.9)));
        assertEquals(6, LlmChoice.advertisedGb(gib(5.5)));
        assertEquals(12, LlmChoice.advertisedGb(gib(11.2)));
        assertEquals(16, LlmChoice.advertisedGb(gib(15.0)));
        assertEquals(4, LlmChoice.advertisedGb(gib(3.6)));
        assertEquals(8, LlmChoice.advertisedGb(8 * GIB));
        // Unknown.
        assertEquals(0, LlmChoice.advertisedGb(0));
        // Beyond the list: the next multiple of 8.
        assertEquals(40, LlmChoice.advertisedGb(gib(36)));
    }

    @Test
    public void gemmaFromEightGigabytes() {
        assertEquals(LlmChoice.Model.GEMMA, LlmChoice.recommend(8));
        assertEquals(LlmChoice.Model.GEMMA, LlmChoice.recommend(16));
        assertEquals(LlmChoice.Model.QWEN, LlmChoice.recommend(6));
        assertEquals(LlmChoice.Model.QWEN, LlmChoice.recommend(4));
        // Memory unknown: the one that needs less.
        assertEquals(LlmChoice.Model.QWEN, LlmChoice.recommend(0));
        // A phone sold with 8 GB, reporting 7.4 GB, gets Gemma.
        assertEquals(LlmChoice.Model.GEMMA, LlmChoice.recommend(LlmChoice.advertisedGb(gib(7.4))));
    }

    @Test
    public void bothAreKnownDownloads() {
        assertEquals(2841481184L, LlmChoice.Model.GEMMA.size());
        assertEquals(1214873856L, LlmChoice.Model.QWEN.size());
        assertEquals(LlmChoice.Model.QWEN, LlmChoice.Model.GEMMA.other());
        for (LlmChoice.Model m : LlmChoice.Model.values()) {
            assertEquals(m.file, m.url.substring(m.url.lastIndexOf('/') + 1));
        }
    }
}
