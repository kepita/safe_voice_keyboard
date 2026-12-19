package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The rules of {@link FixedWords#decide} and {@link FixedWords#add}. */
public class FixedWordsDecideTest {
    private final Dictionary.Data dictionary = new Dictionary.Data();
    private final List<String> no = new ArrayList<>();

    private final FixedWords.Lookup lookup = new FixedWords.Lookup() {
        @Override
        public Dictionary.Data dictionary() {
            return dictionary;
        }

        @Override
        public boolean excluded(String word) {
            for (String w : no) if (Dictionary.key(w).equals(Dictionary.key(word))) return true;
            return false;
        }

        @Override
        public boolean common(String language, String phrase) {
            return TestData.isCommon(language, phrase);
        }
    };

    private FixedWords.Offer decide(String word, String heard) {
        return FixedWords.decide(lookup, word, heard, "en", false);
    }

    @Test
    public void aNewWordIsOfferedWithHowItWasHeard() {
        FixedWords.Offer o = decide("Hilversum", "hill version");
        assertNotNull(o);
        assertEquals("Hilversum", o.word);
        assertEquals("hill version", o.heard);
        assertFalse(o.known);
    }

    @Test
    public void capitalsSpacesAndHyphensOnlyOfferNothing() {
        assertNull(decide("Hilversum", "hilversum"));
        assertNull(decide("Hilversum", "Hil versum"));
        assertNull(decide("Saint-Malo", "saint malo"));
    }

    @Test
    public void tooShortOrNoLettersOfferNothing() {
        assertNull(decide("A", "eh"));
        assertNull(decide("42", "forty two"));
        assertNull(decide("Hilversum", " "));
    }

    @Test
    public void aWordSaidNoToIsNotOfferedAgain() {
        no.add("hilversum");
        assertNull(decide("Hilversum", "hill version"));
    }

    @Test
    public void aWordInTheDictionaryOnlyForANewSpelling() {
        FixedWords.add(dictionary, "Hilversum", "hill version", "en");
        FixedWords.Offer o = decide("Hilversum", "hill fersum");
        assertNotNull(o);
        assertTrue(o.known);
        assertEquals("hill fersum", o.heard);
        assertNull(decide("Hilversum", "Hill Version"));
        // Heard as a common word: it would change that word in every dictation.
        assertNull(decide("Hilversum", "version"));
    }

    @Test
    public void heardAsACommonWordIsAWordToKeep() {
        FixedWords.Offer o = decide("Laterre", "later");
        assertNotNull(o);
        assertEquals("", o.heard);
    }

    @Test
    public void twoCommonWordsAreAGrammarFix() {
        assertNull(decide("was", "is"));
        assertNull(decide("their", "there"));
        // ...unless typed as a name.
        assertNotNull(FixedWords.decide(lookup, "Rose", "rows", "en", true));
    }

    @Test
    public void addMergesIntoOneEntry() {
        FixedWords.add(dictionary, "Hilversum", "hill version", "en");
        FixedWords.add(dictionary, "hilversum", "hill fersum", "fr");
        FixedWords.add(dictionary, "Hilversum", "Hill Version", "en");
        assertEquals(1, dictionary.words.size());
        Dictionary.Word w = dictionary.words.get(0);
        assertEquals("Hilversum", w.word);
        assertEquals(Arrays.asList("hill version", "hill fersum"), w.heardAs);
        assertEquals(Arrays.asList("en", "fr"), w.languages);
    }

    @Test
    public void aWordForOneLanguageIsNewInTheOther() {
        FixedWords.add(dictionary, "Gooiland", "goy land", "fr");
        FixedWords.Offer o = decide("Gooiland", "hoy land");
        assertNotNull(o);
        assertFalse(o.known);
    }
}
