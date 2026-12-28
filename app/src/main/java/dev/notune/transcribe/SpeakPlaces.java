package dev.notune.transcribe;

import java.util.EnumMap;
import java.util.Map;

/**
 * Where the keys of the {@link SpeakScreen} go: six columns by six rows, or
 * thirteen by three on a phone held sideways ({@link Sideways}), where Undo
 * and the corner key stay under the left thumb, Delete and Send under the
 * right one.
 */
final class SpeakPlaces {

    enum Key {
        REPLY_1, REPLY_2, REPLY_3, REPLY_4, REPLY_5, LANGUAGE, SIXTH, READ,
        EMOJI_1, EMOJI_2, EMOJI_3, EMOJI_4, SPEAK, CLIPBOARD, PASTE, FIX, SELECT_ALL,
        UNDO, REDO, EXCLAIM, QUESTION, EDIT, DELETE,
        NEXT, COMMA, SPACE, DOT, SEND
    }

    static final Key[] REPLIES = {Key.REPLY_1, Key.REPLY_2, Key.REPLY_3, Key.REPLY_4, Key.REPLY_5};
    static final Key[] EMOJI = {Key.EMOJI_1, Key.EMOJI_2, Key.EMOJI_3, Key.EMOJI_4};

    /** What the end of the quick replies holds: the 6th's place. */
    enum TopRight { LANGUAGE_AND_READ, SUGGESTION_AND_READ, READ }

    /** In columns and rows, from the top left. */
    static final class Place {
        final float col;
        final float row;
        final float cols;
        final float rows;

        Place(float col, float row, float cols, float rows) {
            this.col = col;
            this.row = row;
            this.cols = cols;
            this.rows = rows;
        }
    }

    private SpeakPlaces() {}

    static int columns(boolean sideways) {
        return sideways ? 13 : 6;
    }

    static int rows(boolean sideways) {
        return sideways ? 3 : 6;
    }

    /**
     * The place of each key that shows. {@code model}: there is a language
     * model, so Fix and Edit show; without one, other keys take their room.
     */
    static Map<Key, Place> of(boolean sideways, TopRight top, boolean model) {
        Map<Key, Place> places = new EnumMap<>(Key.class);
        if (sideways) sideways(places, top, model);
        else upright(places, top, model);
        return places;
    }

    private static void upright(Map<Key, Place> p, TopRight top, boolean model) {
        for (int i = 0; i < REPLIES.length; i++) put(p, REPLIES[i], (i % 3) * 2, i / 3, 2, 1);
        topRight(p, top, 4, 1, 1);
        for (int i = 0; i < EMOJI.length; i++) put(p, EMOJI[i], i % 2, 2 + i / 2, 1, 1);
        put(p, Key.SPEAK, 2, 2, 2, 2);
        // Down into Fix's cell while there's no language model.
        put(p, Key.CLIPBOARD, 4, 2, 1, model ? 1 : 2);
        put(p, Key.PASTE, 5, 2, 1, 1);
        if (model) put(p, Key.FIX, 4, 3, 1, 1);
        put(p, Key.SELECT_ALL, 5, 3, 1, 1);
        put(p, Key.UNDO, 0, 4, 1, 1);
        put(p, Key.REDO, 1, 4, 1, 1);
        put(p, Key.EXCLAIM, 2, 4, 1, 1);
        put(p, Key.QUESTION, 3, 4, 1, 1);
        if (model) put(p, Key.EDIT, 4, 4, 1, 1);
        put(p, Key.DELETE, 5, 4, 1, 1);
        put(p, Key.NEXT, 0, 5, 1, 1);
        put(p, Key.COMMA, 1, 5, 1, 1);
        put(p, Key.SPACE, 2, 5, 2, 1);
        put(p, Key.DOT, 4, 5, 1, 1);
        put(p, Key.SEND, 5, 5, 1, 1);
    }

    private static void sideways(Map<Key, Place> p, TopRight top, boolean model) {
        // Five replies twice as wide as the two keys after them, across all thirteen columns.
        float unit = 13f / 12;
        for (int i = 0; i < REPLIES.length; i++) put(p, REPLIES[i], 2 * i * unit, 0, 2 * unit, 1);
        topRight(p, top, 10 * unit, 0, unit);
        Key[] left = {Key.UNDO, Key.REDO, Key.CLIPBOARD, Key.PASTE, Key.SELECT_ALL};
        for (int i = 0; i < left.length; i++) put(p, left[i], i, 1, 1, 1);
        put(p, Key.NEXT, 0, 2, 1, 1);
        for (int i = 0; i < EMOJI.length; i++) put(p, EMOJI[i], 1 + i, 2, 1, 1);
        put(p, Key.SPEAK, 5, 1, 3, 2);
        // Twice as wide while there's no language model.
        int mark = model ? 1 : 2;
        put(p, Key.EXCLAIM, 8, 1, mark, 1);
        put(p, Key.QUESTION, 8 + mark, 1, mark, 1);
        if (model) {
            put(p, Key.EDIT, 10, 1, 1, 1);
            put(p, Key.FIX, 11, 1, 1, 1);
        }
        put(p, Key.DELETE, 12, 1, 1, 1);
        // The four marks together: , . under ! ?
        put(p, Key.COMMA, 8, 2, 1, 1);
        put(p, Key.DOT, 9, 2, 1, 1);
        put(p, Key.SPACE, 10, 2, 2, 1);
        put(p, Key.SEND, 12, 2, 1, 1);
    }

    /** From {@code col} on: the language key or a 6th suggestion and Read, each {@code cols} wide, or Read across both. */
    private static void topRight(Map<Key, Place> p, TopRight top, float col, int row, float cols) {
        if (top == TopRight.READ) {
            put(p, Key.READ, col, row, 2 * cols, 1);
            return;
        }
        put(p, top == TopRight.LANGUAGE_AND_READ ? Key.LANGUAGE : Key.SIXTH, col, row, cols, 1);
        put(p, Key.READ, col + cols, row, cols, 1);
    }

    private static void put(Map<Key, Place> p, Key key, float col, float row, float cols, float rows) {
        p.put(key, new Place(col, row, cols, rows));
    }
}
