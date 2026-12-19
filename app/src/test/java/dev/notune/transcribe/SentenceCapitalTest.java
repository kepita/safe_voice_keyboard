package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.Set;
import java.util.function.Supplier;

/** A capital at a sentence's start: dictations, and suggestions for a touched word. */
public class SentenceCapitalTest {
    private static final Supplier<Set<String>> NONE = Collections::emptySet;

    private static String dictate(String before, String text) {
        return RustInputMethodService.fitSentence(before, text, true, NONE);
    }

    @Test
    public void aDictationAfterAFullStopStartsWithACapital() {
        assertEquals("And then we left", dictate("We ate. ", "and then we left"));
        assertEquals("And then", dictate("We ate.", "and then"));
        assertEquals("Ok", dictate("Really? ", "ok"));
        assertEquals("Ok", dictate("Wait… ", "ok"));
        assertEquals("Ok", dictate("He said \"yes.\" ", "ok"));
    }

    @Test
    public void aDictationAtTheStartOrOnANewLineStartsWithACapital() {
        assertEquals("Hello", dictate("", "hello"));
        assertEquals("Hello", dictate("Dear Jan,\n", "hello"));
    }

    @Test
    public void aDictationAfterAnEmojiStartsWithACapital() {
        assertEquals("Demain on va", dictate("Merci 😀 ", "demain on va"));
    }

    @Test
    public void aDictationInsideASentenceStillGoesOnInLowerCase() {
        assertEquals("how are you", dictate("Hello world ", "How are you"));
        assertEquals("I think so", dictate("Well ", "I think so"));
    }

    @Test
    public void wordsWithCapitalsInsideKeepThem() {
        assertEquals("iPhone is here", dictate("Look. ", "iPhone is here"));
        assertEquals("eBay", dictate("", "eBay"));
    }

    @Test
    public void fieldsWithoutCapitalsAreLeftAlone() {
        assertEquals("whatsapp", RustInputMethodService.fitSentence("", "whatsapp", false, NONE));
        assertEquals("and then", RustInputMethodService.fitSentence("We ate. ", "and then", false, NONE));
    }

    @Test
    public void upperFirst() {
        assertEquals("Bonjour", RustInputMethodService.upperFirst("bonjour"));
        assertEquals("Été", RustInputMethodService.upperFirst("été"));
        assertEquals("", RustInputMethodService.upperFirst(""));
        assertEquals("Paris", RustInputMethodService.upperFirst("Paris"));
    }

    @Test
    public void aWordSelectedOrTappedAfterAFullStopStartsASentence() {
        // Selected: the text before the selection decides.
        TouchedWord selected = TouchedWord.find("We ate. ", "world", " is big", false);
        assertTrue(RustInputMethodService.atSentenceStart(selected.before));
        // Tapped inside the word.
        TouchedWord tapped = TouchedWord.find("We ate. wo", null, "rld is big", false);
        assertTrue(RustInputMethodService.atSentenceStart(tapped.before));
        // Inside a sentence: no capital.
        TouchedWord inside = TouchedWord.find("We ate a wo", null, "rld", false);
        assertFalse(RustInputMethodService.atSentenceStart(inside.before));
    }
}
