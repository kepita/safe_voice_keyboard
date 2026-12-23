package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.view.inputmethod.EditorInfo;

import org.junit.Test;

import java.util.function.Consumer;

/** What is learned from your text, and where nothing is. */
public class WordLearnerTest {

    private static int count(Keys k, String word) {
        return k.learned.data(k.language).count(word);
    }

    private static int after(Keys k, String before, String word) {
        java.util.Map<String, Integer> next = k.learned.data(k.language).after(before);
        return next == null ? 0 : next.getOrDefault(word, 0);
    }

    @Test
    public void typedWordsWithTheOneBefore() {
        Keys k = new Keys("en").type("See you tomorrow. See you soon ");
        assertEquals(2, count(k, "see"));
        assertEquals(2, count(k, "you"));
        assertEquals(1, count(k, "tomorrow"));
        assertEquals(2, after(k, "see", "you"));
        assertEquals("a sentence's first word", 2, after(k, "^", "see"));
        assertEquals("not over a full stop", 0, after(k, "tomorrow", "see"));
    }

    @Test
    public void aWordCountsOnce() {
        // Finished by the space, then Send with nothing new.
        Keys k = new Keys("en").type("tomorrow");
        k.enter().enter();
        assertEquals(1, count(k, "tomorrow"));
    }

    @Test
    public void anUnfinishedWordDoesNotCount() {
        assertEquals(0, count(new Keys("en").type("see you tomor"), "tomor"));
    }

    @Test
    public void dictatedWordsWithTheOnesBefore() {
        Keys k = new Keys("en", "See ").dictate("you tomorrow. Thank you ");
        assertEquals(2, count(k, "you"));
        assertEquals("after the text that was there", 1, after(k, "see", "you"));
        assertEquals(1, after(k, "you", "tomorrow"));
        assertEquals(1, after(k, "^", "thank"));
        assertEquals(0, after(k, "tomorrow", "thank"));
    }

    @Test
    public void aMisheardWordIsTakenBack() {
        Keys k = new Keys("en").dictate("I work at Philips");
        assertEquals(1, count(k, "philips"));
        k.delete(7).type("Filips ");
        assertEquals(0, count(k, "philips"));
        assertEquals(1, count(k, "filips"));
    }

    // --- Where nothing is learned -----------------------------------------------------

    private static void learnsNothing(String where, Consumer<Keys> field) {
        Keys k = new Keys("en");
        field.accept(k);
        k.type("see you tomorrow ").dictate("thank you ").enter();
        for (String w : new String[]{"see", "you", "tomorrow", "thank"}) assertEquals(where, 0, count(k, w));
    }

    private static Consumer<Keys> text(int variation) {
        return k -> k.info.inputType = EditorInfo.TYPE_CLASS_TEXT | variation;
    }

    @Test
    public void fieldsThatAreNotForWords() {
        learnsNothing("a password", text(EditorInfo.TYPE_TEXT_VARIATION_PASSWORD));
        learnsNothing("a password shown", text(EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
        learnsNothing("an e-mail address", text(EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
        learnsNothing("a web address", text(EditorInfo.TYPE_TEXT_VARIATION_URI));
        learnsNothing("a number", k -> k.info.inputType = EditorInfo.TYPE_CLASS_NUMBER);
        learnsNothing("Also heard as", k -> k.info.privateImeOptions = FieldKind.RAW_DICTATION);
    }

    @Test
    public void incognitoOrSwitchedOff() {
        learnsNothing("incognito", k -> k.info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        learnsNothing("the setting off", k -> k.learns = false);
        learnsNothing("still loading", k -> k.loading = true);
    }

    @Test
    public void newWordsAreNotOfferedThereEither() {
        Keys k = new Keys("en");
        k.info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        assertNull(k.type("I live in Hilversum ").offer());
        Keys web = new Keys("en");
        web.info.inputType = EditorInfo.TYPE_CLASS_TEXT | EditorInfo.TYPE_TEXT_VARIATION_URI;
        assertNull(web.type("Hilversum ").offer());
    }
}
