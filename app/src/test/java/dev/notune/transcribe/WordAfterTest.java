package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Typing in the middle of a sentence (editing a dictation): the word after the cursor counts too. */
public class WordAfterTest {

    private static List<String> typing(String lang, String prev2, String prev1, String typed, String next) {
        KeyLayout layout = "en".equals(lang) ? KeyLayout.QWERTY : KeyLayout.AZERTY;
        List<String> out = new ArrayList<>();
        for (WordSuggest.Suggestion s : TestData.words(lang).typing(prev2, prev1, typed, next, layout,
                Collections.emptyList(), null, Collections.emptySet(), WordSuggest.SHOWN)) {
            out.add(s.word);
        }
        return out;
    }

    private static List<String> between(String lang, String prev2, String prev1, String next) {
        List<String> out = new ArrayList<>();
        for (WordSuggest.Suggestion s : TestData.words(lang).next(prev2, prev1, next, WordSuggest.SHOWN,
                Collections.emptyList(), null, Collections.emptySet())) {
            out.add(s.word);
        }
        return out;
    }

    @Test
    public void theWordAfterTheCursor() {
        assertEquals("to", WordSuggest.wordAfter(" to go"));
        assertEquals("to", WordSuggest.wordAfter("to go"));
        assertEquals("l'école", WordSuggest.wordAfter(" l'école demain"));
        assertNull(WordSuggest.wordAfter(""));
        assertNull(WordSuggest.wordAfter(null));
        assertNull(WordSuggest.wordAfter(". Next one"));
        assertNull(WordSuggest.wordAfter("\nNew line"));
    }

    @Test
    public void aWordBeingTypedFitsTheWordAfter() {
        // "I wa| to go": want, not was.
        assertEquals("was", typing("en", "^", "i", "wa", null).get(0));
        assertEquals("want", typing("en", "^", "i", "wa", "to").get(0));
        // "je pe| pas": peux (je peux pas), not pense.
        assertEquals("pense", typing("fr", "^", "je", "pe", null).get(0));
        assertEquals("peux", typing("fr", "^", "je", "pe", "pas").get(0));
        // "tu ve| venir": veux and veut first.
        assertEquals(List.of("veux", "veut"), typing("fr", "^", "tu", "ve", "venir").subList(0, 2));
    }

    @Test
    public void theWordAfterNeverBringsInWordsTheLettersHardlyFit() {
        assertFalse(typing("fr", "^", "je", "vai", "au").contains("gauche"));
        assertFalse(typing("fr", "^", "bonne", "nui", "à").contains("naissance"));
        assertFalse(typing("en", "a", "have", "nic", "day").contains("big"));
        assertEquals("nice", typing("en", "a", "have", "nic", "day").get(0));
    }

    @Test
    public void aWordPutInBetweenFitsBothSides() {
        // "I | to go": want.
        assertFalse(between("en", "^", "i", null).contains("want"));
        assertEquals("want", between("en", "^", "i", "to").get(0));
        // Only words that fit after the words before: "eh bien" doesn't make "je eh".
        assertFalse(between("fr", "^", "je", "bien").contains("eh"));
        assertTrue(between("fr", "^", "je", "bien").contains("suis"));
    }

    @Test
    public void theSpaceBarWritesWhatTheMiddleKeyShows() {
        // The same word after it is weighed by both: the middle key and the space bar agree.
        String[][] cases = {{"en", "^", "i", "wou", "like"}, {"fr", "^", "je", "voudr", "bien"}};
        for (String[] c : cases) {
            KeyLayout layout = "en".equals(c[0]) ? KeyLayout.QWERTY : KeyLayout.AZERTY;
            WordSuggest.Suggestion space = SpaceFix.spaceWord(TestData.words(c[0]), c[1], c[2], c[3], c[4], layout,
                    Collections.emptyList(), null, Collections.emptySet(), false);
            assertEquals(c[3], typing(c[0], c[1], c[2], c[3], c[4]).get(0), space.word);
        }
    }
}
