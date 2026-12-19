package dev.notune.transcribe;

/**
 * An emoji typed like a full stop: a space after it, so the next word
 * starts apart (and with a capital, see {@link #endsWithEmoji}), a space
 * before it after a word, and none between two emoji in a row ("Merci 😀"
 * + 😀 → "Merci 😀😀 "). Plain Java, for the JVM tests.
 */
final class EmojiSpacing {
    private EmojiSpacing() {}

    /** What to do at the cursor: delete {@code delete} characters before it, then put in {@code text}. */
    static final class Edit {
        final int delete;
        final String text;

        Edit(int delete, String text) {
            this.delete = delete;
            this.text = text;
        }
    }

    /**
     * Where {@code emoji} goes, after the text {@code before} the cursor and
     * before {@code after} it. {@code spaceAfter}: the "Space after
     * punctuation" setting.
     */
    static Edit place(String before, String after, String emoji, boolean spaceAfter) {
        if (before == null) before = "";
        if (after == null) after = "";
        int delete = 0;
        String lead = "";
        if (!before.isEmpty()) {
            char last = before.charAt(before.length() - 1);
            if (last == ' ' && endsWithEmoji(before.substring(0, before.length() - 1))) {
                // The space after the emoji before: the two go side by side.
                delete = 1;
            } else if (!Character.isWhitespace(last) && !endsWithEmoji(before)
                    && "([{\"'«“‘-/".indexOf(last) < 0) {
                // Right after a word or a mark: apart from it.
                lead = " ";
            }
        }
        boolean spaceFollows = !after.isEmpty() && Character.isWhitespace(after.charAt(0));
        return new Edit(delete, lead + emoji + (spaceAfter && !spaceFollows ? " " : ""));
    }

    /** True if the text, without the spaces at its end, ends with an emoji. */
    static boolean endsWithEmoji(String text) {
        if (text == null) return false;
        int i = text.length();
        while (i > 0 && Character.isWhitespace(text.charAt(i - 1))) i--;
        // Past what joins or changes an emoji: variation selector, joiner,
        // skin tones, keycap, flag tags.
        while (i > 0) {
            int cp = text.codePointBefore(i);
            if (cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D || cp == 0x20E3
                    || (cp >= 0x1F3FB && cp <= 0x1F3FF) || (cp >= 0xE0020 && cp <= 0xE007F)) {
                i -= Character.charCount(cp);
            } else {
                return isEmoji(cp);
            }
        }
        return false;
    }

    /** An emoji's main code point (pictographs, symbols such as ❤ ☺ ⭐, flags), not ° © or ™. */
    static boolean isEmoji(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF)
                || (cp >= 0x2600 && cp <= 0x27BF)
                || (cp >= 0x2B00 && cp <= 0x2BFF)
                || (cp >= 0x2300 && cp <= 0x23FF && cp != 0x2302)
                || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299;
    }
}
