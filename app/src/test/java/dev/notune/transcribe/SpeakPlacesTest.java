package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import dev.notune.transcribe.SpeakPlaces.Key;
import dev.notune.transcribe.SpeakPlaces.Place;
import dev.notune.transcribe.SpeakPlaces.TopRight;

import org.junit.Test;

import java.util.Map;

/** Where the Speak screen's keys go, upright and sideways. */
public class SpeakPlacesTest {

    private static void at(Map<Key, Place> places, Key key, float... at) {
        Place p = places.get(key);
        assertArrayEquals(key.name(), at, new float[]{p.col, p.row, p.cols, p.rows}, 0.001f);
    }

    /** No two keys share a place, and none sticks out. Returns the share of the screen they cover. */
    private static float check(boolean sideways, TopRight top, boolean model) {
        String which = (sideways ? "sideways " : "upright ") + top + (model ? " with a model" : "");
        Map<Key, Place> places = SpeakPlaces.of(sideways, top, model);
        int columns = SpeakPlaces.columns(sideways);
        int rows = SpeakPlaces.rows(sideways);
        float area = 0;
        for (Map.Entry<Key, Place> a : places.entrySet()) {
            Place p = a.getValue();
            String key = which + ", " + a.getKey();
            assertTrue(key, p.col >= 0 && p.row >= 0 && p.cols >= 1 && p.rows >= 1);
            assertTrue(key, p.col + p.cols <= columns + 0.001f && p.row + p.rows <= rows + 0.001f);
            area += p.cols * p.rows;
            for (Map.Entry<Key, Place> b : places.entrySet()) {
                Place q = b.getValue();
                boolean apart = a.getKey() == b.getKey()
                        || p.col + p.cols <= q.col + 0.001f || q.col + q.cols <= p.col + 0.001f
                        || p.row + p.rows <= q.row + 0.001f || q.row + q.rows <= p.row + 0.001f;
                assertTrue(key + " over " + b.getKey(), apart);
            }
        }
        return area / (columns * rows);
    }

    @Test
    public void everyKeyHasItsOwnPlace() {
        for (TopRight top : TopRight.values()) {
            assertEquals(1f, check(false, top, true), 0.001f);
            assertEquals("Edit's cell stays empty", 35 / 36f, check(false, top, false), 0.001f);
            assertEquals(1f, check(true, top, true), 0.001f);
            assertEquals("sideways, no empty cell", 1f, check(true, top, false), 0.001f);
        }
    }

    @Test
    public void theSameKeysBothWays() {
        for (TopRight top : TopRight.values()) {
            for (boolean model : new boolean[]{false, true}) {
                assertEquals(SpeakPlaces.of(false, top, model).keySet(), SpeakPlaces.of(true, top, model).keySet());
            }
        }
        Map<Key, Place> all = SpeakPlaces.of(true, TopRight.LANGUAGE_AND_READ, true);
        assertEquals("all but the 6th suggestion", Key.values().length - 1, all.size());
        assertFalse(all.containsKey(Key.SIXTH));
    }

    /** Where they have been since the Speak screen came. */
    @Test
    public void uprightNothingMoves() {
        Map<Key, Place> p = SpeakPlaces.of(false, TopRight.LANGUAGE_AND_READ, true);
        at(p, Key.REPLY_1, 0, 0, 2, 1);
        at(p, Key.REPLY_5, 2, 1, 2, 1);
        at(p, Key.LANGUAGE, 4, 1, 1, 1);
        at(p, Key.READ, 5, 1, 1, 1);
        at(p, Key.EMOJI_4, 1, 3, 1, 1);
        at(p, Key.SPEAK, 2, 2, 2, 2);
        at(p, Key.CLIPBOARD, 4, 2, 1, 1);
        at(p, Key.FIX, 4, 3, 1, 1);
        at(p, Key.EDIT, 4, 4, 1, 1);
        at(p, Key.SEND, 5, 5, 1, 1);
        Map<Key, Place> bare = SpeakPlaces.of(false, TopRight.READ, false);
        at(bare, Key.READ, 4, 1, 2, 1);
        at(bare, Key.CLIPBOARD, 4, 2, 1, 2);
    }

    @Test
    public void sidewaysSpeakInTheMiddleAndTheThumbKeysInTheCorners() {
        Map<Key, Place> p = SpeakPlaces.of(true, TopRight.LANGUAGE_AND_READ, true);
        at(p, Key.SPEAK, 5, 1, 3, 2);
        at(p, Key.UNDO, 0, 1, 1, 1);
        at(p, Key.NEXT, 0, 2, 1, 1);
        at(p, Key.DELETE, 12, 1, 1, 1);
        at(p, Key.SEND, 12, 2, 1, 1);
    }

    @Test
    public void sidewaysTheFullStopIsNextToTheComma() {
        for (boolean model : new boolean[]{false, true}) {
            Map<Key, Place> p = SpeakPlaces.of(true, TopRight.LANGUAGE_AND_READ, model);
            at(p, Key.COMMA, 8, 2, 1, 1);
            at(p, Key.DOT, 9, 2, 1, 1);
            at(p, Key.SPACE, 10, 2, 2, 1);
        }
    }
}
