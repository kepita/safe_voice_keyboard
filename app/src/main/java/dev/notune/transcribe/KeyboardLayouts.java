package dev.notune.transcribe;

import java.util.HashMap;
import java.util.Map;

/**
 * The keyboard's layouts (the Speak screen, numbers, letters, symbols, emoji),
 * their keys, and what holding a key offers on them. The letters of each
 * language are in {@link KeyLayout}; {@link BigKeysView} shows them all.
 */
final class KeyboardLayouts {
    private KeyboardLayouts() {}

    static final int VOICE = 0;
    static final int NUMBERS = 1;
    static final int LETTERS = 2;
    static final int SYMBOLS = 3;
    static final int EMOJI = 4;

    // --- The keys of each layout --------------------------------------------------------

    /** Keys that do something else than type what they say. */
    static final String K_SHIFT = "{shift}";
    static final String K_BACK = "{back}";
    static final String K_SPACE = "{space}";
    /** The number pad's space key while a copied code is offered: it pastes the code. */
    static final String K_PASTE = "{paste}";
    static final String K_ENTER = "{enter}";
    static final String K_NEXT = "{next}";
    /** The symbols' other page. */
    static final String K_PAGE = "{page}";

    /** The e-mail letters' ending key: held, .fr .nl .be .org .net. */
    static final String DOT_COM = ".com";
    /** In an e-mail address field, the letters' bottom row: @ . .com in place of comma and space. */
    static final String[] EMAIL_BOTTOM_ROW = {K_NEXT + "@1.5", "@", ".", DOT_COM + "@1.6", K_ENTER + "@1.5"};
    /** 1 to 9 in a 3 × 3 block like a dial pad, 0 under 8; delete, space and send down the right. */
    private static final String[][] NUMBER_ROWS = {
            {"1", "2", "3", K_BACK},
            {"4", "5", "6", K_SPACE},
            {"7", "8", "9", ","},
            {K_NEXT, "0", ".", K_ENTER},
    };
    /** In a phone field the comma, useless in a number, is + (+31 6…). */
    private static final String[][] PHONE_ROWS = {
            {"1", "2", "3", K_BACK},
            {"4", "5", "6", K_SPACE},
            {"7", "8", "9", "+"},
            {K_NEXT, "0", ".", K_ENTER},
    };
    /** The symbols, on two pages: the everyday ones first. */
    private static final String[][] SYMBOL_ROWS = {
            {"@", "#", "€", "$", "%", "&", "*"},
            {"-", "+", "=", "/", ":", ";", "_"},
            {"(", ")", "\"", "'", "!", "?", K_BACK},
            {K_NEXT + "@1.5", K_PAGE + "@1.2", ",", ".", K_SPACE + "@2", K_ENTER + "@1.3"},
    };
    private static final String[][] SYMBOL_ROWS_2 = {
            {"[", "]", "{", "}", "<", ">", "\\"},
            {"|", "~", "^", "`", "£", "¥", "§"},
            {"°", "…", "«", "»", "¿", "¡", K_BACK},
            {K_NEXT + "@1.5", K_PAGE + "@1.2", "×", "÷", K_SPACE + "@2", K_ENTER + "@1.3"},
    };

    /** The letters' board for a layout: its three rows (shift and delete around the third), then the bottom row. */
    static String[][] letterBoard(KeyLayout layout) {
        String[][] board = new String[4][];
        for (int r = 0; r < 3; r++) {
            String row = layout.rows[r];
            boolean third = r == 2;
            String[] keys = new String[row.length() + (third ? 2 : 0)];
            int at = 0;
            if (third) keys[at++] = K_SHIFT + "@1.5";
            for (int k = 0; k < row.length(); k++) keys[at++] = String.valueOf(row.charAt(k));
            if (third) keys[at] = K_BACK + "@1.5";
            board[r] = keys;
        }
        board[3] = new String[] {K_NEXT + "@1.7", ",", K_SPACE + "@5", ".", K_ENTER + "@1.7"};
        return board;
    }

    /** The same in an e-mail address field: @ . .com in place of comma and space. */
    static String[][] emailBoard(String[][] letters) {
        String[][] board = letters.clone();
        board[board.length - 1] = EMAIL_BOTTOM_ROW;
        return board;
    }

    /**
     * The number pad: in a phone field ({@code phone}) with + for the comma;
     * with a copied code to offer ({@code paste}), its space key pastes that.
     */
    static String[][] numberPad(boolean phone, boolean paste) {
        String[][] rows = phone ? PHONE_ROWS : NUMBER_ROWS;
        if (!paste) return rows;
        String[][] out = new String[rows.length][];
        for (int r = 0; r < rows.length; r++) {
            out[r] = rows[r].clone();
            for (int k = 0; k < out[r].length; k++) if (K_SPACE.equals(out[r][k])) out[r][k] = K_PASTE;
        }
        return out;
    }

    /** The symbols: page 0 (everyday) or 1 (more). */
    static String[][] symbols(int page) {
        return page == 0 ? SYMBOL_ROWS : SYMBOL_ROWS_2;
    }

    /** The layout the corner key goes to: round all five, the Speak screen first. */
    static int next(int layout) {
        switch (layout) {
            case VOICE: return LETTERS;
            case LETTERS: return NUMBERS;
            case NUMBERS: return SYMBOLS;
            case SYMBOLS: return EMOJI;
            default: return VOICE;
        }
    }

    /** One of the boards of tall keys: the letters, the numbers or the symbols. */
    static boolean isBoard(int layout) {
        return layout == LETTERS || layout == NUMBERS || layout == SYMBOLS;
    }

    // --- What holding a key offers ------------------------------------------------------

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
