package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * "Add to my words?" after fixing dictated text, on the letters and the
 * Speak screen, with the keyboard's own steps ({@link Keys}).
 */
public class TypingFixTest {

    private static void assertOffer(Keys k, String word, String heard) {
        FixedWords.Offer o = k.offer();
        assertNotNull("No offer for " + word + " in \"" + k.text() + "\"", o);
        assertEquals(word, o.word);
        assertEquals(heard, o.heard);
    }

    // --- How a word gets fixed ---------------------------------------------------------

    @Test
    public void selectADictatedWordAndTypeOverIt() {
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilversum ");
        assertEquals("I live in Hilversum ", k.text());
        assertOffer(k, "Hilversum", "hill version");
    }

    @Test
    public void deleteLettersAndTypeTheRest() {
        // "Revolute" heard: delete "te", type "t".
        Keys k = new Keys("en").dictate("Pay me with Revolute").delete(2).type("t ");
        assertEquals("Pay me with Revolut ", k.text());
        assertOffer(k, "Revolut", "Revolute");
    }

    @Test
    public void onlyDeleteLetters() {
        Keys k = new Keys("en").dictate("Pay me with Revolute").delete(1).type(" ");
        assertOffer(k, "Revolut", "Revolute");
    }

    @Test
    public void deleteTheWholeWordLetterByLetter() {
        Keys k = new Keys("en").dictate("I work at Philips").delete(7).type("Filips ");
        assertEquals("I work at Filips ", k.text());
        assertOffer(k, "Filips", "Philips");
    }

    @Test
    public void deleteTheWordAndItsSpaceLetterByLetter() {
        Keys k = new Keys("en").dictate("I work at Philips").delete(8).type(" Filips ");
        assertEquals("I work at Filips ", k.text());
        assertOffer(k, "Filips", "Philips");
    }

    @Test
    public void holdDeleteThenTypeTheWord() {
        // Holding Delete takes " Philips" with its space; the space typed next
        // doesn't end the fix.
        Keys k = new Keys("en").dictate("I work at Philips").holdDelete().type(" Filips ");
        assertEquals("I work at Filips ", k.text());
        assertOffer(k, "Filips", "Philips");
    }

    @Test
    public void retypeTheEndOfAWord() {
        Keys k = new Keys("fr").dictate("On va au Gooilande").delete(1).type(" ");
        assertOffer(k, "Gooiland", "Gooilande");
    }

    // --- How the word ends -------------------------------------------------------------

    @Test
    public void aMarkEndsTheWord() {
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilversum,");
        assertOffer(k, "Hilversum", "hill version");
    }

    @Test
    public void enterEndsTheWord() {
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilversum").enter();
        assertOffer(k, "Hilversum", "hill version");
    }

    @Test
    public void theAppsSendButtonEndsTheWord() {
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilversum")
                .appSends();
        assertOffer(k, "Hilversum", "hill version");
    }

    @Test
    public void tappingElsewhereEndsTheWord() {
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilversum")
                .tapAt(0);
        assertOffer(k, "Hilversum", "hill version");
    }

    @Test
    public void pickingASuggestionEndsTheWord() {
        // Typing "Hilv" over the dictated words, then the bar's "Hilversum" (one of My words).
        Keys k = new Keys("en").dictate("I live in hill version").select("hill version").type("Hilv")
                .pick("Hilversum");
        assertEquals("I live in Hilversum ", k.text());
        assertOffer(k, "Hilversum", "hill version");
    }

    // --- The Speak screen --------------------------------------------------------------

    @Test
    public void speakScreenFinishesAHalfDeletedWord() {
        // "méson" heard: delete "son", then the reply keys' "maison".
        Keys k = new Keys("fr").dictate("La méson").delete(3).pick("maison");
        assertEquals("La maison ", k.text());
        assertOffer(k, "maison", "méson");
    }

    @Test
    public void speakScreenKeepsTheStartOfAWord() {
        // "Revolute" heard: delete "ute", then the reply keys' "Revolut".
        Keys k = new Keys("en").dictate("Pay with Revolute").delete(3).pick("Revolut");
        assertOffer(k, "Revolut", "Revolute");
    }

    // --- No offer ----------------------------------------------------------------------

    @Test
    public void textThatWasntDictatedIsntAFix() {
        Keys k = new Keys("en").type("I work at Philips").delete(7).type("Filips ");
        // A new typed word may be offered, but never as a fix of "Philips".
        FixedWords.Offer o = k.offer();
        assertTrue(o == null || o.heard.isEmpty());
    }

    @Test
    public void deletingAFillerWordOffersNothing() {
        Keys k = new Keys("en").dictate("so um").delete(3).type(" ");
        assertNull(k.offer());
    }

    @Test
    public void capitalsOnlyOfferNothing() {
        Keys k = new Keys("en").dictate("I flew to paris today").select("paris").type("Paris ");
        assertNull(k.offer());
    }

    @Test
    public void aGrammarFixOffersNothing() {
        // Heard "is", typed "was": both common words.
        Keys k = new Keys("en").dictate("It is late").select("is").type("was ");
        assertNull(k.offer());
    }

    @Test
    public void wordsSaidNoToArentOfferedAgain() {
        Keys k = new Keys("en");
        k.no.add("Hilversum");
        k.dictate("I live in hill version").select("hill version").type("Hilversum ");
        assertNull(k.offer());
    }

    @Test
    public void aWordInTheDictionaryIsOfferedForItsNewSpelling() {
        Keys k = new Keys("en");
        FixedWords.add(k.dictionary, "Hilversum", "hill version", "en");
        k.dictate("I live in hill fersum").select("hill fersum").type("Hilversum ");
        FixedWords.Offer o = k.offer();
        assertNotNull(o);
        assertTrue(o.known);
        assertEquals("hill fersum", o.heard);
        // The same spelling again: nothing.
        Keys again = new Keys("en");
        FixedWords.add(again.dictionary, "Hilversum", "hill version", "en");
        again.dictate("I live in hill version").select("hill version").type("Hilversum ");
        assertNull(again.offer());
    }

    // --- Names -------------------------------------------------------------------------

    @Test
    public void aCapitalInsideASentenceIsAName() {
        TypingFix.Finished name = new TypingFix.Finished("Rose", "rows", "Rose", "I met Rose");
        assertTrue(name.nameLike());
        TypingFix.Finished start = new TypingFix.Finished("Rose", "rows", "Rose", "Hello. Rose");
        assertFalse(start.nameLike());
        // Heard as a common word, typed as a common word with a capital mid-sentence: still offered.
        Keys k = new Keys("en").dictate("I met rows today").select("rows").type("Rose ");
        assertOffer(k, "Rose", "");
    }

    // --- The words before and after ----------------------------------------------------

    @Test
    public void fixedWordReadsTheWholeWord() {
        String[] w = TypingFix.fixedWord("On va au Gooi", "lande", "", " ", "On va au Gooi lande");
        assertNull(w);
        w = TypingFix.fixedWord("Pay with Revolut", "", "", "e", "Pay with Revolute");
        assertEquals("Revolut", w[0]);
        assertEquals("Revolute", w[1]);
        // "shed|make" → "shared make": the word after the space isn't part of it.
        w = TypingFix.fixedWord("shared", "", "ared", "ed", "shed make");
        assertEquals("shared", w[0]);
        assertEquals("shed", w[1]);
    }
}
