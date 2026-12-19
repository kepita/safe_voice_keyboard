package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Emoji spaced like a full stop ({@link EmojiSpacing}). */
public class EmojiSpacingTest {

    /** The field after typing {@code emoji} with the cursor at "|". */
    private static String type(String text, String emoji) {
        return type(text, emoji, true);
    }

    private static String type(String text, String emoji, boolean spaceAfter) {
        int at = text.indexOf('|');
        String before = text.substring(0, at);
        String after = text.substring(at + 1);
        EmojiSpacing.Edit e = EmojiSpacing.place(before, after, emoji, spaceAfter);
        return before.substring(0, before.length() - e.delete) + e.text + "|" + after;
    }

    @Test
    public void aSpaceAfterAndApartFromTheWordBefore() {
        assertEquals("Merci 😀 |", type("Merci|", "😀"));
        assertEquals("Merci 😀 |", type("Merci |", "😀"));
        assertEquals("😀 |", type("|", "😀"));
        assertEquals("Super! 👍 |", type("Super!|", "👍"));
    }

    @Test
    public void twoEmojiGoSideBySide() {
        String one = type("Merci|", "😀");
        String two = type(one, "😀");
        assertEquals("Merci 😀😀 |", two);
        assertEquals("Merci 😀😀❤️ |", type(two, "❤️"));
    }

    @Test
    public void joinedEmojiCountAsOne() {
        // Skin tone, joined family, flag, keycap.
        assertEquals("👍🏽😀 |", type("👍🏽 |", "😀"));
        assertEquals("👨‍👩‍👧😀 |", type("👨‍👩‍👧 |", "😀"));
        assertEquals("🇳🇱😀 |", type("🇳🇱 |", "😀"));
    }

    @Test
    public void noSecondSpaceWhenOneFollows() {
        assertEquals("Merci 😀| à demain", type("Merci| à demain", "😀"));
    }

    @Test
    public void afterAnOpeningBracketOrQuote() {
        assertEquals("(😀 |", type("(|", "😀"));
    }

    @Test
    public void withoutSpaceAfterPunctuation() {
        assertEquals("Merci 😀|", type("Merci|", "😀", false));
        assertEquals("Merci 😀😀|", type("Merci 😀|", "😀", false));
    }

    @Test
    public void emojiEndASentence() {
        assertTrue(EmojiSpacing.endsWithEmoji("Merci 😀 "));
        assertTrue(EmojiSpacing.endsWithEmoji("Bravo ❤️"));
        assertTrue(EmojiSpacing.endsWithEmoji("Top 👍🏽 "));
        assertFalse(EmojiSpacing.endsWithEmoji("Il fait 20°"));
        assertFalse(EmojiSpacing.endsWithEmoji("Apple™ "));
        assertFalse(EmojiSpacing.endsWithEmoji("Merci "));
        assertFalse(EmojiSpacing.endsWithEmoji(""));
        // So a capital comes next, as after a full stop.
        assertTrue(RustInputMethodService.atSentenceStart("Merci 😀 "));
        assertFalse(RustInputMethodService.atSentenceStart("Il fait 20° "));
    }

    @Test
    public void aDictationAfterAnEmojiKeepsItsCapital() {
        assertEquals("Demain on va", RustInputMethodService.continueSentence("Merci 😀 ", "Demain on va",
                java.util.Collections::emptySet));
        assertEquals("demain on va", RustInputMethodService.continueSentence("Merci ", "Demain on va",
                java.util.Collections::emptySet));
    }

    @Test
    public void theNextWordsStartASentenceAfterAnEmoji() {
        String[] c = RustInputMethodService.contextWords("Merci 😀 ");
        assertEquals("^", c[1]);
    }
}
