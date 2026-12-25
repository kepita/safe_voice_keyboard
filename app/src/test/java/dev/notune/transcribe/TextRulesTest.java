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

    // --- In the place of selected words ------------------------------------------------

    private static String replaced(String language, String before, String selected, String said) {
        WordSuggest list = language == null ? null : TestData.words(language);
        return TextRules.fitReplaced(before, selected, said, true, Collections::emptySet,
                w -> list == null ? null : list.isName(w));
    }

    @Test
    public void namesKeepTheirCapitalInThePlaceOfWords() {
        assertEquals("Tuesday", replaced("en", "We arrive on ", "Monday", "Tuesday"));
        // The word list knows which are names, whatever they replace.
        assertEquals("tomorrow", replaced("en", "We arrive ", "Monday", "Tomorrow"));
        assertEquals("London", replaced("en", "We go to ", "the sea", "London"));
        assertEquals("around noon", replaced("en", "We arrive ", "Monday at six", "Around noon"));
        assertEquals("mardi", replaced("fr", "On arrive ", "lundi", "Mardi"));
        // A word it doesn't have: as the one before it.
        assertEquals("Zorblax", replaced("en", "I saw ", "Anna", "Zorblax"));
        assertEquals("zorblax", replaced("en", "I saw ", "her", "Zorblax"));
    }

    @Test
    public void withoutAWordListAsTheWordBefore() {
        assertEquals("Dienstag", replaced(null, "Wir kommen am ", "Montag", "Dienstag"));
        assertEquals("bald", replaced(null, "Wir kommen ", "morgen", "Bald"));
        // I and abbreviations say nothing about the next word.
        assertEquals("we", replaced(null, "Then ", "I", "We"));
        assertEquals("the document", replaced(null, "Open ", "PDF", "The document"));
    }

    @Test
    public void aSentencesStartHasItsCapital() {
        assertEquals("Tomorrow", replaced("en", "", "Monday", "tomorrow"));
        assertEquals("Tomorrow", replaced("en", "Good. ", "monday", "tomorrow"));
    }

    @Test
    public void apartFromTheTextAround() {
        // In the place of a word: no second space, none before a mark.
        assertEquals("Tuesday", TextRules.apart(" ", "Tuesday ", " ", true));
        assertEquals("parents", TextRules.apart(" ", "parents ", ".", true));
        assertEquals("enfants", TextRules.apart(" ", "enfants ", "\u202F", true));
        // At the end of the text the space stays, ready for the next words.
        assertEquals("Tuesday ", TextRules.apart(" ", "Tuesday ", "", true));
        // Before a word, a space is needed.
        assertEquals("Tuesday ", TextRules.apart(" ", "Tuesday ", "a", true));
        // As close to a quote or a bracket as the word it replaces.
        assertEquals("Tuesday", TextRules.apart("(", "Tuesday ", ")", true));
        // Nothing replaced: apart from the word before, as ever.
        assertEquals(" Weather ", TextRules.apart("r", "Weather ", "", false));
        assertEquals(" and", TextRules.apart("o", "and ", " ", false));
        assertEquals("Hello ", TextRules.apart("", "Hello ", "", false));
        assertEquals("Hello ", TextRules.apart("\n", "Hello ", "", false));
    }

    @Test
    public void theEndOfWhatTakesTheirPlace() {
        assertEquals("around noon", TextRules.endReplaced("Monday at six", "around noon. ", " with"));
        assertEquals("really?", TextRules.endReplaced("six", "really? ", " with"));
        // A whole sentence, with its full stop: so has the new one.
        assertEquals("We come by car.", TextRules.endReplaced("We take the train.", "We come by car ", " Can"));
        assertEquals("Do we?", TextRules.endReplaced("We do.", "Do we?", " Can"));
        // At the end of the text: as any dictation.
        assertEquals("by car ", TextRules.endReplaced("by train.", "by car ", " "));
    }

    @Test
    public void theSpaceLeftOverByADelete() {
        assertEquals(1, TextRules.spaceLeftOver(" ", " "));
        assertEquals(1, TextRules.spaceLeftOver("", " "));
        assertEquals(1, TextRules.spaceLeftOver("\n", " "));
        assertEquals(-1, TextRules.spaceLeftOver(" ", "."));
        assertEquals(-1, TextRules.spaceLeftOver(" ", "\u202F"));
        // At the end of the text, inside a word, or in brackets: nothing.
        assertEquals(0, TextRules.spaceLeftOver(" ", ""));
        assertEquals(0, TextRules.spaceLeftOver("a", "b"));
        assertEquals(0, TextRules.spaceLeftOver("a", " "));
        assertEquals(0, TextRules.spaceLeftOver("(", ")"));
    }

    @Test
    public void aTextInAFewWords() {
        assertEquals("Monday", TextRules.shorten("Monday"));
        assertEquals("Monday at six with them", TextRules.shorten(" Monday at\nsix with them "));
        assertEquals("Monday at … the kids", TextRules.shorten("Monday at six with all the kids"));
        assertEquals("see https://exa…", TextRules.shorten("see https://example.org/a/long/address"));
    }
}
