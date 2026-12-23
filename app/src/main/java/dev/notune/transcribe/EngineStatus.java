package dev.notune.transcribe;

/**
 * What the speech engine is doing, as it tells the keyboard and the screens
 * ({@code onStatusUpdate}): the same names and codes as {@code src/status.rs}.
 * The text that comes with it is only for showing.
 */
enum EngineStatus {
    /** Loaded, with nothing to do; also right before a dictation's text. */
    READY(0),
    /** Loading a model, or unpacking the bundled one. */
    LOADING(1),
    /** Something waits for a load that another thread is doing. */
    WAITING(2),
    /** Recording. */
    LISTENING(3),
    /** A recording is being transcribed. */
    TRANSCRIBING(4),
    /** The recording was thrown away. */
    CANCELED(5),
    /** There is no model to load: the app has its own hint for that. */
    NO_MODEL(6),
    /** Something went wrong; the text says what. */
    ERROR(7);

    final int code;

    EngineStatus(int code) {
        this.code = code;
    }

    /** The status with this code. An unknown one (there is none) changes nothing: as while loading. */
    static EngineStatus of(int code) {
        for (EngineStatus s : values()) if (s.code == code) return s;
        return LOADING;
    }

    /**
     * A recording has stopped and its text isn't there yet. Loading alone
     * isn't busy: a model loads in the background while you speak.
     */
    boolean busy() {
        return this == WAITING || this == TRANSCRIBING;
    }

    /** What was asked won't come: there's no model, or something went wrong. */
    boolean failed() {
        return this == ERROR || this == NO_MODEL;
    }
}
