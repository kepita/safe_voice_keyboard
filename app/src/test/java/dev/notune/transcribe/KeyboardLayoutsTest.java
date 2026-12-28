package dev.notune.transcribe;

import static dev.notune.transcribe.KeyboardLayouts.EMOJI;
import static dev.notune.transcribe.KeyboardLayouts.K_BACK;
import static dev.notune.transcribe.KeyboardLayouts.K_ENTER;
import static dev.notune.transcribe.KeyboardLayouts.K_NEXT;
import static dev.notune.transcribe.KeyboardLayouts.K_PAGE;
import static dev.notune.transcribe.KeyboardLayouts.K_PASTE;
import static dev.notune.transcribe.KeyboardLayouts.K_SPACE;
import static dev.notune.transcribe.KeyboardLayouts.LETTERS;
import static dev.notune.transcribe.KeyboardLayouts.NUMBERS;
import static dev.notune.transcribe.KeyboardLayouts.SYMBOLS;
import static dev.notune.transcribe.KeyboardLayouts.VOICE;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** The keys of each layout, and the way round them. */
public class KeyboardLayoutsTest {

    private static List<String> keys(String[][] rows) {
        List<String> all = new ArrayList<>();
        // Without the widths ("{space}@5").
        for (String[] row : rows) for (String k : row) all.add(k.length() > 1 ? k.replaceAll("@[\\d.]+$", "") : k);
        return all;
    }

    @Test
    public void theCornerKeyGoesRoundAllFive() {
        List<Integer> seen = new ArrayList<>();
        for (int l = VOICE, i = 0; i < 5; i++, l = KeyboardLayouts.next(l, false)) seen.add(l);
        assertEquals(Arrays.asList(VOICE, LETTERS, NUMBERS, SYMBOLS, EMOJI), seen);
        assertEquals(VOICE, KeyboardLayouts.next(EMOJI, false));
        assertEquals("an unknown one goes back to Speak", VOICE, KeyboardLayouts.next(99, false));
    }

    /** Sideways the symbols are on the numbers' board: four to go round. */
    @Test
    public void sidewaysItGoesRoundFour() {
        List<Integer> seen = new ArrayList<>();
        for (int l = VOICE, i = 0; i < 4; i++, l = KeyboardLayouts.next(l, true)) seen.add(l);
        assertEquals(Arrays.asList(VOICE, LETTERS, NUMBERS, EMOJI), seen);
        assertEquals(VOICE, KeyboardLayouts.next(EMOJI, true));
        assertEquals("turned while on the symbols", NUMBERS, KeyboardLayouts.shown(SYMBOLS, true));
        for (int l : new int[]{VOICE, LETTERS, NUMBERS, EMOJI}) assertEquals(l, KeyboardLayouts.shown(l, true));
        assertEquals(SYMBOLS, KeyboardLayouts.shown(SYMBOLS, false));
    }

    @Test
    public void theBoards() {
        for (int l : new int[]{LETTERS, NUMBERS, SYMBOLS}) assertTrue(KeyboardLayouts.isBoard(l));
        for (int l : new int[]{VOICE, EMOJI, -1, 99}) assertFalse(KeyboardLayouts.isBoard(l));
    }

    /** The corner key comes first in the bottom row, Enter last, on every board: they never move. */
    @Test
    public void theCornersNeverMove() {
        String[][] letters = KeyboardLayouts.letterBoard(KeyLayout.QWERTY);
        for (String[][] board : new String[][][]{letters, KeyboardLayouts.emailBoard(letters),
                KeyboardLayouts.numberPad(false, false), KeyboardLayouts.numberPad(true, true),
                KeyboardLayouts.symbols(0), KeyboardLayouts.symbols(1),
                KeyboardLayouts.sideLetters(KeyLayout.AZERTY, false), KeyboardLayouts.sideLetters(KeyLayout.QWERTY, true),
                KeyboardLayouts.sideNumbers(0, false), KeyboardLayouts.sideNumbers(1, true)}) {
            List<String> bottom = keys(new String[][]{board[board.length - 1]});
            assertEquals(K_NEXT, bottom.get(0));
            assertEquals(K_ENTER, bottom.get(bottom.size() - 1));
            assertEquals("one delete key", 1, keys(board).stream().filter(K_BACK::equals).count());
        }
    }

    @Test
    public void anEmailAddressHasItsOwnBottomRow() {
        String[][] letters = KeyboardLayouts.letterBoard(KeyLayout.AZERTY);
        String[][] email = KeyboardLayouts.emailBoard(letters);
        assertEquals(Arrays.asList(K_NEXT, "@", ".", ".com", K_ENTER), keys(new String[][]{email[3]}));
        for (int r = 0; r < 3; r++) assertArrayEquals(letters[r], email[r]);
        assertTrue("the usual letters keep their space", keys(letters).contains(K_SPACE));
    }

    @Test
    public void theNumberPad() {
        List<String> usual = keys(KeyboardLayouts.numberPad(false, false));
        assertTrue(usual.containsAll(Arrays.asList("0", "1", "9", ",", ".", K_SPACE)));
        List<String> phone = keys(KeyboardLayouts.numberPad(true, false));
        assertTrue("+31 6…", phone.contains("+"));
        assertFalse(phone.contains(","));
        for (boolean p : new boolean[]{false, true}) {
            List<String> paste = keys(KeyboardLayouts.numberPad(p, true));
            assertEquals("in the space key's place", keys(KeyboardLayouts.numberPad(p, false)).indexOf(K_SPACE),
                    paste.indexOf(K_PASTE));
            assertFalse(paste.contains(K_SPACE));
        }
        assertEquals("the offer leaves nothing behind", usual, keys(KeyboardLayouts.numberPad(false, false)));
    }

    @Test
    public void theSymbolsAreOnTwoPages() {
        List<String> first = keys(KeyboardLayouts.symbols(0));
        List<String> second = keys(KeyboardLayouts.symbols(1));
        assertEquals("in the same place, to go back", first.indexOf(K_PAGE), second.indexOf(K_PAGE));
        assertEquals("nothing twice on a page", first.size(), new HashSet<>(first).size());
        assertEquals(second.size(), new HashSet<>(second).size());
        List<String> both = new ArrayList<>(first);
        both.retainAll(second);
        both.removeIf(k -> k.startsWith("{") && k.length() > 1);
        assertEquals("nor on both", new ArrayList<>(), both);
    }

    // --- A phone held sideways ------------------------------------------------------------

    /** The widths of a row's keys ("a@1.0"; 1 when it has none). */
    private static float[] widths(String[] row) {
        float[] out = new float[row.length];
        for (int i = 0; i < row.length; i++) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^.+@([\\d.]+)$").matcher(row[i]);
            out[i] = m.matches() ? Float.parseFloat(m.group(1)) : 1f;
        }
        return out;
    }

    /** The two halves are as wide in every row, so the middle is one column. */
    @Test
    public void theLettersInTwoHalves() {
        for (KeyLayout layout : KeyLayout.values()) {
            for (boolean email : new boolean[]{false, true}) {
                String[][] board = KeyboardLayouts.sideLetters(layout, email);
                assertEquals(4, board.length);
                for (int r = 0; r < 4; r++) {
                    List<String> row = keys(new String[][]{board[r]});
                    int middle = row.indexOf(r < 3 ? KeyboardLayouts.K_HOLE : KeyboardLayouts.K_SPEAK);
                    float[] w = widths(board[r]);
                    float left = 0;
                    float right = 0;
                    for (int i = 0; i < middle; i++) left += w[i];
                    for (int i = middle + 1; i < w.length; i++) right += w[i];
                    assertEquals(layout + " row " + r, KeyboardLayouts.HALF, left, 0.001f);
                    assertEquals(layout + " row " + r, KeyboardLayouts.HALF, right, 0.001f);
                    assertEquals(KeyboardLayouts.MIDDLE, w[middle], 0.001f);
                }
                List<String> all = keys(board);
                for (String row : layout.rows) for (char c : row.toCharArray()) {
                    assertEquals(layout + " " + c, 1, all.stream().filter(String.valueOf(c)::equals).count());
                }
            }
        }
        assertEquals(Arrays.asList(K_NEXT, "@", "-", "_", KeyboardLayouts.K_SPEAK, ".", ".com", ".fr", K_ENTER),
                keys(new String[][]{KeyboardLayouts.sideLetters(KeyLayout.QWERTY, true)[3]}));
    }

    /** Every digit, symbol and mark of the three upright boards, none of them twice. */
    @Test
    public void numbersAndSymbolsShareABoardWithNothingLost() {
        List<String> first = keys(KeyboardLayouts.sideNumbers(0, false));
        List<String> second = keys(KeyboardLayouts.sideNumbers(1, false));
        List<String> upright = keys(KeyboardLayouts.numberPad(false, false));
        upright.addAll(keys(KeyboardLayouts.numberPad(true, false)));
        upright.addAll(keys(KeyboardLayouts.symbols(0)));
        upright.addAll(keys(KeyboardLayouts.symbols(1)));
        for (String k : upright) assertTrue(k, first.contains(k) || second.contains(k));
        for (int d = 0; d < 10; d++) {
            assertEquals("the digits stay where they are", first.indexOf("" + d), second.indexOf("" + d));
            assertTrue(first.contains("" + d));
        }
        List<String> paste = keys(KeyboardLayouts.sideNumbers(0, true));
        assertEquals("in the space key's place", first.indexOf(K_SPACE), paste.indexOf(K_PASTE));
        // The one + that is a symbol, and the one of the phone's dial pad.
        List<String> symbols = new ArrayList<>(first);
        symbols.removeIf(k -> k.startsWith("{") && k.length() > 1);
        assertEquals(symbols.size() - 1, new HashSet<>(symbols).size());
    }
}
