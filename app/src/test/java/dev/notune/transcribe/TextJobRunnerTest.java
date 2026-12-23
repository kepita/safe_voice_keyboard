package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Auto Fix, voice edit and their A/B: every way one can end, what the text
 * is then, and what is said and counted.
 */
public class TextJobRunnerTest {

    private FakeField field = new FakeField("i have went home");
    private boolean capitals = true;
    private long now = 5_000;
    private final FakeAbView panel = new FakeAbView();
    private final FieldEditor editor = new FieldEditor(() -> now, e -> { });

    /** What was said under the Speak key: each message, 0 for none. */
    private final List<Integer> said = new ArrayList<>();
    /** The events of what didn't go in, and of what did ({@link #edits}: as what). */
    private final List<Metrics.Event> recorded = new ArrayList<>();
    private final List<Metrics.Event> followed = new ArrayList<>();
    private final List<Metrics.Edit> edits = new ArrayList<>();
    private final List<String> applied = new ArrayList<>();

    /** The model: answers when the test says so. */
    private LlmEngine.Answers answers;
    private int asked;
    private boolean stopped;

    private final TextJobRunner jobs = new TextJobRunner((a, requests) -> {
        answers = a;
        asked = requests.length;
        stopped = false;
        return () -> stopped = true;
    }, editor, () -> now, new TextJobRunner.Host() {
        @Override
        public TextField field() {
            return field;
        }

        @Override
        public boolean capitals() {
            return capitals;
        }

        @Override
        public Set<String> names() {
            return Collections.emptySet();
        }

        @Override
        public AbView panel() {
            return panel;
        }

        @Override
        public void runningChanged() { }

        @Override
        public void say(int... messages) {
            said.add(messages.length == 0 ? 0 : messages[0]);
        }

        @Override
        public void record(Metrics.Event event) {
            recorded.add(event);
        }

        @Override
        public void follow(Metrics.Event event, Metrics.Edit edit) {
            followed.add(event);
            edits.add(edit);
        }
    });

    private TextJob start(TextJob.Kind kind) {
        TextJob job = TextJob.read(kind, field, false);
        jobs.run(job, LlmEngine.Request.fix(job.original), new Metrics.Event(job.kind.type), applied::add);
        return job;
    }

    private void compare() {
        TextJob job = TextJob.read(TextJob.Kind.AUTO_FIX, field, false);
        jobs.compare(job, LlmEngine.Request.fix(job.original), LlmEngine.Request.fixB(job.original),
                Metrics.Type.AB_FIX, applied::add);
    }

    /** The model's answer (null: one that isn't used), after 1.5 s: 0.5 reading and 1 writing. */
    private void answer(int i, String text) {
        now += 1500;
        answers.onAnswer(i, new LlmEngine.Result(text, new double[]{2, 100, 0.5, 10, 1}), null);
    }

    private int lastSaid() {
        return said.get(said.size() - 1);
    }

    private static String result(List<Metrics.Event> events) {
        assertEquals(1, events.size());
        return events.get(0).json.optString("result");
    }

    // --- One answer: each way it ends -------------------------------------------------

    @Test
    public void applied() {
        for (TextJob.Kind kind : TextJob.Kind.values()) {
            field = new FakeField("i have went home");
            followed.clear();
            edits.clear();
            start(kind);
            assertTrue(jobs.isRunning(kind));
            answer(0, "I went home.");
            assertFalse(jobs.isRunning(kind));
            // Like a dictation: no final full stop.
            assertEquals("I went home", field.text());
            assertEquals("applied", result(followed));
            assertEquals(1.5, followed.get(0).json.optDouble("secs"), 1e-9);
            assertEquals(Collections.singletonList(kind.edit), edits);
            assertEquals(0, lastSaid());
            assertEquals("I went home", applied.get(applied.size() - 1));
            assertTrue(editor.undo(field, false));
            assertEquals("i have went home", field.text());
        }
        assertEquals("nothing else counted", Collections.emptyList(), recorded);
    }

    @Test
    public void unchanged() {
        field = new FakeField("I went home");
        start(TextJob.Kind.AUTO_FIX);
        answer(0, "I went home.");
        assertEquals("I went home", field.text());
        assertEquals("unchanged", result(followed));
        assertEquals("remembered as clean", Collections.singletonList("I went home"), applied);
    }

    @Test
    public void changedMeanwhile() {
        start(TextJob.Kind.AUTO_FIX);
        field.commit(" now");
        answer(0, "I went home");
        assertEquals("i have went home now", field.text());
        assertEquals("changed", result(recorded));
        assertEquals(R.string.ime_cleanup_changed, lastSaid());
        assertEquals(Collections.emptyList(), applied);
        assertEquals(Collections.emptyList(), followed);
    }

    @Test
    public void theFieldIsGone() {
        start(TextJob.Kind.VOICE_EDIT);
        field = null;
        answer(0, "I went home");
        assertEquals("changed", result(recorded));
    }

    @Test
    public void failed() {
        start(TextJob.Kind.AUTO_FIX);
        answers.onAnswer(0, null, new IllegalStateException("no model"));
        assertEquals("i have went home", field.text());
        assertEquals("failed", result(recorded));
        assertEquals(R.string.ime_cleanup_failed, lastSaid());
        assertFalse(jobs.isRunning(TextJob.Kind.AUTO_FIX));
    }

    @Test
    public void rejected() {
        for (String none : new String[]{null, "", " \n"}) {
            recorded.clear();
            start(TextJob.Kind.VOICE_EDIT);
            answer(0, none);
            assertEquals("i have went home", field.text());
            assertEquals("rejected", result(recorded));
            assertEquals("its times count", 0.5, recorded.get(0).json.optDouble("read_s"), 1e-9);
            assertEquals(R.string.ime_voice_edit_failed, lastSaid());
        }
    }

    @Test
    public void bothKeysAtOnce() {
        // Auto Fix can be tapped while a voice edit runs: each ends on its own.
        start(TextJob.Kind.VOICE_EDIT);
        LlmEngine.Answers edit = answers;
        start(TextJob.Kind.AUTO_FIX);
        edit.onAnswer(0, null, new IllegalStateException());
        assertFalse(jobs.isRunning(TextJob.Kind.VOICE_EDIT));
        assertTrue(jobs.isRunning(TextJob.Kind.AUTO_FIX));
    }

    // --- What it works on, and how the answer goes in ---------------------------------

    @Test
    public void aSelectionInsideASentence() {
        field = new FakeField("We ate and then we have went home. Bye");
        field.select(11, 34);
        start(TextJob.Kind.AUTO_FIX);
        answer(0, "Then we went home.");
        // Lower case as it goes on, and its full stop: more text follows.
        assertEquals("We ate and then we went home. Bye", field.text());
    }

    @Test
    public void theFinalFullStop() {
        assertEquals("Hello", TextJob.read(TextJob.Kind.AUTO_FIX, new FakeField("hello"), false)
                .finished("Hello.", true, Collections::emptySet));
        assertEquals("the setting keeps it", "Hello.",
                TextJob.read(TextJob.Kind.AUTO_FIX, new FakeField("hello"), true)
                        .finished("Hello.", true, Collections::emptySet));
        assertEquals("it was there", "Hello.",
                TextJob.read(TextJob.Kind.AUTO_FIX, new FakeField("hello. "), false)
                        .finished("Hello.", true, Collections::emptySet));
    }

    @Test
    public void nothingOrTooMuch() {
        assertTrue(TextJob.read(TextJob.Kind.AUTO_FIX, new FakeField(" \n"), false).isEmpty());
        char[] many = new char[TextJob.MAX_CHARS + 1];
        Arrays.fill(many, 'a');
        assertTrue(TextJob.read(TextJob.Kind.AUTO_FIX, new FakeField(new String(many)), false).isTooLong());
        assertFalse(TextJob.read(TextJob.Kind.AUTO_FIX, field, false).isTooLong());
    }

    // --- Two answers ------------------------------------------------------------------

    @Test
    public void eachAnswerIsShownAsItWouldGoIn() {
        compare();
        assertEquals(2, asked);
        assertTrue(jobs.isRunning(TextJob.Kind.AUTO_FIX));
        answer(0, "I went home.");
        assertEquals("A: I went home (1.5)", panel.last());
        answer(1, "Went home.");
        assertEquals("B: Went home (1.5)", panel.last());
        assertFalse("nothing left to write", jobs.isRunning(TextJob.Kind.AUTO_FIX));
        assertEquals("nothing goes in by itself", "i have went home", field.text());
    }

    @Test
    public void pickB() {
        compare();
        answer(0, "I went home.");
        answer(1, "Went home.");
        jobs.pick(true);
        assertEquals("Went home", field.text());
        assertEquals("B applied", panel.last());
        org.json.JSONObject e = followed.get(0).json;
        assertEquals("ab_fix", e.optString("type"));
        assertEquals("b", e.optString("picked"));
        assertEquals("applied", e.optString("result"));
        assertEquals(1.5, e.optDouble("a_s"), 1e-9);
        assertEquals("both loads", 4, e.optDouble("load_s"), 1e-9);
        assertEquals(Collections.singletonList("Went home"), applied);
        // It is over: nothing more to pick or close.
        jobs.pick(false);
        jobs.close();
        assertEquals("Went home", field.text());
        assertEquals(Collections.emptyList(), recorded);
    }

    @Test
    public void pickAWhileBIsWritten() {
        compare();
        LlmEngine.Answers old = answers;
        answer(0, "I went home.");
        jobs.pick(false);
        assertEquals("I went home", field.text());
        assertTrue("B is stopped", stopped);
        assertFalse(jobs.isRunning(TextJob.Kind.AUTO_FIX));
        // B's answer, already on its way, is ignored.
        int shown = panel.shown.size();
        old.onAnswer(1, new LlmEngine.Result("Late", null), null);
        assertEquals(shown, panel.shown.size());
    }

    @Test
    public void theSameAnswerTwice() {
        compare();
        answer(0, "I went home.");
        answer(1, "I went home");
        assertEquals("same 1.5 1.5", panel.last());
        jobs.pick(false);
        assertEquals("same", followed.get(0).json.optString("picked"));
        assertEquals("both applied", panel.last());
    }

    @Test
    public void neitherChangesAnything() {
        field = new FakeField("I went home");
        compare();
        answer(0, "I went home.");
        assertTrue(panel.last().endsWith("no change"));
        answer(1, "I went home.");
        assertEquals("nothing to change 1.5 1.5", panel.last());
        assertEquals("no_edit", recorded.get(0).json.optString("picked"));
        assertEquals(Collections.singletonList("I went home"), applied);
        // Closing the panel then isn't "neither".
        jobs.close();
        assertEquals(1, recorded.size());
    }

    @Test
    public void theOneThatChangesNothingIsPicked() {
        field = new FakeField("I went home");
        compare();
        answer(0, "I went home.");
        answer(1, "Home I went.");
        jobs.pick(false);
        assertEquals("A kept", panel.last());
        assertEquals("unchanged", result(recorded));
        assertEquals("untouched: nothing to undo", 0, field.seals);
    }

    @Test
    public void pickedAfterTheTextChanged() {
        compare();
        answer(0, "I went home.");
        answer(1, "Went home.");
        field.commit("!");
        jobs.pick(false);
        assertEquals("i have went home!", field.text());
        assertEquals("text changed", panel.last());
        assertEquals("changed", result(recorded));
        assertEquals(Collections.emptyList(), applied);
    }

    @Test
    public void closedWithoutAPick() {
        compare();
        answer(0, "I went home.");
        jobs.close();
        assertTrue(stopped);
        assertEquals("i have went home", field.text());
        assertEquals("neither", recorded.get(0).json.optString("picked"));
    }

    @Test
    public void anotherOneClosesTheOneOpen() {
        compare();
        compare();
        assertEquals("neither", recorded.get(0).json.optString("picked"));
        assertTrue(jobs.isRunning(TextJob.Kind.AUTO_FIX));
    }

    @Test
    public void oneOfThemFails() {
        compare();
        answers.onAnswer(0, null, new IllegalStateException());
        assertEquals("A: null (-)", panel.last());
        answer(1, "Went home.");
        jobs.pick(true);
        assertEquals("Went home", field.text());
        assertFalse(followed.get(0).json.has("a_s"));
    }

    @Test
    public void aVoiceEditCanBeComparedToo() {
        TextJob job = TextJob.read(TextJob.Kind.VOICE_EDIT, field, false);
        jobs.compare(job, LlmEngine.Request.edit(job.original, "make it shorter"),
                LlmEngine.Request.edit(job.original, "make it shorter"), Metrics.Type.AB_FIX, applied::add);
        assertTrue(jobs.isRunning(TextJob.Kind.VOICE_EDIT));
        answer(0, "Went home.");
        answer(1, "Home.");
        jobs.pick(true);
        assertEquals("Home", field.text());
        assertEquals(Collections.singletonList(Metrics.Edit.VOICE_EDIT), edits);
    }

    // --- Which answers are no good ----------------------------------------------------

    @Test
    public void whatEachRequestTurnsDown() {
        String text = "so um I went to to the shop yesterday";
        LlmEngine.Request fix = LlmEngine.Request.fix(text);
        LlmEngine.Request edit = LlmEngine.Request.edit(text, "make it shorter");
        boolean[] fixes = new boolean[5];
        boolean[] edits = new boolean[5];
        char[] rambling = new char[text.length() * 2 + 401];
        Arrays.fill(rambling, 'a');
        String[] tries = {"I went to the shop yesterday.", "", null, "The user wants me to rewrite dictated text.",
                new String(rambling)};
        for (int i = 0; i < tries.length; i++) {
            fixes[i] = fix.accepts(LlmEngine.DEFAULT_PROMPT, tries[i]);
            edits[i] = edit.accepts(LlmEngine.EDIT_PROMPT, tries[i]);
        }
        // A fix may be long (the model decides), but not about its instructions; an edit is only checked for its length.
        assertArrayEquals(new boolean[]{true, false, false, false, true}, fixes);
        assertArrayEquals(new boolean[]{true, false, false, true, false}, edits);
    }
}
