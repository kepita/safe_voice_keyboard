package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Transcription A/B: the two texts of a dictation as they arrive, the pick, and what the results count. */
public class TranscriptionCompareTest {

    private boolean comparable = true;
    private double recorded = 3.2;
    private final FakeAbView panel = new FakeAbView();
    private final List<String> did = new ArrayList<>();
    private final List<Metrics.Event> events = new ArrayList<>();

    private final TranscriptionCompare compare = new TranscriptionCompare(new TranscriptionCompare.Host() {
        @Override
        public boolean comparable() {
            return comparable;
        }

        @Override
        public void takeAsUsual(String text) {
            did.add("as usual: " + text);
        }

        @Override
        public void opening() {
            did.add("opening");
        }

        @Override
        public AbView panel() {
            return panel;
        }

        @Override
        public String language() {
            return "fr";
        }

        @Override
        public String[] models() {
            return new String[]{"a.gguf", "a.gguf · no phrase"};
        }

        @Override
        public double recordedSecs() {
            return recorded;
        }

        @Override
        public String written(String text, String language) {
            return text.trim().isEmpty() ? null : TextRules.dropFinalFullStop(text.trim());
        }

        @Override
        public void dictate(String text, String language) {
            did.add("dictates " + language + ": " + text);
        }

        @Override
        public void record(Metrics.Event event) {
            events.add(event);
        }
    });

    private String picked() {
        assertEquals(1, events.size());
        return events.get(0).json.optString("picked");
    }

    @Test
    public void theOnePickedGoesInAsItWasTranscribed() {
        compare.arrived(false, "Bonjour Paul.", 0.8f);
        assertEquals(Arrays.asList("compares a and a · no phrase", "open", "A: Bonjour Paul (0.8)"), panel.shown);
        compare.arrived(true, "Bonjour Pole.", 1.4f);
        assertTrue(compare.isOpen());
        assertEquals("nothing goes in by itself", Collections.singletonList("opening"), did);
        compare.pick(true);
        assertEquals("dictates fr: Bonjour Pole.", did.get(1));
        assertEquals("B applied", panel.last());
        assertEquals("b", picked());
        assertEquals("a.gguf · no phrase", events.get(0).json.optString("b_model"));
        assertEquals(3.2, events.get(0).json.optDouble("rec_s"), 1e-9);
        assertEquals(1.4, events.get(0).json.optDouble("b_s"), 1e-6);
        assertFalse(compare.isOpen());
    }

    @Test
    public void aIsPickedBeforeBArrives() {
        recorded = Double.NaN;
        compare.arrived(false, "Bonjour", Float.NaN);
        compare.pick(false);
        assertEquals("a", picked());
        assertFalse("unknown times are left out", events.get(0).json.has("a_s"));
        assertFalse(events.get(0).json.has("rec_s"));
        int shown = panel.shown.size();
        compare.arrived(true, "Bonsoir", 1f);
        assertEquals("B comes too late", shown, panel.shown.size());
    }

    @Test
    public void theSameTextTwice() {
        compare.arrived(false, "Bonjour.", 1f);
        compare.arrived(true, "Bonjour", 2f);
        assertEquals("same 1.0 2.0", panel.last());
        compare.pick(true);
        assertEquals("same", picked());
        assertEquals("A's, as it was transcribed", "dictates fr: Bonjour.", did.get(1));
    }

    @Test
    public void neitherHeardAnything() {
        compare.arrived(false, " ", 1f);
        compare.arrived(true, "", 1f);
        assertEquals("hidden", panel.last());
        assertEquals("as an empty dictation", "dictates fr: ", did.get(1));
        assertFalse(compare.isOpen());
        assertEquals(Collections.emptyList(), events);
    }

    @Test
    public void closedWithoutAPick() {
        compare.arrived(false, "Bonjour", 1f);
        compare.close();
        assertEquals("neither", picked());
        assertEquals("nothing goes in", Collections.singletonList("opening"), did);
        compare.close();
        assertEquals(1, events.size());
    }

    @Test
    public void aRecordingThatIsntCompared() {
        // A voice edit's instruction, an e-mail address…: A's text as without the test, B's ignored.
        comparable = false;
        compare.arrived(false, "make it shorter", 1f);
        compare.arrived(true, "make it shorter", 1f);
        assertEquals(Collections.singletonList("as usual: make it shorter"), did);
        assertEquals(Collections.emptyList(), panel.shown);
        // The next one is compared again.
        comparable = true;
        compare.arrived(false, "Bonjour", 1f);
        compare.arrived(true, "Bonsoir", 1f);
        assertEquals("B: Bonsoir (1.0)", panel.last());
    }
}
