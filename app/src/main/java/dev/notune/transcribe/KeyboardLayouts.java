package dev.notune.transcribe;

import java.util.HashMap;
import java.util.Map;

/**
 * The keyboard's layouts (the Speak screen, numbers, letters, symbols, emoji)
 * and what holding a key offers on them. The letters of each language are in
 * {@link KeyLayout}; {@link BigKeysView} draws them all.
 */
final class KeyboardLayouts {
    private KeyboardLayouts() {}

    static final int VOICE = 0;
    static final int NUMBERS = 1;
    static final int LETTERS = 2;
    static final int SYMBOLS = 3;
    static final int EMOJI = 4;

    /** What the full stop's long press offers. */
    static final String[] PUNCTUATION = {"!", "?", ";", ":", "…", "'", "\"", "-"};

    /** Marks of the hold strip that get a space after them, like the full stop. */
    static final String SPACED_MARKS = "!?;:…";

    /** What a vowel's (or c's) long press offers on the letters layout (French, Dutch, German…). */
    static final Map<String, String[]> ACCENTS = new HashMap<>();
    static {
        ACCENTS.put("a", new String[] {"à", "â", "ä", "á", "æ"});
        ACCENTS.put("e", new String[] {"é", "è", "ê", "ë"});
        ACCENTS.put("i", new String[] {"î", "ï", "í", "ì"});
        ACCENTS.put("o", new String[] {"ô", "ö", "ó", "ò", "œ"});
        ACCENTS.put("u", new String[] {"ù", "û", "ü", "ú"});
        ACCENTS.put("c", new String[] {"ç"});
        ACCENTS.put("n", new String[] {"ñ"});
        ACCENTS.put("s", new String[] {"ß"});
    }
}
