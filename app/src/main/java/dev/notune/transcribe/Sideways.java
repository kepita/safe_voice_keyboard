package dev.notune.transcribe;

/**
 * A phone held sideways: the screen is wide and low, so the keys go side by
 * side ({@link SpeakPlaces}, {@link KeyboardLayouts#sideLetters}…) in three
 * rows, not six. A tablet or an open foldable has the height for the usual
 * layouts, and keeps them.
 */
final class Sideways {
    /** From this short side on, in dp, it's a tablet. */
    private static final int TABLET = 600;
    /** How much of the screen the keyboard takes, for the upright default ({@link BigKeysPrefs#HEIGHT_DEFAULT}). */
    private static final float SHARE = 0.45f;
    /** In dp: three rows a thumb still hits, and no taller than six rows were. */
    static final float MIN_HEIGHT = 166;
    static final float MAX_HEIGHT = 226;

    private Sideways() {}

    /** Whether a screen of this size, in dp, is a phone held sideways. */
    static boolean is(int widthDp, int heightDp) {
        return widthDp > heightDp && heightDp < TABLET;
    }

    /**
     * How tall the keyboard is then, in dp, on a screen {@code screenDp} high:
     * taller or lower as the height setting ({@code percent} of the upright
     * screen) is.
     */
    static float height(float screenDp, int percent) {
        float wanted = screenDp * SHARE * percent / BigKeysPrefs.HEIGHT_DEFAULT;
        return Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, wanted));
    }
}
