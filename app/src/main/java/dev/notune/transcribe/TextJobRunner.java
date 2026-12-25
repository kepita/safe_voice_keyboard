package dev.notune.transcribe;

import java.util.EnumSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Puts a text through the language model ({@link TextJob}), for Auto Fix and
 * voice edit alike: asks for an answer, or for two to choose from (A/B);
 * finishes it as a dictation would be; puts it in the text's place if that
 * hasn't changed meanwhile; and counts how it went. What is asked, and which
 * answers are no good, is in the {@link LlmEngine.Request}.
 */
final class TextJobRunner {

    /** The keyboard around it. */
    interface Host {
        /** The text field the keyboard is in now, or null. */
        TextField field();

        /** It takes a capital at a sentence's start. */
        boolean capitals();

        /** Your dictionary's words that start with a capital (see {@link TextRules#continueSentence}). */
        Set<String> names();

        /** Where two answers are shown. */
        AbView panel();

        /** A job started or ended: {@link #isRunning} has changed. */
        void runningChanged();

        /** Shows one of the app's messages, or none. */
        void say(int... messages);

        /** Counts a job that ended without changing the text. */
        void record(Metrics.Event event);

        /** Counts a job whose text went in: an {@code edit} of the steps before it, then followed itself. */
        void follow(Metrics.Event event, Metrics.Edit edit);
    }

    /** The language model. */
    interface Model {
        /**
         * Asks for an answer to each request, one after the other; {@code
         * answers} hears of each on the main thread. Running what it returns
         * stops what is left.
         */
        Runnable ask(LlmEngine.Answers answers, LlmEngine.Request... requests);
    }

    private final Model model;
    private final FieldEditor editor;
    private final LongSupplier clock;
    private final Host host;
    private final EnumSet<TextJob.Kind> running = EnumSet.noneOf(TextJob.Kind.class);
    /** The two answers being written or chosen from, or null. */
    private Comparison open;

    /** @param clock the time in ms */
    TextJobRunner(Model model, FieldEditor editor, LongSupplier clock, Host host) {
        this.model = model;
        this.editor = editor;
        this.clock = clock;
        this.host = host;
    }

    /** The language model is working on one of these. */
    boolean isRunning(TextJob.Kind kind) {
        return running.contains(kind);
    }

    /** Two texts to choose from are shown, or on their way (Auto Fix A/B). */
    boolean isOpen() {
        return open != null;
    }

    private void started(TextJob job) {
        running.add(job.kind);
        host.runningChanged();
        host.say();
    }

    private void ended(TextJob job) {
        running.remove(job.kind);
        host.runningChanged();
    }

    // --- One answer -------------------------------------------------------------------

    /**
     * Asks for an answer and puts it in the text's place. Any good answer
     * goes in: the model decides, and Undo brings the text back.
     * {@code event} is the job's in the metrics; {@code applied} hears of
     * the text that went in.
     */
    void run(TextJob job, LlmEngine.Request request, Metrics.Event event, Consumer<String> applied) {
        started(job);
        long since = clock.getAsLong();
        model.ask((i, result, error) -> {
            ended(job);
            event.put("secs", (clock.getAsLong() - since) / 1000.0).llm(result);
            String answer = textOf(result, error);
            if (answer == null) {
                host.record(event.put("result", error != null ? Metrics.Result.FAILED : Metrics.Result.REJECTED));
                host.say(job.kind.failed);
                return;
            }
            event.put("out_chars", answer.trim().length());
            String text = finished(job, answer);
            if (!put(job, text, event)) {
                host.say(R.string.ime_cleanup_changed);
                return;
            }
            host.say();
            applied.accept(text);
        }, request);
    }

    /** The answer, or null for none (the request turned it down, or the model failed). */
    private static String textOf(LlmEngine.Result result, Exception error) {
        String text = error != null || result == null ? null : result.text;
        return text == null || text.trim().isEmpty() ? null : text;
    }

    private String finished(TextJob job, String answer) {
        return job.finished(answer, host.capitals(), host::names);
    }

    /** Puts {@code text} in the job's text's place and counts it. False (counted too) if that has changed. */
    private boolean put(TextJob job, String text, Metrics.Event event) {
        TextField field = host.field();
        if (field == null || !editor.replaceIfUnchanged(field, job.selection, job.original, text)) {
            host.record(event.put("result", Metrics.Result.CHANGED));
            return false;
        }
        // Followed until sent or left: was it enough?
        host.follow(event.put("result", job.isUnchanged(text) ? Metrics.Result.UNCHANGED : Metrics.Result.APPLIED),
                job.kind.edit);
        return true;
    }

    // --- Two answers to choose from (A/B) ---------------------------------------------

    /** A job with two answers: their final texts as they arrive, and what the metrics count. */
    private static final class Comparison {
        final TextJob job;
        final Metrics.Type type;
        final Consumer<String> applied;
        /** A's and B's texts, as they would go into the field (null until done, or without an answer). */
        final String[] texts = new String[2];
        final double[] secs = {Double.NaN, Double.NaN};
        double loadSecs;
        Runnable stop;
        /** Both texts are the same: shown as one card. */
        boolean same;

        Comparison(TextJob job, Metrics.Type type, Consumer<String> applied) {
            this.job = job;
            this.type = type;
            this.applied = applied;
        }

        /** The event, with both times so far: never any text. */
        Metrics.Event event(Metrics.Pick pick) {
            Metrics.Event e = new Metrics.Event(type).length(job.original)
                    .put("picked", pick).put("load_s", loadSecs);
            if (!Double.isNaN(secs[0])) e.put("a_s", secs[0]);
            if (!Double.isNaN(secs[1])) e.put("b_s", secs[1]);
            if (texts[0] != null) e.put("a_out_chars", texts[0].trim().length());
            if (texts[1] != null) e.put("b_out_chars", texts[1].trim().length());
            return e;
        }
    }

    /**
     * Asks for two answers and shows each as it arrives, to pick one from
     * ({@link #pick}, {@link #close}). {@code type}: what it counts as in the
     * metrics; {@code applied} hears of the text that went in, or that was
     * good as it is.
     */
    void compare(TextJob job, LlmEngine.Request a, LlmEngine.Request b, Metrics.Type type,
                 Consumer<String> applied) {
        close();
        Comparison c = new Comparison(job, type, applied);
        open = c;
        host.panel().use(false, null, null);
        started(job);
        host.panel().show();
        c.stop = model.ask((i, result, error) -> {
            if (open == c) answered(c, i, result, error);
        }, a, b);
    }

    private void answered(Comparison c, int i, LlmEngine.Result result, Exception error) {
        String answer = textOf(result, error);
        // The card shows, and compares, the text that would go in.
        c.texts[i] = answer == null ? null : finished(c.job, answer);
        if (result != null) {
            c.secs[i] = LlmEngine.modelSecs(result);
            c.loadSecs += result.loadSecs;
        }
        host.panel().setResult(i == 1, c.texts[i], c.secs[i], c.job.isUnchanged(c.texts[i]));
        if (i == 0) return;
        modelDone(c);
        if (c.texts[0] == null || !c.texts[0].equals(c.texts[1])) return;
        if (c.job.isUnchanged(c.texts[0])) {
            // Nothing to pick: it ends here, whatever closes the panel.
            open = null;
            host.panel().showNoEdit(c.secs[0], c.secs[1]);
            host.record(c.event(Metrics.Pick.NO_EDIT).put("result", Metrics.Result.UNCHANGED));
            c.applied.accept(c.texts[0]);
        } else {
            c.same = true;
            host.panel().showSame(c.secs[0], c.secs[1]);
        }
    }

    /** The model is done with it: both answers are there, or one was picked, or none. */
    private void modelDone(Comparison c) {
        ended(c.job);
        host.say();
    }

    /** Takes the open one, and stops what is left of it: B, if it's still being written. */
    private Comparison take() {
        Comparison c = open;
        if (c == null) return null;
        open = null;
        c.stop.run();
        modelDone(c);
        return c;
    }

    /** One was picked: it goes in as shown, if the text hasn't changed meanwhile. */
    void pick(boolean b) {
        Comparison c = take();
        if (c == null) return;
        String text = c.texts[b ? 1 : 0];
        Metrics.Event event = c.event(c.same ? Metrics.Pick.SAME : b ? Metrics.Pick.B : Metrics.Pick.A);
        if (c.job.isUnchanged(text)) {
            // "No change" picked: the field keeps its text, untouched.
            host.record(event.put("result", Metrics.Result.UNCHANGED));
            c.applied.accept(text);
            host.panel().showKept(b);
        } else if (put(c.job, text, event)) {
            c.applied.accept(text);
            host.panel().showApplied(b, c.same);
        } else {
            host.panel().showChanged();
        }
    }

    /** Closed without a pick: nothing changes. */
    void close() {
        Comparison c = take();
        if (c != null) host.record(c.event(Metrics.Pick.NEITHER));
    }
}
