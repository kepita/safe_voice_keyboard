package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.Properties;

import org.junit.Test;

/** Each language's letters: AZERTY, QWERTY or QWERTZ. */
public class KeyLayoutTest {

    @Test
    public void eachLanguageStartsOnItsUsualLetters() {
        assertEquals(KeyLayout.AZERTY, KeyLayout.forLanguage("fr"));
        assertEquals(KeyLayout.QWERTZ, KeyLayout.forLanguage("de"));
        assertEquals(KeyLayout.QWERTZ, KeyLayout.forLanguage("cs"));
        assertEquals(KeyLayout.QWERTY, KeyLayout.forLanguage("en"));
        assertEquals(KeyLayout.QWERTY, KeyLayout.forLanguage("nl"));
        assertEquals(KeyLayout.QWERTY, KeyLayout.forLanguage("es"));
    }

    @Test
    public void theBoardsRows() {
        String[][] qwertz = KeyboardLayouts.letterBoard(KeyLayout.QWERTZ);
        assertEquals("z", qwertz[0][5]);
        assertEquals("y", qwertz[2][1]);
        assertTrue(qwertz[2][0].startsWith("{shift}"));
        assertTrue(qwertz[2][qwertz[2].length - 1].startsWith("{back}"));
        String[][] azerty = KeyboardLayouts.letterBoard(KeyLayout.AZERTY);
        assertArrayEquals(new String[] {"q", "s", "d", "f", "g", "h", "j", "k", "l", "m"}, azerty[1]);
        assertEquals(10, KeyboardLayouts.letterBoard(KeyLayout.QWERTY)[0].length);
    }

    @Test
    public void slipsFollowTheLayout() {
        // z sits next to t and u on QWERTZ, next to a and e on AZERTY.
        float[] z = KeyLayout.QWERTZ.positions.get('z');
        float[] t = KeyLayout.QWERTZ.positions.get('t');
        assertEquals(1f, z[0] - t[0], 0.01f);
        assertEquals(KeyLayout.AZERTY.positions.get('a')[0] + 1, KeyLayout.AZERTY.positions.get('z')[0], 0.01f);
    }

    @Test
    public void yourLanguagesKeepTheLettersYouHadAndNewOnesGetTheirOwn() {
        Languages.State s = new Languages.State();
        s.languages.addAll(Arrays.asList("fr", "en"));
        // Before 0.24.1: AZERTY for everything; the languages you had keep it.
        assertEquals(KeyLayout.AZERTY, Languages.layoutOf(s, "en", KeyLayout.AZERTY));
        // Never chosen: each its own.
        assertEquals(KeyLayout.QWERTY, Languages.layoutOf(s, "en", null));
        // A language added now gets its own, whatever the old setting.
        Languages.add(s, "de");
        assertEquals(KeyLayout.QWERTZ, Languages.layoutOf(s, "de", KeyLayout.AZERTY));
        // Chosen for a language: kept, saved and read back.
        s.layouts.put("en", KeyLayout.AZERTY);
        Properties p = Languages.toProperties(s);
        Languages.State back = Languages.parse(p);
        assertEquals(KeyLayout.AZERTY, back.layouts.get("en"));
        assertEquals(KeyLayout.QWERTZ, back.layouts.get("de"));
        assertNull(back.layouts.get("fr"));
        assertNull(KeyLayout.of("dvorak"));
        assertEquals(Collections.singletonList("fr"), Collections.singletonList(back.languages.get(0)));
    }
}
