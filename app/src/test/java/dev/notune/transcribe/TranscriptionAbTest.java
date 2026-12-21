package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Transcription A/B's B: how it is stored for the engine, and its name in the results. */
public class TranscriptionAbTest {

    @Test
    public void theFileTheEngineReads() {
        // src/ab_config.rs parses these (tested there too).
        assertEquals("no_phrase", TranscriptionAb.fileText(TranscriptionAb.NO_PHRASE));
        assertEquals("no_hint", TranscriptionAb.fileText(TranscriptionAb.NO_HINT));
        assertEquals("model\nbuiltin", TranscriptionAb.fileText(Languages.BUILTIN));
        assertEquals("model\nwhisper-small-Q8_0.gguf", TranscriptionAb.fileText("whisper-small-Q8_0.gguf"));
    }

    @Test
    public void bsNameInTheResults() {
        // A variant is its own entry, named after A's model.
        assertEquals("builtin · no phrase", TranscriptionAb.bId(TranscriptionAb.NO_PHRASE, "builtin"));
        assertEquals("builtin · no hint", TranscriptionAb.bId(TranscriptionAb.NO_HINT, "builtin"));
        // Another model: its public name, the bundled one as "builtin", any other file as "imported".
        assertEquals("builtin", TranscriptionAb.bId(Languages.BUILTIN, "whisper-small-Q8_0.gguf"));
        assertEquals("whisper-small-Q8_0.gguf", TranscriptionAb.bId("whisper-small-Q8_0.gguf", "builtin"));
        assertEquals("imported", TranscriptionAb.bId("my own model.gguf", "builtin"));
    }

    @Test
    public void namesAsPeopleKnowThem() {
        assertEquals("Parakeet Ultra (built in)", TranscriptionAb.display("builtin"));
        assertEquals("Parakeet Ultra (built in) · no phrase", TranscriptionAb.display("builtin · no phrase"));
        assertEquals("nemotron-3.5-asr-streaming-0.6b-Q4_K_M", TranscriptionAb.display("nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf"));
    }
}
