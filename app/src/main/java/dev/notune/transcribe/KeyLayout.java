package dev.notune.transcribe;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The letters' layouts: AZERTY, QWERTY and QWERTZ. Each of your languages
 * has one (see {@link Languages#layout}); the keyboard draws it, and the word
 * suggestions use where its keys are to tell a slip of the finger (a key next
 * to the right one) from a real misspelling.
 */
enum KeyLayout {
    AZERTY("azertyuiop", "qsdfghjklm", "wxcvbn'"),
    QWERTY("qwertyuiop", "asdfghjkl'", "zxcvbnm"),
    QWERTZ("qwertzuiop", "asdfghjkl'", "yxcvbnm");

    /** The three letter rows, left to right (the bottom row sits between shift and delete). */
    final String[] rows;
    /** Key centres in key widths: rows of ten, the third after a 1.5-wide shift key. */
    final Map<Character, float[]> positions;

    KeyLayout(String... rows) {
        this.rows = rows;
        positions = new HashMap<>();
        for (int r = 0; r < rows.length; r++) {
            float start = r == 2 ? 1.5f : 0f;
            for (int k = 0; k < rows[r].length(); k++) {
                positions.put(rows[r].charAt(k), new float[] {start + k + 0.5f, r});
            }
        }
    }

    /** How it is stored and shown: "AZERTY". */
    String label() {
        return name();
    }

    /** A stored layout, or null for none. */
    static KeyLayout of(String stored) {
        if (stored == null) return null;
        try {
            return valueOf(stored.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * The layout a language is usually typed on: AZERTY for French, QWERTZ
     * for German and the languages of Central Europe, QWERTY otherwise.
     */
    static KeyLayout forLanguage(String language) {
        switch (LanguageCheck.primary(language)) {
            case "fr":
                return AZERTY;
            case "de": case "cs": case "sk": case "sl": case "hr": case "bs": case "sr": case "hu": case "sq": case "lb":
                return QWERTZ;
            default:
                return QWERTY;
        }
    }
}
