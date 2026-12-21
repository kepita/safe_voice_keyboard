package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** A tapped or selected word, and the other words offered for it. */
public class TouchedWordTest {

    /** The field with the cursor at "|" (and a selection between [ and ]). */
    private static FakeField field(String text) {
        int sel = text.indexOf('[');
        if (sel >= 0) {
            int end = text.indexOf(']');
            FakeField f = new FakeField(text.replace("[", "").replace("]", ""));
            f.select(sel, end - 1);
            return f;
        }
        int at = text.indexOf('|');
        FakeField f = new FakeField(text.replace("|", ""));
        f.moveCursor(at);
        return f;
    }

    private static TouchedWord find(String text, boolean atEnd) {
        FakeField f = field(text);
        CharSequence s = f.selected();
        return TouchedWord.find(f.before(200).toString(), s == null ? null : s.toString(), f.after(64).toString(),
                atEnd);
    }

    @Test
    public void insideAWord() {
        TouchedWord t = find("à la mé|son est belle", false);
        assertNotNull(t);
        assertEquals("méson", t.word);
        assertEquals("mé", t.left);
        assertEquals("son", t.right);
        assertEquals("à la ", t.before);
        assertEquals(" est belle", t.after);
        assertEquals("est", t.next());
    }

    @Test
    public void atAWordsStart() {
        TouchedWord t = find("à la |méson est belle", false);
        assertNotNull(t);
        assertEquals("méson", t.word);
        assertEquals("", t.left);
    }

    @Test
    public void atAWordsEndOnlyWhenAsked() {
        assertNull(find("à la méson| est belle", false));
        TouchedWord t = find("à la méson| est belle", true);
        assertNotNull(t);
        assertEquals("méson", t.word);
        assertEquals("", t.right);
    }

    @Test
    public void aSelectedWord() {
        TouchedWord t = find("on my [whey] home", false);
        assertNotNull(t);
        assertTrue(t.selected);
        assertEquals("whey", t.word);
        assertEquals("home", t.next());
        // Spaces selected with it stay.
        TouchedWord spaced = find("on my[ whey ]home", false);
        assertNotNull(spaced);
        assertEquals("whey", spaced.word);
    }

    @Test
    public void notAWord() {
        assertNull(find("on my [whey home]", false));
        assertNull(find("call 06|12345678", false));
        assertNull(find("jean@gma|il.com", false));
        assertNull(find("ab|c123", false));
        assertNull(find("hello |", true));
        assertNull(find("| hello", false));
    }

    @Test
    public void theNextWordStopsAtASentencesEnd() {
        assertNull(find("je vais à la mai|son. Demain", false).next());
        assertEquals("demain", find("je vais à la mai|son, demain", false).next());
    }

    @Test
    public void replaceTheWholeWord() {
        FakeField f = field("à la mé|son est belle");
        TouchedWord t = TouchedWord.find(f.before(200).toString(), null, f.after(64).toString(), false);
        assertTrue(t.stillAt(f, true));
        t.replace(f, "maison");
        assertEquals("à la maison est belle", f.text());
        assertEquals("à la maison".length(), f.cursor());
        FakeField s = field("on my [whey] home");
        TouchedWord ts = TouchedWord.find(s.before(200).toString(), s.selected().toString(),
                s.after(64).toString(), false);
        ts.replace(s, "way");
        assertEquals("on my way home", s.text());
    }

    @Test
    public void stillAtNoticesAMovedCursor() {
        FakeField f = field("à la mé|son est belle");
        TouchedWord t = TouchedWord.find(f.before(200).toString(), null, f.after(64).toString(), false);
        f.moveCursor(f.text().length());
        assertFalse(t.stillAt(f, true));
    }

    // --- The words offered ---------------------------------------------------------------

    private static List<String> offered(String language, String text) {
        TouchedWord t = find(text, true);
        assertNotNull(text, t);
        String[] c = RustInputMethodService.contextWords(t.before);
        List<String> out = new ArrayList<>();
        for (WordSuggest.Suggestion s : TestData.words(language).touched(c[0], c[1], t.word, t.next(),
                "en".equals(language) ? KeyLayout.QWERTY : KeyLayout.AZERTY, 6, Collections.emptyList(), null, Collections.emptySet())) {
            out.add(s.word);
        }
        return out;
    }

    @Test
    public void aMisheardWordGetsTheRightOneFirst() {
        assertEquals("maison", offered("fr", "je rentre à la mé|son ce soir").get(0));
        assertEquals("way", offered("en", "I'm on my wh|ey home").get(0));
        assertEquals("voit", offered("fr", "on se vo|ie demain").get(0));
    }

    @Test
    public void aRightWordStillGetsOthersButNeverItself() {
        List<String> words = offered("en", "see y|ou tomorrow");
        assertFalse(words.isEmpty());
        assertFalse(words.contains("you"));
        // Sounding or spelled like it, not just any word.
        assertTrue(words.toString(), words.contains("your") || words.contains("yo") || words.contains("u"));
    }

    @Test
    public void otherFormsOfTheWordAreOffered() {
        // Tapped in the middle of a dictated word: its other forms, never itself.
        List<String> words = offered("en", "It's gotta be a swi|tch");
        assertFalse(words.contains("switch"));
        assertTrue(words.toString(), words.contains("switched") || words.contains("switches"));
    }

    @Test
    public void theWordAfterHelps() {
        // "their" before "house" ("the" fits too).
        assertTrue(offered("en", "I went to th|ere house").subList(0, 3).contains("their"));
    }

    @Test
    public void myWordsThatSoundAlikeAreOffered() {
        TouchedWord t = find("I live in Hill|versum", true);
        String[] c = RustInputMethodService.contextWords(t.before);
        List<String> out = new ArrayList<>();
        for (WordSuggest.Suggestion s : TestData.words("en").touched(c[0], c[1], t.word, t.next(), KeyLayout.QWERTY, 6,
                Collections.singletonList("Hilversum"), null, Collections.emptySet())) {
            out.add(s.word);
        }
        assertEquals("Hilversum", out.get(0));
    }
}
