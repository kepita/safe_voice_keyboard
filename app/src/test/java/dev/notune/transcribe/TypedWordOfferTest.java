package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/** "Add to my words?" for a new word typed on the letters ({@link FixedWords#typedWord}). */
public class TypedWordOfferTest {

    @Test
    public void anUnknownTypedWordIsOffered() {
        Keys k = new Keys("en").type("I live in Hilversum ");
        assertNotNull(k.offer());
        assertEquals("Hilversum", k.offer().word);
        assertEquals("", k.offer().heard);
        Keys fr = new Keys("fr").type("On va chez Gooiland ");
        assertNotNull(fr.offer());
        assertEquals("Gooiland", fr.offer().word);
    }

    @Test
    public void aMarkAlsoEndsTheWord() {
        Keys k = new Keys("en").type("Hilversum.");
        assertNotNull(k.offer());
    }

    @Test
    public void knownWordsAreNotOffered() {
        assertNull(new Keys("en").type("I live in Amsterdam ").offer());
        assertNull(new Keys("en").type("hello there ").offer());
        assertNull(new Keys("fr").type("la maison ").offer());
        // Any case or accents: "Maison", "deja".
        assertNull(new Keys("fr").type("Maison ").offer());
        assertNull(new Keys("fr").type("deja ").offer());
    }

    @Test
    public void shortWordsAreNotOffered() {
        assertNull(new Keys("en").type("xq ").offer());
    }

    @Test
    public void numbersAndAddressesAreNotOffered() {
        assertNull(new Keys("en").type("abc123 ").offer());
    }

    @Test
    public void aSlipIsOfferedOnlyTheSecondTime() {
        Keys k = new Keys("en").type("I said thnak ");
        assertNull(k.offer());
        k.type("thnak ");
        assertNotNull(k.offer());
        assertEquals("thnak", k.offer().word);
    }

    @Test
    public void fixOnSpaceWins() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.type("I said thnak ");
        assertEquals("I said thank ", k.text());
        assertNull(k.offer());
    }

    @Test
    public void wordsSaidNoToAndMyWordsAreNotOffered() {
        Keys no = new Keys("en");
        no.no.add("Hilversum");
        assertNull(no.type("Hilversum ").offer());
        Keys mine = new Keys("en");
        FixedWords.add(mine.dictionary, "Hilversum", "", "en");
        assertNull(mine.type("Hilversum ").offer());
    }

    @Test
    public void aPickedSuggestionIsNotOffered() {
        Keys k = new Keys("en").type("Hil").pick("Hilversum");
        assertNull(k.offer());
    }

    @Test
    public void aWordChangedAfterTypingIsNotOffered() {
        // Typed, then the cursor moved elsewhere and back: not one typing run.
        Keys k = new Keys("en").type("Hilver").tapAt(0).tapAt(6).type("sum ");
        assertNull(k.offer());
    }

    @Test
    public void deletingLettersKeepsTheRun() {
        Keys k = new Keys("en").type("Hilverx").delete(1).type("sum ");
        assertNotNull(k.offer());
        assertEquals("Hilversum", k.offer().word);
    }

    @Test
    public void aWordPickedAsTypedIsOfferedAtOnce() {
        // Fix on space would write another word; the left key keeps "thnak", and it's offered.
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.type("I said thnak").pick("thnak");
        assertEquals("I said thnak ", k.text());
        assertNotNull(k.offer());
        assertEquals("thnak", k.offer().word);
    }
}
