package dev.notune.transcribe;

import java.util.ArrayDeque;
import java.util.function.Predicate;

/**
 * What the keyboard is doing with your voice, and so which keys are on: the
 * one place that knows. Three things go on by themselves: the microphone,
 * the recordings that are still being transcribed, and the speech engine
 * (which also loads models meanwhile); {@link #phase} is what they come to.
 *
 * <p>Each recording ({@link Take}) knows what it is for, from the tap that
 * starts it until its text is there, so a dictation can't be taken for the
 * instruction of a voice edit that came to nothing, and a new recording may
 * start (by itself, with auto-record) while the last one is transcribed.
 */
final class VoiceState {

    /**
     * This long without any sound at all is no pause in speaking: even a
     * quiet room gives some. Longer than a microphone takes to start (many
     * phones give nothing at first).
     */
    static final long SILENT_MS = 2_000;

    /** What the Speak key shows. */
    enum Phase {
        IDLE,
        /** Recording a dictation. */
        LISTENING,
        /** Recording how to change the text. */
        LISTENING_FOR_EDIT,
        /** A dictation is on its way: being transcribed, or cleaned up. */
        WRITING,
        /** Auto Fix is running. */
        FIXING,
        /** A voice edit is running. */
        EDITING
    }

    /** One recording, and what it is for. */
    static final class Take {
        /** The text it says how to change (a voice edit), or null: a dictation. */
        final TextJob edit;
        /** The app it was started in; null if unknown. */
        final String app;
        /** The microphone gave no sound when it stopped (see {@link #isSilent}). */
        private boolean silent;

        private Take(TextJob edit, String app) {
            this.edit = edit;
            this.app = app;
        }

        boolean isEdit() {
            return edit != null;
        }
    }

    /** Auto Fix or a voice edit is running (see {@link TextJobRunner#isRunning}). */
    private final Predicate<TextJob.Kind> running;
    /** The one being recorded, or null: the microphone is off. */
    private Take recording;
    /** Stopped, and waiting for their texts, oldest first. */
    private final ArrayDeque<Take> awaited = new ArrayDeque<>();
    /** Something went wrong since they stopped: their texts may not come. */
    private boolean failed;
    private EngineStatus engine = EngineStatus.LOADING;
    /** A dictation's text is being cleaned up before it goes in. */
    private boolean cleaning;
    /** The other keyboard was asked for: it comes once the dictation is in. */
    private boolean leaving;
    private long startedAt;
    private long stoppedAt;
    /** When the microphone last gave any sound in this recording (its start, at first). */
    private long soundAt;
    /** The recording whose text came last gave no sound at its end. */
    private boolean lastSilent;

    VoiceState(Predicate<TextJob.Kind> running) {
        this.running = running;
    }

    // --- What happens -----------------------------------------------------------------

    /** A recording starts, in {@code app}: a dictation, or how to change {@code edit}. */
    void listen(TextJob edit, String app, long now) {
        // What went wrong before is over: a text that still came would be too late.
        if (failed) awaited.clear();
        failed = false;
        leaving = false;
        recording = new Take(edit, app);
        startedAt = now;
        soundAt = now;
    }

    /** The microphone's level, 0 to 1: exactly 0 is no sound at all, not a quiet one. */
    void level(float level, long now) {
        if (level > 0) soundAt = now;
    }

    /** The recording stops, to be transcribed. */
    void stop(long now) {
        if (recording == null) return;
        recording.silent = isSilent(now);
        awaited.add(recording);
        recording = null;
        stoppedAt = now;
    }

    /** The recording is thrown away. Returns it, or null if there was none. */
    Take cancel(long now) {
        Take take = recording;
        if (take == null) return null;
        recording = null;
        stoppedAt = now;
        return take;
    }

    /** A text arrived. Returns the recording it is of, a dictation if that isn't known. */
    Take transcribed() {
        Take take = awaited.poll();
        if (awaited.isEmpty()) failed = false;
        lastSilent = take != null && take.silent;
        return take != null ? take : new Take(null, null);
    }

    /**
     * The engine says what it is doing. True if that is a dictation's end:
     * it failed, and its text won't come. (Should it come after all, it is
     * still known what for, until the next recording.)
     */
    boolean engine(EngineStatus status) {
        engine = status;
        if (!status.failed() || failed || awaited.isEmpty()) return false;
        failed = true;
        for (Take take : awaited) if (!take.isEdit()) return true;
        return false;
    }

    /** A dictation's text is being cleaned up, or no longer. */
    void cleaning(boolean on) {
        cleaning = on;
    }

    /** The other keyboard was asked for while recording. */
    void leaveAfterwards() {
        leaving = true;
    }

    /** True, once, when it is time for the other keyboard. */
    boolean takeLeave() {
        boolean leave = leaving;
        leaving = false;
        return leave;
    }

    // --- What it comes to -------------------------------------------------------------

    boolean isRecording() {
        return recording != null;
    }

    boolean isRecordingEdit() {
        return recording != null && recording.isEdit();
    }

    /**
     * It is recording, but nothing comes from the microphone: a call or
     * another app has it. Android (10 and later) then lets us record, and
     * gives digital silence. The sound may come back, so it goes on.
     */
    boolean isSilent(long now) {
        return recording != null && now - soundAt >= SILENT_MS;
    }

    /** The same, at the end of the recording whose text came last: why it is empty. */
    boolean wasSilent() {
        return lastSilent;
    }

    /** The next text to arrive is how to change a text. */
    boolean awaitsEdit() {
        return !awaited.isEmpty() && awaited.peek().isEdit();
    }

    /** The other keyboard comes after this dictation. */
    boolean isLeaving() {
        return leaving;
    }

    EngineStatus engine() {
        return engine;
    }

    /**
     * A finished dictation hasn't reached the field yet: it is waiting to be
     * transcribed, being transcribed, or being cleaned up. The Edit and Fix
     * keys wait for it: they read the field's text when tapped.
     */
    private boolean writing() {
        return cleaning || recording == null && engine.busy();
    }

    Phase phase() {
        if (recording != null) return recording.isEdit() ? Phase.LISTENING_FOR_EDIT : Phase.LISTENING;
        if (running.test(TextJob.Kind.VOICE_EDIT)) return Phase.EDITING;
        if (writing()) return Phase.WRITING;
        return running.test(TextJob.Kind.AUTO_FIX) ? Phase.FIXING : Phase.IDLE;
    }

    /**
     * The Speak key is off only while the engine is busy. After an error it
     * stays on: most are transient (no audio, storage was full while
     * extracting the model, mic busy), and the next attempt retries. Never
     * off while recording: the key is how the user stops, and a model still
     * loading in the background must not block that.
     */
    boolean speakOn() {
        return recording != null || !engine.busy();
    }

    /**
     * The language can be switched until the recording stops; once the audio
     * is being transcribed, the choice is final.
     */
    boolean languageOn() {
        return speakOn();
    }

    /** The Edit key: starts a voice edit, or stops its recording. */
    boolean editOn() {
        if (recording != null) return recording.isEdit();
        return !running.test(TextJob.Kind.VOICE_EDIT) && !writing();
    }

    /** The Fix key (it is off too while the text is known to be clean). */
    boolean fixOn() {
        return recording == null && !running.test(TextJob.Kind.AUTO_FIX) && !writing();
    }

    // --- For the metrics --------------------------------------------------------------

    /** The recording's length in seconds: the last one stopped, or so far. NaN if unknown. */
    double recordedSecs(long now) {
        long stopped = stoppedAt > 0 ? stoppedAt : now;
        return startedAt > 0 && stopped >= startedAt ? (stopped - startedAt) / 1000.0 : Double.NaN;
    }

    /** Seconds since the last recording stopped. NaN if none has. */
    double waitedSecs(long now) {
        return stoppedAt > 0 ? (now - stoppedAt) / 1000.0 : Double.NaN;
    }
}
