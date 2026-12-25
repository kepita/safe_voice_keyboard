package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** What the keys do to words: Fix on space, Delete, the suggestions picked, each with its Undo. */
public class WordKeysTest {

    // --- Delete, with words selected ----------------------------------------------------

    @Test
    public void selectedWordsGoWithTheirSpace() {
        Keys k = new Keys("en", "We arrive on Monday at six with the kids. Bye");
        k.layout = KeyboardLayouts.VOICE;
        k.field.select(13, 19);
        k.keys.delete(k.field);
        assertEquals("We arrive on at six with the kids. Bye", k.text());
        k.undo();
        assertEquals("We arrive on Monday at six with the kids. Bye", k.text());
        // Before a full stop.
        k.field.select(27, 40);
        k.keys.deleteWord(k.field);
        assertEquals("We arrive on Monday at six. Bye", k.text());
        // On the letters another word may be typed there: only what is selected.
        k.layout = KeyboardLayouts.LETTERS;
        k.field.select(13, 19);
        k.keys.delete(k.field);
        assertEquals("We arrive on  at six. Bye", k.text());
    }

    // --- Fix on space -----------------------------------------------------------------

    @Test
    public void deleteRightAfterAFixBringsTheWordBack() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.type("I said thnak ");
        assertEquals("I said thank ", k.text());
        k.delete(1);
        assertEquals("I said thnak", k.text());
        // Only right after it: the next Delete takes a letter.
        k.delete(1);
        assertEquals("I said thna", k.text());
    }

    @Test
    public void afterAnotherKeyDeleteTakesALetter() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.type("I said thnak y").delete(1);
        assertEquals("I said thank ", k.text());
        k.delete(1);
        assertEquals("I said thank", k.text());
    }

    @Test
    public void aFixAndItsSpaceAreOneUndoStep() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.type("I said thnak ").undo();
        assertEquals("I said thnak", k.text());
    }

    @Test
    public void noFixOnTheSpeakScreenOrWithTheSettingOff() {
        assertEquals("I said thnak ", new Keys("en").type("I said thnak ").text());
        Keys k = new Keys("en").speakScreen();
        k.fixOnSpace = true;
        assertEquals("I said thnak ", k.type("I said thnak ").text());
    }

    @Test
    public void noFixWhileTheWordsLoad() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        k.loading = true;
        assertEquals("I said thnak ", k.type("I said thnak ").text());
    }

    // --- Suggestions over the letters -------------------------------------------------

    @Test
    public void aPickTakesTheTypedLettersPlace() {
        Keys k = new Keys("fr").type("On se voit dem").pick("demain");
        assertEquals("On se voit demain ", k.text());
        assertEquals(Collections.singletonList("LETTERS COMPLETE"), k.picked);
        assertEquals(1, Collections.frequency(k.counted, Metrics.Edit.SUGGESTION));
        k.undo();
        assertEquals("On se voit dem", k.text());
    }

    @Test
    public void aPickedNextWordStandsApart() {
        Keys k = new Keys("en", "Thank").type(" ").pick("you").pick("very");
        assertEquals("Thank you very ", k.text());
        assertEquals(Arrays.asList("LETTERS NEXT", "LETTERS NEXT"), k.picked);
        // Right after a mark: with a space.
        assertEquals("Thanks, you ", new Keys("en", "Thanks,").pick("you").text());
    }

    @Test
    public void noSecondSpaceBeforeOneThatIsThere() {
        Keys k = new Keys("en", "I said  to him").tapAt(7).type("tha").pick("thanks");
        assertEquals("I said thanks to him", k.text());
    }

    @Test
    public void aPickThatFixesASlipIsCountedAsOne() {
        Keys k = new Keys("en").type("I said thnak").pick("thank");
        assertEquals(Collections.singletonList("LETTERS FIX"), k.picked);
    }

    // --- A word tapped or selected ----------------------------------------------------

    @Test
    public void aTappedWordIsReplacedWhole() {
        Keys k = new Keys("en", "I'm on my whey home").tapAt(12).pick("way");
        assertEquals("I'm on my way home", k.text());
        assertEquals(Collections.singletonList("LETTERS SPOKEN"), k.picked);
        // It wasn't dictated: no misheard word, nothing to offer.
        assertNull(k.offer());
        k.undo();
        assertEquals("I'm on my whey home", k.text());
    }

    @Test
    public void aDictatedWordTappedIsOffered() {
        Keys k = new Keys("en");
        FixedWords.add(k.dictionary, "Kepita", "", "en");
        k.speakScreen().dictate("I work with kapita today ").select("kapita").pick("Kepita");
        assertEquals("I work with Kepita today ", k.text());
        FixedWords.Offer o = k.offer();
        assertNotNull(o);
        assertEquals("Kepita", o.word);
        assertEquals("kapita", o.heard);
        assertTrue("a new spelling of a word you have", o.known);
    }

    // --- The Speak screen's keys ------------------------------------------------------

    @Test
    public void aMisheardLastWordIsReplaced() {
        Keys k = new Keys("fr").speakScreen().dictate("Je rentre à la méson ");
        assertTrue(k.shown().toString(), k.shown().contains("maison"));
        k.pick("maison");
        assertEquals("Je rentre à la maison ", k.text());
        assertEquals(Collections.singletonList("VOICE SPOKEN"), k.picked);
        assertNotNull(k.offer());
        assertEquals("méson", k.offer().heard);
        // It no longer counts as a word of yours; its replacement does.
        assertEquals(0, k.learned.data("fr").count("méson"));
        assertEquals(1, k.learned.data("fr").count("maison"));
        k.undo();
        assertEquals("Je rentre à la méson ", k.text());
    }

    @Test
    public void theNextWordFollowsADictation() {
        Keys k = new Keys("en").speakScreen().dictate("Thank ").pick("you");
        assertEquals("Thank you ", k.text());
        assertEquals(Collections.singletonList("VOICE NEXT"), k.picked);
    }

    // --- Delete -----------------------------------------------------------------------

    @Test
    public void holdingDeleteTakesWholeWords() {
        Keys k = new Keys("en", "one two  three ").holdDelete();
        assertEquals("one two", k.text());
        k.holdDelete();
        assertEquals("one", k.text());
        k.holdDelete().holdDelete();
        assertEquals("", k.text());
        k.undo();
        assertEquals("one two  three ", k.text());
    }

    @Test
    public void holdingDeleteTakesTheSelectionFirst() {
        Keys k = new Keys("en", "one two three").select("two ").holdDelete();
        assertEquals("one three", k.text());
    }
}
