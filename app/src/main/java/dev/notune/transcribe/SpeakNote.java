package dev.notune.transcribe;

import android.content.res.Resources;

import java.util.Arrays;

/**
 * The message under the Speak key while the keyboard waits: something worth
 * reading (nothing heard, no model, an error…), or nothing. Kept as the
 * message itself, not its text, so the keys show it in their own language,
 * which may not be the phone's.
 */
final class SpeakNote {
    /** No message: the Speak key says only that. */
    static final SpeakNote NONE = new SpeakNote(null);

    private final String text;
    private final int[] ids;

    private SpeakNote(String text, int... ids) {
        this.text = text;
        this.ids = ids;
    }

    /** One of the app's messages (a string resource), or two, one under the other. */
    static SpeakNote of(int... ids) {
        return new SpeakNote(null, ids);
    }

    /** The speech engine's own words (an error), shown as they are. */
    static SpeakNote engine(String text) {
        return new SpeakNote(text);
    }

    /**
     * What to say when the engine reports {@code status}, with its
     * {@code text}: its own words for an error; that a recording was thrown
     * away; that there is no model, however it came to be; else nothing.
     */
    static SpeakNote after(EngineStatus status, String text, boolean hasModel) {
        if (status == EngineStatus.ERROR) return engine(text);
        if (status.busy()) return NONE;
        if (status == EngineStatus.CANCELED) return of(R.string.ime_recording_discarded);
        return hasModel ? NONE : of(R.string.no_model_title, R.string.ime_no_model_hint);
    }

    /** What to show, in the language of {@code keys}; null for no message. */
    String in(Resources keys) {
        if (text != null) return text;
        switch (ids.length) {
            case 0: return null;
            case 1: return keys.getString(ids[0]);
            default: return keys.getString(R.string.two_lines, keys.getString(ids[0]), keys.getString(ids[1]));
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof SpeakNote && java.util.Objects.equals(text, ((SpeakNote) o).text)
                && Arrays.equals(ids, ((SpeakNote) o).ids);
    }

    @Override
    public int hashCode() {
        return 31 * java.util.Objects.hashCode(text) + Arrays.hashCode(ids);
    }

    @Override
    public String toString() {
        return text != null ? text : Arrays.toString(ids);
    }
}
