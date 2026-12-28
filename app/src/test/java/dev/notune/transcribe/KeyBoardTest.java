package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;

/** Where a held key's options go (accents, punctuation, address endings). */
public class KeyBoardTest {

    private static final float W = 1000;

    /** None on another, none off the board, and the first over the key. */
    private static float[] check(float left, float right, int n) {
        float cw = KeyBoard.optionWidth(left, right, W, n);
        float[] lefts = KeyBoard.optionLefts(left, right, W, n, cw);
        String at = "key " + left + "-" + right + ", " + n + " options: " + Arrays.toString(lefts);
        assertEquals(n, lefts.length);
        float[] sorted = lefts.clone();
        Arrays.sort(sorted);
        assertTrue(at, sorted[0] >= -0.01f && sorted[n - 1] + cw <= W + 0.01f);
        for (int i = 1; i < n; i++) assertEquals("side by side, " + at, sorted[i - 1] + cw, sorted[i], 0.01f);
        assertTrue("over the key, " + at, lefts[0] < right && lefts[0] + cw > left);
        return lefts;
    }

    @Test
    public void everyKeyOfEveryWidthWithAnyNumberOfOptions() {
        for (float keyWidth = 60; keyWidth <= 340; keyWidth += 7) {
            for (float left = 0; left + keyWidth <= W; left += 13) {
                for (int n = 1; n <= 10; n++) check(left, left + keyWidth, n);
            }
            for (int n = 1; n <= 10; n++) check(W - keyWidth, W, n);
        }
    }

    @Test
    public void awayFromTheNearerEdge() {
        assertArrayEquals(new float[]{0, 100, 200, 300}, check(0, 100, 4), 0.01f);
        assertArrayEquals(new float[]{900, 800, 700, 600}, check(900, 1000, 4), 0.01f);
    }

    /** They were on top of each other: .com .fr .nl .be .org .net. */
    @Test
    public void theAddressEndings() {
        float[] at = check(530, 773, EmailAddresses.ENDINGS.length);
        // .com over its key, .fr beside it.
        assertEquals(at[0] - W / EmailAddresses.ENDINGS.length, at[1], 0.01f);
    }

    /** On the letters all of them stay on the left, the last one at the edge: a little narrower. */
    @Test
    public void theFullStopsMarks() {
        int n = KeyboardLayouts.PUNCTUATION.length + 1;
        float[] at = check(740, 837, n);
        for (int i = 1; i < n; i++) assertTrue(at[i] < at[i - 1]);
        assertEquals(0, at[n - 1], 0.01f);
        // In an e-mail address the full stop is further left: some go to its other side.
        at = check(379, 530, n);
        assertTrue(at[1] < at[0] && at[n - 1] > at[0]);
    }

    /** On the letters of a phone held sideways, the lit option (the number) is as wide as its key: lifting types it. */
    @Test
    public void sidewaysTheNumberCoversItsKey() {
        float unit = W / (2 * KeyboardLayouts.HALF + KeyboardLayouts.MIDDLE);
        // The most options there are: a, with its number, itself and five accents.
        int n = KeyboardLayouts.ACCENTS.get("a").length + 2;
        for (int i = 0; i < 10; i++) {
            float left = (i < 5 ? i : i + KeyboardLayouts.MIDDLE) * unit;
            float[] at = check(left, left + unit, n);
            assertEquals(left, at[0], 0.01f);
            assertEquals(unit, KeyBoard.optionWidth(left, left + unit, W, n), 0.01f);
        }
    }
}
