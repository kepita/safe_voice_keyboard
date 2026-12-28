package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** When the keyboard is the wide, low one, and how tall that is. */
public class SidewaysTest {

    @Test
    public void onlyAPhoneOnItsSide() {
        assertTrue(Sideways.is(915, 412));
        assertTrue("a small phone", Sideways.is(740, 360));
        assertTrue("without the status bar", Sideways.is(891, 387));
        assertFalse("upright", Sideways.is(412, 915));
        assertFalse("an open foldable", Sideways.is(841, 673));
        assertFalse("a tablet", Sideways.is(1280, 800));
        assertFalse("a square screen", Sideways.is(500, 500));
    }

    @Test
    public void lessOfTheScreenThanSixRowsTook() {
        assertEquals(0.45f, Sideways.height(412, BigKeysPrefs.HEIGHT_DEFAULT) / 412, 0.01f);
        assertTrue(Sideways.height(360, BigKeysPrefs.HEIGHT_DEFAULT) / 360 < 0.47f);
    }

    /** It was always at least 232 dp there. */
    @Test
    public void followsTheHeightSetting() {
        float before = 0;
        for (int percent = BigKeysPrefs.HEIGHT_MIN; percent <= BigKeysPrefs.HEIGHT_MAX; percent++) {
            for (int screen = 320; screen < 600; screen += 20) {
                float h = Sideways.height(screen, percent);
                assertTrue(h >= Sideways.MIN_HEIGHT && h <= Sideways.MAX_HEIGHT && h < 232);
            }
            float h = Sideways.height(412, percent);
            assertTrue(h >= before);
            before = h;
        }
        assertTrue("a taller keyboard is taller here too", Sideways.height(412, 44) > Sideways.height(412, 36));
    }
}
