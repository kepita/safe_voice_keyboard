package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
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
    /** On the boards of a phone held sideways: the Speak screen, recording at once. */
    static final String K_SPEAK = "{speak}";
    /** No key: room between two groups of keys, or for the words in the middle of the letters. */
    static final String K_HOLE = "{hole}";

    /** The e-mail letters' ending key: held, .fr .nl .be .org .net. */
    static final String DOT_COM = ".com";
    /** Beside it when the phone is held sideways. */
    static final String DOT_FR = ".fr";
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

    // --- The same on a phone held sideways ------------------------------------------------

    /** How wide each half of the letters is there, and the words between them, in letters. */
    static final float HALF = 5f;
    static final float MIDDLE = 2.8f;

    /** Digits and symbols on one board: the symbols, the everyday ones first, beside the number pad. */
    private static final String[][][] SIDE_SYMBOLS = {
            {{"@", "#", "€", "$", "%", "&", "*"}, {"-", "+", "=", "/", ":", ";", "_"},
                    {"(", ")", "\"", "'", "!", "?", "…"}},
            {{"[", "]", "{", "}", "<", ">", "\\"}, {"|", "~", "^", "`", "£", "¥", "§"},
                    {"«", "»", "¿", "¡", "×", "÷", "°"}},
    };

    /**
     * The letters in two halves, one under each thumb, with room between them
     * for the words ({@link #K_HOLE}, three rows of it) over a Speak key. In
     * an e-mail address field, @ - _ . .com .fr take the bottom row.
     */
    static String[][] sideLetters(KeyLayout layout, boolean email) {
        String[][] board = new String[4][];
        for (int r = 0; r < 3; r++) {
            String row = layout.rows[r];
            boolean third = r == 2;
            int half = third ? 4 : 5;
            List<String> left = new ArrayList<>();
            List<String> right = new ArrayList<>();
            if (third) left.add(K_SHIFT + "@1.4");
            for (int k = 0; k < row.length(); k++) (k < half ? left : right).add(row.charAt(k) + "@1");
            if (third) right.add(K_BACK + "@1.4");
            board[r] = halves(left, K_HOLE, right);
        }
        board[3] = email
                ? halves(Arrays.asList(K_NEXT + "@1.4", "@@1", "-@1", "_@1"), K_SPEAK,
                        Arrays.asList(".@1", DOT_COM + "@1.6", DOT_FR + "@1.2", K_ENTER + "@1.4"))
                : halves(Arrays.asList(K_NEXT + "@1.4", ",@1", K_SPACE + "@2.6"), K_SPEAK,
                        Arrays.asList(K_SPACE + "@2.6", ".@1", K_ENTER + "@1.4"));
        return board;
    }

    /** A row of two halves, each its keys ("key@width") stretched to {@link #HALF}, and {@code middle} between them. */
    private static String[] halves(List<String> left, String middle, List<String> right) {
        List<String> row = new ArrayList<>(stretched(left));
        row.add(middle + "@" + MIDDLE);
        row.addAll(stretched(right));
        return row.toArray(new String[0]);
    }

    private static List<String> stretched(List<String> keys) {
        float total = 0;
        for (String k : keys) total += width(k);
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(k.substring(0, k.lastIndexOf('@')) + "@" + HALF * width(k) / total);
        return out;
    }

    private static float width(String key) {
        return Float.parseFloat(key.substring(key.lastIndexOf('@') + 1));
    }

    /**
     * Numbers and symbols on one board: the symbols of {@code page} (0, the
     * everyday ones, or 1) on the left, the digits on the right in the same
     * place on both. {@code paste}: the space key pastes a copied code.
     */
    static String[][] sideNumbers(int page, boolean paste) {
        String[] ends = {K_BACK, paste ? K_PASTE : K_SPACE, ","};
        String[][] board = new String[4][];
        for (int r = 0; r < 3; r++) {
            List<String> row = new ArrayList<>(Arrays.asList(SIDE_SYMBOLS[page][r]));
            row.add(K_HOLE + "@0.2");
            for (int d = 1; d <= 3; d++) row.add(String.valueOf(3 * r + d));
            row.add(K_HOLE + "@0.1");
            row.add(ends[r] + "@1.5");
            board[r] = row.toArray(new String[0]);
        }
        board[3] = new String[]{K_NEXT + "@1.75", K_PAGE + "@1.75", K_SPEAK + "@3.5", K_HOLE + "@0.2",
                "+", "0", ".", K_HOLE + "@0.1", K_ENTER + "@1.5"};
        return board;
    }

    /** The layout that shows for {@code layout}: sideways, the symbols are on the numbers' board. */
    static int shown(int layout, boolean sideways) {
        return sideways && layout == SYMBOLS ? NUMBERS : layout;
    }

    // --- Which one comes next ---------------------------------------------------------------

    /**
     * The layout the corner key goes to: round all five (four sideways, where
     * the symbols are with the numbers), the Speak screen first.
     */
    static int next(int layout, boolean sideways) {
        switch (layout) {
            case VOICE: return LETTERS;
            case LETTERS: return NUMBERS;
            case NUMBERS: return sideways ? EMOJI : SYMBOLS;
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
