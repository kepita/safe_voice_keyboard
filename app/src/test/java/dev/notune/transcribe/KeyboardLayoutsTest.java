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
        for (int l = VOICE, i = 0; i < 5; i++, l = KeyboardLayouts.next(l)) seen.add(l);
        assertEquals(Arrays.asList(VOICE, LETTERS, NUMBERS, SYMBOLS, EMOJI), seen);
        assertEquals(VOICE, KeyboardLayouts.next(EMOJI));
        assertEquals("an unknown one goes back to Speak", VOICE, KeyboardLayouts.next(99));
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
                KeyboardLayouts.symbols(0), KeyboardLayouts.symbols(1)}) {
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
}
