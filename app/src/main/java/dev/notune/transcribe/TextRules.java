package dev.notune.transcribe;

import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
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

    /**
     * A dictation that takes the place of {@code replaced}, selected text
     * after {@code before}, cased for there: as {@link #fitSentence}, but a
     * first word that is a name keeps its capital inside a sentence (Monday →
     * Tuesday). {@code isName} tells which are; where it doesn't know (null),
     * the word in the place of one with a capital keeps its own.
     */
    static String fitReplaced(String before, String replaced, String text, boolean capitals,
                              Supplier<Set<String>> keep, Function<String, Boolean> isName) {
        String fitted = fitSentence(before, text, capitals, keep);
        if (atSentenceStart(before) || fitted.equals(text)) return fitted;
        Matcher first = ANY_WORD.matcher(text);
        if (!first.find()) return fitted;
        Boolean name = isName.apply(first.group());
        return (name != null ? name : startsLikeName(replaced)) ? text : fitted;
    }

    /**
     * The end of a dictation that takes the place of {@code replaced}, where
     * the text goes on ({@code after}): a full stop only if the text before
     * had an end there too, but then always.
     */
    static String endReplaced(String replaced, String text, String after) {
        if (after.trim().isEmpty()) return text;
        String t = text.trim();
        if (!endsSentence(replaced.trim())) return dropFinalFullStop(t);
        return endsSentence(t) || t.isEmpty() ? t : t + ".";
    }

    private static boolean endsSentence(String text) {
        return !text.isEmpty() && ".!?\u2026".indexOf(text.charAt(text.length() - 1)) >= 0;
    }

    /** A capital, then none in the same word: Monday, not I, PDF or iPhone. */
    private static boolean startsLikeName(String text) {
        Matcher m = ANY_WORD.matcher(text);
        if (!m.find()) return false;
        String word = m.group();
        int rest = Character.charCount(word.codePointAt(0));
        return Character.isUpperCase(word.codePointAt(0)) && rest < word.length()
                && Character.isLowerCase(word.codePointAt(rest))
                && word.substring(rest).equals(word.substring(rest).toLowerCase(Locale.ROOT));
    }

    /**
     * A dictation, apart from the text around it: with a space before it
     * after a word or a mark ({@code before}), and the space after it left
     * out where the text goes on ({@code after}) with a space or a mark of
     * its own. In the place of selected text ({@code replaces}), an opening
     * mark before it keeps it close, as it did the text before.
     */
    static String apart(String before, String text, String after, boolean replaces) {
        String out = text;
        if (!after.isEmpty() && (isBlank(after.charAt(0)) || FOLLOWS.indexOf(after.charAt(0)) >= 0)) {
            out = out.replaceAll("\\s+$", "");
        }
        if (before.isEmpty()) return out;
        char last = before.charAt(before.length() - 1);
        boolean close = isBlank(last) || replaces && OPENING.indexOf(last) >= 0;
        return close ? out : " " + out;
    }

    /**
     * What Delete also takes when it removes selected words between
     * {@code before} and {@code after}, so that no two spaces are left, nor
     * one before a mark: -1 for the space before, 1 for the one after, or 0.
     */
    static int spaceLeftOver(String before, String after) {
        if (after.isEmpty()) return 0;
        boolean spaceBefore = before.endsWith(" ");
        if (after.charAt(0) == ' ' && (before.isEmpty() || isBlank(before.charAt(before.length() - 1)))) return 1;
        boolean mark = FOLLOWS.indexOf(after.charAt(0)) >= 0 || after.charAt(0) != ' ' && isBlank(after.charAt(0));
        return spaceBefore && mark ? -1 : 0;
    }

    /** Marks that follow a word without a space (« ? » has its own narrow one). */
    private static final String FOLLOWS = ".,;:!?\u2026)]}\u00BB\u201D";
    /** Marks a word follows without a space. */
    private static final String OPENING = "([{\"'\u201C\u201E\u2018\u2019\u00AB/-\u2013\u2014@#";

    /** Any space, the ones that don't break included. */
    private static boolean isBlank(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    /**
     * A text to name in a small place: its first and last two words when it
     * is longer than five ("Monday at … the kids"), on one line, and a very
     * long word cut short.
     */
    static String shorten(String text) {
        String[] words = text.trim().split("\\s+");
        for (int i = 0; i < words.length; i++) {
            if (words[i].length() > 24) words[i] = words[i].substring(0, words[i].offsetByCodePoints(0, 11)) + "\u2026";
        }
        if (words.length <= 5) return String.join(" ", words);
        return words[0] + " " + words[1] + " \u2026 " + words[words.length - 2] + " " + words[words.length - 1];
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
