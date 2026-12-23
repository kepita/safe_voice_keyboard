package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Collections;
import java.util.Set;

/** The text rules not covered by the tests of what uses them (see also SentenceCapitalTest). */
public class TextRulesTest {

    private static String[] words(String... w) {
        return w;
    }

    @Test
    public void finalFullStop() {
        assertEquals("Hello world", TextRules.dropFinalFullStop("Hello world."));
        assertEquals("Hello world", TextRules.dropFinalFullStop("Hello world. "));
        assertEquals("One. Two", TextRules.dropFinalFullStop("One. Two."));
        // Anything else that ends it stays.
        for (String s : words("Wait...", "Wait…", "Really?", "Yes!", "Hello world", "")) {
            assertEquals(s, TextRules.dropFinalFullStop(s));
        }
    }

    @Test
    public void suggestionsFollowTheTypedCase() {
        assertEquals("bonjour", TextRules.caseLike("bonjour", "bonj"));
        assertEquals("Bonjour", TextRules.caseLike("bonjour", "Bonj"));
        assertEquals("BONJOUR", TextRules.caseLike("bonjour", "BONJ"));
        // One capital letter alone is a capital, not all capitals.
        assertEquals("Bonjour", TextRules.caseLike("bonjour", "B"));
        // Names and brands keep theirs.
        assertEquals("iPhone", TextRules.caseLike("iPhone", "IPH"));
        assertEquals("bonjour", TextRules.caseLike("bonjour", null));
    }

    @Test
    public void wordsBeforeTheCursor() {
        assertArrayEquals(words("", "^"), TextRules.contextWords(""));
        assertArrayEquals(words("^", "je"), TextRules.contextWords("Je "));
        assertArrayEquals(words("je", "suis"), TextRules.contextWords("Je suis "));
        assertArrayEquals(words("vais", "bien"), TextRules.contextWords("Je vais bien"));
        // Only the sentence the cursor is in.
        assertArrayEquals(words("", "^"), TextRules.contextWords("Je suis là. "));
        assertArrayEquals(words("^", "et"), TextRules.contextWords("Je suis là.\nEt "));
        // Apostrophes and hyphens are part of a word.
        assertArrayEquals(words("aujourd'hui", "peut-être"), TextRules.contextWords("aujourd'hui, peut-être "));
    }

    @Test
    public void aWordPutInAfterAnother() {
        assertEquals("bien", TextRules.nextWord("", "bien"));
        assertEquals("bien", TextRules.nextWord("Je vais ", "bien"));
        assertEquals(" bien", TextRules.nextWord("Je vais", "bien"));
        assertEquals(" bien", TextRules.nextWord("Je vais,", "bien"));
        // Right after an opening mark.
        for (String before : words("(", "«", "“", "l'", "peut-", "\n")) {
            assertEquals(before, "bien", TextRules.nextWord(before, "bien"));
        }
    }

    @Test
    public void aDictationThatContinuesASentence() {
        Set<String> none = Collections.emptySet();
        assertEquals("how are you", TextRules.continueSentence("Hello ", "How are you", () -> none));
        // I, abbreviations and brands keep their capital.
        for (String s : words("I am here", "I’ll come", "PDF files", "iPhone")) {
            assertEquals(s, TextRules.continueSentence("Hello ", s, () -> none));
        }
        // So do your dictionary's words, of one word or more.
        Set<String> mine = Collections.singleton(Dictionary.key("New York"));
        assertEquals("New York is big", TextRules.continueSentence("I think ", "New York is big", () -> mine));
        assertEquals("new shoes", TextRules.continueSentence("I want ", "New shoes", () -> mine));
    }
}
