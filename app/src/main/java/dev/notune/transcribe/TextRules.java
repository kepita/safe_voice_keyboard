package dev.notune.transcribe;

import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The keyboard's rules on text: what a word is, where a sentence starts, and
 * the capitals and the final full stop of what goes in. Plain text in, plain
 * text out: no field and no Android here, so the tests run them as they are.
 */
final class TextRules {
    private TextRules() {}

    /** The word being typed: from a letter, with apostrophes and hyphens inside. */
    static final Pattern TYPED_WORD = Pattern.compile("\\p{L}[\\p{L}'\u2019-]*$");

    /** A word or a number (with @), for the words before the cursor. */
    static final Pattern ANY_WORD = Pattern.compile("[\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*");

    /** The same, or the end of a sentence. */
    static final Pattern WORD_OR_END =
            Pattern.compile("([\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*)|([.!?\u2026\\n])");

    /** The last word, with the spaces around it. */
    static final Pattern LAST_WORD = Pattern.compile("\\s*\\S+\\s*$");

    /** Closing marks that may follow a sentence's end: "Yes." or (see below.) */
    private static final String CLOSING = ")]}\"'”’»";

    /**
     * The two words before the cursor in the same sentence, lower case:
     * {word before, last word}; "^" for the sentence's start ({"", "^"} at
     * the very start, {"^", "word"} after a first word).
     */
    static String[] contextWords(String before) {
        // The sentence starts after its last . ! ? … new line or emoji.
        int from = 0;
        for (int i = before.length(); i > 0; ) {
            int cp = before.codePointBefore(i);
            if (cp == '.' || cp == '!' || cp == '?' || cp == '\u2026' || cp == '\n' || EmojiSpacing.isEmoji(cp)) {
                from = i;
                break;
            }
            i -= Character.charCount(cp);
        }
        Matcher m = ANY_WORD.matcher(before.substring(from));
        String p1 = "^";
        String p2 = "";
        while (m.find()) {
            p2 = p1;
            p1 = LearnedWords.lower(m.group());
        }
        if ("^".equals(p1)) p2 = "";
        return new String[]{p2, p1};
    }

    /**
     * True if text typed after {@code before} starts a sentence: nothing
     * before it, a new line, or . ! ? … (closing quotes and brackets aside).
     */
    static boolean atSentenceStart(String before) {
        String trimmed = before.replaceAll("\\s+$", "");
        if (trimmed.isEmpty() || before.substring(trimmed.length()).indexOf('\n') >= 0) return true;
        // An emoji ends a sentence, like a full stop.
        if (EmojiSpacing.endsWithEmoji(trimmed)) return true;
        int end = trimmed.length();
        while (end > 0 && CLOSING.indexOf(trimmed.charAt(end - 1)) >= 0) end--;
        if (end == 0) return true;
        char mark = trimmed.charAt(end - 1);
        return mark == '.' || mark == '!' || mark == '?' || mark == '…';
    }

    /**
     * Text going in after {@code before}: at a sentence's start (after . ! ?
     * … an emoji, a new line, or at the start) with a capital if the field
     * takes them ({@code capitals}), unless its first word has a capital
     * inside already (iPhone, eBay); otherwise as {@link #continueSentence}.
     */
    static String fitSentence(String before, String text, boolean capitals,
                              Supplier<Set<String>> keep) {
        if (!atSentenceStart(before)) return continueSentence(before, text, keep);
        if (!capitals) return text;
        int start = 0;
        while (start < text.length() && !Character.isLetter(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        if (start >= text.length()) return text;
        int stop = start + Character.charCount(text.codePointAt(start));
        while (stop < text.length() && Character.isLetter(text.codePointAt(stop))) {
            if (Character.isUpperCase(text.codePointAt(stop))) return text;
            stop += Character.charCount(text.codePointAt(stop));
        }
        return capitalizeFirst(text);
    }

    /**
     * The dictation with its first letter in lower case when the text before
     * it ({@code before}) doesn't end a sentence: not empty, no new line after
     * it, and not ending with . ! ? or … (closing quotes and brackets aside).
     * The first word keeps its capital when it is "I" (I'm, I'll…), has
     * another capital (PDF, iPhone), or begins one of {@code keep}'s keys
     * (the user's dictionary words that start with a capital: Coolblue,
     * New York), read only when needed.
     */
    static String continueSentence(String before, String dictation,
                                   Supplier<Set<String>> keep) {
        String trimmed = before.replaceAll("\\s+$", "");
        if (trimmed.isEmpty() || before.substring(trimmed.length()).indexOf('\n') >= 0) return dictation;
        if (EmojiSpacing.endsWithEmoji(trimmed)) return dictation;
        int end = trimmed.length();
        while (end > 0 && CLOSING.indexOf(trimmed.charAt(end - 1)) >= 0) end--;
        if (end == 0) return dictation;
        char mark = trimmed.charAt(end - 1);
        if (mark == '.' || mark == '!' || mark == '?' || mark == '…') return dictation;
        // The first word, after any opening quote or bracket.
        int start = 0;
        while (start < dictation.length() && !Character.isLetter(dictation.codePointAt(start))) {
            start += Character.charCount(dictation.codePointAt(start));
        }
        if (start >= dictation.length()) return dictation;
        int stop = start;
        while (stop < dictation.length() && !Character.isWhitespace(dictation.charAt(stop))) stop++;
        String word = dictation.substring(start, stop);
        int first = word.codePointAt(0);
        if (!Character.isUpperCase(first)) return dictation;
        if (word.equals("I") || word.startsWith("I'") || word.startsWith("I’")) return dictation;
        String rest = word.substring(Character.charCount(first));
        for (int i = 0; i < rest.length(); i++) {
            if (Character.isUpperCase(rest.charAt(i))) return dictation;
        }
        // A dictionary word, of one word or more ("Coolblue", "New York").
        String wordKey = Dictionary.key(word);
        String textKey = Dictionary.key(dictation.substring(start, Math.min(dictation.length(), start + 80)));
        for (String k : keep.get()) {
            if (k.startsWith(wordKey) && textKey.startsWith(k)) return dictation;
        }
        return dictation.substring(0, start)
                + new String(Character.toChars(Character.toLowerCase(first)))
                + dictation.substring(start + Character.charCount(first));
    }

    /** The first letter (after any opening quote or bracket) in capitals. */
    static String capitalizeFirst(String text) {
        int start = 0;
        while (start < text.length() && !Character.isLetter(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        if (start >= text.length()) return text;
        int first = text.codePointAt(start);
        return text.substring(0, start) + new String(Character.toChars(Character.toTitleCase(first)))
                + text.substring(start + Character.charCount(first));
    }

    /** The word with its first letter in capitals (bonjour → Bonjour). */
    static String upperFirst(String word) {
        if (word.isEmpty() || !Character.isLowerCase(word.codePointAt(0))) return word;
        return capitalizeFirst(word);
    }

    /** The suggestion written the way the word was typed: Bonj → Bonjour, BONJ → BONJOUR; names keep theirs. */
    static String caseLike(String word, String typed) {
        if (typed == null || typed.isEmpty() || word.isEmpty()) return word;
        for (int i = 0; i < word.length(); i++) {
            if (Character.isUpperCase(word.charAt(i))) return word;
        }
        boolean allCaps = typed.length() >= 2;
        for (int i = 0; i < typed.length() && allCaps; i++) {
            char c = typed.charAt(i);
            if (Character.isLetter(c) && !Character.isUpperCase(c)) allCaps = false;
        }
        if (allCaps) return word.toUpperCase(Locale.ROOT);
        if (Character.isUpperCase(typed.charAt(0))) {
            return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
        }
        return word;
    }

    /**
     * A word to put in after {@code before}: apart from what is there, with a
     * space unless there is one, or an opening mark (a quote, a bracket).
     */
    static String nextWord(String before, String word) {
        if (before.isEmpty()) return word;
        char last = before.charAt(before.length() - 1);
        return Character.isWhitespace(last) || "([{\"'«“‘-/".indexOf(last) >= 0 ? word : " " + word;
    }

    /** "Hello world." → "Hello world"; an ellipsis, "?" or "!" stays. */
    static String dropFinalFullStop(String text) {
        String t = text.replaceAll("\\s+$", "");
        if (t.endsWith(".") && !t.endsWith("..")) return t.substring(0, t.length() - 1);
        return text;
    }
}
