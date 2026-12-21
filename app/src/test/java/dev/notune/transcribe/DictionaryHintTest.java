package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/** The dictionary hint: which of your words a speech model that takes a prompt gets. */
public class DictionaryHintTest {

    private static Dictionary.Word word(String w, String... languages) {
        Dictionary.Word x = new Dictionary.Word();
        x.word = w;
        x.languages.addAll(Arrays.asList(languages));
        return x;
    }

    @Test
    public void yourWordsForTheLanguageNewestFirst() {
        Dictionary.Data d = new Dictionary.Data();
        d.words.add(word("Hilversum"));
        d.words.add(word("Gooiland", "nl"));
        d.words.add(word("Coolblue", "fr", "nl"));
        d.words.add(word("Revolut", "en"));
        d.words.add(word("hilversum"));
        // The newest of two spellings of a word wins; the older one is left out.
        assertEquals(List.of("hilversum", "Coolblue", "Gooiland"), Dictionary.hintWords(d, "nl"));
        assertEquals(List.of("hilversum", "Revolut"), Dictionary.hintWords(d, "en"));
        assertTrue(Dictionary.hintWords(new Dictionary.Data(), "fr").isEmpty());
    }

    @Test
    public void keptShort() {
        Dictionary.Data d = new Dictionary.Data();
        for (int i = 0; i < 100; i++) d.words.add(word("Word" + i));
        List<String> hint = Dictionary.hintWords(d, "fr");
        assertEquals(Dictionary.HINT_WORDS, hint.size());
        assertEquals("Word99", hint.get(0));
        Dictionary.Data longOnes = new Dictionary.Data();
        for (int i = 0; i < 30; i++) longOnes.words.add(word("Supercalifragilistic" + i));
        assertTrue(String.join(", ", Dictionary.hintWords(longOnes, "fr")).length() <= Dictionary.HINT_CHARS);
    }
}
