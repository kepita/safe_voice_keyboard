package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.view.inputmethod.EditorInfo;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

/** Which words the keys show, and how they are written. */
public class SuggesterTest {

    private static List<String> letters(Keys k, String typed) {
        return k.type(typed).shown();
    }

    // --- Over the letters -------------------------------------------------------------

    @Test
    public void theWordBeingTyped() {
        assertTrue(letters(new Keys("fr"), "on se voit dem").contains("demain"));
        assertTrue(letters(new Keys("en"), "see you tomo").contains("tomorrow"));
    }

    @Test
    public void writtenAsTyped() {
        assertTrue(letters(new Keys("fr"), "Bonj").contains("Bonjour"));
        assertTrue(letters(new Keys("fr"), "BONJ").contains("BONJOUR"));
    }

    @Test
    public void nextWordsWithACapitalAtASentencesStart() {
        for (String w : new Keys("en", "See you. ").shown()) {
            assertTrue(w, Character.isUpperCase(w.codePointAt(0)));
        }
        assertTrue(new Keys("en", "Thank ").shown().contains("you"));
        // A search box takes no capitals.
        Keys search = new Keys("en");
        search.info.inputType = EditorInfo.TYPE_CLASS_TEXT;
        search.info.imeOptions = EditorInfo.IME_ACTION_SEARCH;
        for (String w : search.shown()) assertFalse(w, w.startsWith("The"));
    }

    @Test
    public void theMiddleKeyIsWhatTheSpaceBarWrites() {
        Keys k = new Keys("en");
        k.fixOnSpace = true;
        List<String> bar = letters(k, "I said thnak");
        assertEquals("thank", bar.get(0));
        assertEquals("the word as typed is a tap away", "thnak", bar.get(1));
    }

    @Test
    public void aTappedWordGetsOthers() {
        Keys k = new Keys("en", "I'm on my whey home").tapAt(12);
        assertEquals("way", k.shown().get(0));
        assertFalse(k.shown().contains("whey"));
        // Written with a capital at a sentence's start.
        assertTrue(new Keys("fr", "Ce soir. méson").tapAt(11).shown().contains("Maison"));
    }

    @Test
    public void yourWordsAndTheOnesYouHide() {
        Keys k = new Keys("en");
        FixedWords.add(k.dictionary, "Hilversum", "", "en");
        assertTrue(letters(k, "I live in Hilv").contains("Hilversum"));
        Keys hides = new Keys("en");
        hides.learned.hide("tomorrow");
        assertFalse(letters(hides, "see you tomo").contains("tomorrow"));
    }

    // --- On the Speak screen ----------------------------------------------------------

    @Test
    public void otherWordsOnlyForAMisheardOne() {
        Keys k = new Keys("fr").speakScreen().dictate("Je rentre à la méson ");
        Suggester.Job job = k.suggest();
        assertTrue(job.speakWords.toString(), job.speakWords.contains("maison"));
        assertFalse("shown as fixes", job.speakFixes.contains(false));
        // Once something else is typed, the words are the next ones.
        assertFalse(k.type("de ").suggest().speakFixes.contains(true));
        // A word that was probably right: next words at once.
        job = new Keys("en").speakScreen().dictate("Thank ").suggest();
        assertTrue(job.speakWords.contains("you"));
        assertFalse(job.speakFixes.contains(true));
    }

    @Test
    public void nothingAtASentencesStart() {
        assertEquals(Collections.emptyList(), new Keys("en").speakScreen().shown());
        assertEquals(Collections.emptyList(), new Keys("en", "See you. ").speakScreen().shown());
    }

    // --- When there is nothing to show ------------------------------------------------

    @Test
    public void whileTheWordsLoad() {
        Keys k = new Keys("en").type("tomo");
        k.loading = true;
        Suggester.Job job = k.suggest();
        assertTrue("to be tried again", job.waiting);
        assertEquals(Collections.emptyList(), job.letterWords);
        k.loading = false;
        assertFalse(k.suggest().waiting);
        assertFalse(k.shown().isEmpty());
    }

    @Test
    public void aLanguageWithoutAWordList() {
        Keys k = new Keys("nl").type("morg");
        assertFalse("nothing to wait for", k.suggest().waiting);
        assertEquals(Collections.emptyList(), k.shown());
    }

    @Test
    public void aPasswordField() {
        Keys k = new Keys("en");
        k.info.inputType = EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_VARIATION_PASSWORD;
        assertEquals(Collections.emptyList(), letters(k, "tomo"));
    }
}
