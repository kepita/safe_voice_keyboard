package dev.notune.transcribe;

/**
 * Transcription A/B (developer mode, see {@link TranscriptionAb}): a
 * dictation's two texts as they arrive, to pick one from. The one picked
 * goes in as a dictation; the results are counted per model
 * ({@link ModelMatrix}).
 */
final class TranscriptionCompare {

    /** The keyboard around it. */
    interface Host {
        /** This recording's texts can be compared here and now (not a voice edit, an e-mail field…). */
        boolean comparable();

        /** They can't: A's text goes on as without the test. */
        void takeAsUsual(String text);

        /** They can: the recording is over, and the panel is about to open. */
        void opening();

        /** Where the two texts are shown. */
        AbView panel();

        /** The language on the key. */
        String language();

        /** The two models' names in the results. */
        String[] models();

        /** The recording's length in seconds (NaN: unknown). */
        double recordedSecs();

        /** A text as a dictation would write it, or null if there is nothing in it. */
        String written(String text, String language);

        /** A text goes in as a dictation ("" when neither heard anything). */
        void dictate(String text, String language);

        void record(Metrics.Event event);
    }

    /** One dictation through A and B, and what the results count. */
    private static final class Run {
        final String language;
        final String aId;
        final String bId;
        final double recSecs;
        /** As transcribed, and as shown (null when there's none). */
        final String[] raw = new String[2];
        final String[] shown = new String[2];
        final double[] secs = {Double.NaN, Double.NaN};
        final boolean[] done = new boolean[2];
        boolean same;

        Run(String language, String[] models, double recSecs) {
            this.language = language;
            this.aId = models[0];
            this.bId = models[1];
            this.recSecs = recSecs;
        }
    }

    private final Host host;
    /** The one shown, or null. */
    private Run open;
    /** This recording isn't compared: B's text, when it comes, is ignored. */
    private boolean ignoreB;

    TranscriptionCompare(Host host) {
        this.host = host;
    }

    /** Two texts are shown, or on their way. */
    boolean isOpen() {
        return open != null;
    }

    /** A text arrived ({@code b}: B's), with the model's time without loading (NaN: none). */
    void arrived(boolean b, String text, float secs) {
        if (!b) {
            ignoreB = !host.comparable();
            if (ignoreB) host.takeAsUsual(text);
            else open(text, secs);
        } else if (ignoreB) {
            ignoreB = false;
        } else if (open != null) {
            show(open, 1, text, secs);
        }
    }

    /** A's text arrived: the panel opens with it, B's card counting up. */
    private void open(String text, float secs) {
        host.opening();
        Run run = new Run(host.language(), host.models(), host.recordedSecs());
        open = run;
        host.panel().use(true, TranscriptionAb.display(run.aId), TranscriptionAb.display(run.bId));
        host.panel().show();
        show(run, 0, text, secs);
    }

    /** One text: shown as it would go in; the same text twice shows as one card. */
    private void show(Run run, int i, String text, float secs) {
        run.raw[i] = text;
        run.shown[i] = host.written(text, run.language);
        run.secs[i] = Float.isNaN(secs) ? Double.NaN : secs;
        run.done[i] = true;
        host.panel().setResult(i == 1, run.shown[i], run.secs[i], false);
        if (!run.done[0] || !run.done[1]) return;
        if (run.shown[0] == null && run.shown[1] == null) {
            // Nothing heard by either: as an empty dictation.
            open = null;
            host.panel().hide();
            host.dictate("", run.language);
            return;
        }
        if (run.shown[0] != null && run.shown[0].equals(run.shown[1])) {
            run.same = true;
            host.panel().showSame(run.secs[0], run.secs[1]);
        }
    }

    /** One was picked: it goes in as a dictation (Auto Fix, if on, on it only). */
    void pick(boolean b) {
        Run run = open;
        if (run == null) return;
        open = null;
        host.record(event(run, run.same ? Metrics.Pick.SAME : b ? Metrics.Pick.B : Metrics.Pick.A));
        host.panel().showApplied(b, run.same);
        host.dictate(run.raw[b && !run.same ? 1 : 0], run.language);
    }

    /** Closed without a pick: nothing goes in. */
    void close() {
        Run run = open;
        if (run == null) return;
        open = null;
        host.record(event(run, Metrics.Pick.NEITHER));
    }

    /** The results' event: the two models, their times, what went in; never the texts. */
    private static Metrics.Event event(Run run, Metrics.Pick pick) {
        Metrics.Event e = new Metrics.Event(Metrics.Type.AB_TRANSCRIBE)
                .put("a_model", run.aId).put("b_model", run.bId).put("picked", pick);
        if (!Double.isNaN(run.recSecs)) e.put("rec_s", run.recSecs);
        if (!Double.isNaN(run.secs[0])) e.put("a_s", run.secs[0]);
        if (!Double.isNaN(run.secs[1])) e.put("b_s", run.secs[1]);
        return e;
    }
}
