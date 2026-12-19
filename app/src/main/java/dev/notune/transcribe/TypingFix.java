package dev.notune.transcribe;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Add a fixed word": follows the field's dictated text, and the dictated
 * letters being replaced by typed ones, to find the word a fix made and how
 * it was heard. The keyboard tells it each edit (a dictation, a delete, a
 * letter, a pick) and asks it for the finished word when the word ends (a
 * space, a mark, Send, the cursor moving away).
 *
 * <p>Kept in memory only, never stored or counted. Plain Java, so the JVM
 * tests drive it with a field of their own ({@link TextField}).
 */
final class TypingFix {
    /** A selection change this long after the last key was the user moving the cursor. */
    static final long KEY_QUIET_MS = 500;
    /** How much dictated text of the field is kept to recognise a fix. */
    static final int DICTATED_MAX = 4000;

    /** The word that ends right before the cursor. */
    static final Pattern WORD_END = Pattern.compile("[\\p{L}\\p{N}'’-]+$");
    /** The word that starts right after the cursor. */
    static final Pattern WORD_START = Pattern.compile("^[\\p{L}\\p{N}'’-]+");

    /** A finished fix: the word, how it was heard, and the text before the cursor when it ended. */
    static final class Finished {
        final String word;
        final String heard;
        /** The word's part before the place of the fix. */
        final String start;
        final String before;

        Finished(String word, String heard, String start, String before) {
            this.word = word;
            this.heard = heard;
            this.start = start;
            this.before = before;
        }

        /** Typed with a capital inside a sentence: a name, even if it is a common word (Marc, Rose). */
        boolean nameLike() {
            if (!Character.isUpperCase(word.codePointAt(0))) return false;
            return !before.endsWith(start)
                    || !RustInputMethodService.atSentenceStart(before.substring(0, before.length() - start.length()));
        }
    }

    private final StringBuilder dictated = new StringBuilder();
    private final StringBuilder removed = new StringBuilder();
    private final StringBuilder typed = new StringBuilder();
    private long lastEdit;
    /**
     * The text around the cursor right after the fix's last edit, so the
     * word can still be read after the cursor moved or the app emptied the
     * field (its own Send button). Null until an edit's selection update.
     */
    private String snapBefore;
    private String snapAfter;
    /**
     * The letters typed one by one since the last word ended (any text,
     * dictated or not): the word just typed, for the offer of a new word.
     */
    private final StringBuilder run = new StringBuilder();
    private String ended = "";

    /** Another field: its dictations are its own. */
    void clearField() {
        dictated.setLength(0);
        run.setLength(0);
        reset();
    }

    /** Text the voice put in the field. */
    void noteDictation(String text) {
        run.setLength(0);
        dictated.append(text);
        if (dictated.length() > DICTATED_MAX) dictated.delete(0, dictated.length() - DICTATED_MAX);
        reset();
    }

    String dictated() {
        return dictated.toString();
    }

    void reset() {
        removed.setLength(0);
        typed.setLength(0);
        snapBefore = null;
        snapAfter = null;
    }

    /** A fix is under way: dictated text was removed (and maybe letters typed). */
    boolean pending() {
        return removed.length() > 0;
    }

    /** True when the last edit of the fix was longer ago than a key press. */
    boolean quiet(long now) {
        return now - lastEdit > KEY_QUIET_MS;
    }

    /** Keeps the text around the cursor as it is right after the fix's last edit. */
    void snapshot(TextField field) {
        CharSequence b = field.before(200);
        CharSequence a = field.after(64);
        snapBefore = b == null ? "" : b.toString();
        snapAfter = a == null ? "" : a.toString();
    }

    /** True if this text, with at least one letter, was dictated into the field. */
    boolean isDictated(String text) {
        return dictated.length() > 0 && text.matches("(?s).*\\p{L}.*")
                && dictated.toString().toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
    }

    /** Dictated text about to be replaced (a selection, a deleted word): the fix starts here. */
    void startOver(String text) {
        reset();
        if (isDictated(text)) removed.append(text);
    }

    /**
     * As above, for a word deleted with a hold of the Delete key: an edit
     * of its own, so the selection change it causes doesn't end the fix.
     */
    void startOver(String text, long now) {
        lastEdit = now;
        run.setLength(0);
        startOver(text);
    }

    /** A character (or a selection) is about to be deleted: dictated letters go to the fix, typed ones come off it. */
    void beforeDelete(TextField field, long now) {
        lastEdit = now;
        CharSequence selected = field.selected();
        if (selected != null && selected.length() > 0) {
            run.setLength(0);
        } else if (run.length() > 0) {
            run.setLength(run.length() - 1);
        }
        if (dictated.length() == 0) return;
        if (selected != null && selected.length() > 0) {
            startOver(selected.toString());
            return;
        }
        if (typed.length() > 0) {
            typed.setLength(typed.length() - 1);
            return;
        }
        CharSequence before = field.before(1);
        if (before == null || before.length() == 0) return;
        String candidate = before + removed.toString();
        if (removed.length() == 0 ? isDictated(candidate)
                : dictated.toString().toLowerCase(Locale.ROOT).contains(candidate.toLowerCase(Locale.ROOT))) {
            removed.insert(0, before);
        } else {
            reset();
        }
    }

    /** True for a key that adds to the word: a letter, a digit, an apostrophe or a hyphen. */
    static boolean isWordKey(String text) {
        int cp = text.isEmpty() ? 0 : text.codePointAt(0);
        return text.codePointCount(0, text.length()) == 1
                && (Character.isLetterOrDigit(cp) || cp == '\'' || cp == '\u2019' || cp == '-');
    }

    /**
     * A key is about to be typed. A letter adds to the fix; anything else
     * (space, mark, emoji, phrase) ends the word: then this returns true and
     * the keyboard finishes the word ({@link #finish}, split).
     */
    boolean beforeType(TextField field, String text, long now) {
        if (!isWordKey(text)) {
            if (" ".equals(text) && typed.length() == 0 && removed.length() > 0
                    && Character.isWhitespace(removed.charAt(0))) {
                // The space before a word deleted with it ("at| Philips"): it
                // comes back before the new word, which isn't typed yet.
                lastEdit = now;
                typed.append(text);
                return false;
            }
            ended = run.toString();
            run.setLength(0);
            return true;
        }
        lastEdit = now;
        CharSequence selected = field.selected();
        if (selected != null && selected.length() > 0) run.setLength(0);
        run.append(text);
        if (dictated.length() == 0) return false;
        if (selected != null && selected.length() > 0) startOver(selected.toString());
        if (removed.length() > 0) typed.append(text);
        return false;
    }

    /**
     * The letters typed one by one right before the space or mark that
     * {@link #beforeType} just said ends the word ("" if none, or if the word
     * was changed some other way since); asked once.
     */
    String takeTypedWord() {
        String w = ended;
        ended = "";
        return w;
    }

    /** A mark typed its own way ends the word: the letters typed for it, as {@link #takeTypedWord}. */
    String endTypedWord() {
        String w = run.toString();
        run.setLength(0);
        ended = "";
        return w;
    }

    /** The cursor moved away (a tap, a selection): what follows is another word. */
    void moved() {
        run.setLength(0);
    }

    /**
     * The typed letters ({@code typedWord} before the cursor) are about to
     * become {@code word} (a suggestion picked, or the space bar's fix): the
     * fix records the word's letters instead, so the offer sees the
     * finished word.
     */
    void prepareForPick(String typedWord, String word, long now) {
        // A word from the list (or your words) isn't a new word to offer.
        run.setLength(0);
        if (!pending()) return;
        String letters = typed.toString();
        int keep = typedWord.length() - letters.length();
        if (keep < 0 || !typedWord.endsWith(letters)) {
            reset();
            return;
        }
        if (word.length() < keep
                || !WordSuggest.norm(word.substring(0, keep)).equals(WordSuggest.norm(typedWord.substring(0, keep)))) {
            // The word changes letters before the fix too (mé|son deleted,
            // "maison" picked): they were dictated, so the fix takes them in.
            String kept = typedWord.substring(0, keep);
            if (!dictated.toString().toLowerCase(Locale.ROOT)
                    .contains((kept + removed).toLowerCase(Locale.ROOT))) {
                reset();
                return;
            }
            removed.insert(0, kept);
            keep = 0;
        }
        typed.setLength(0);
        typed.append(word.substring(keep));
        lastEdit = now;
    }

    /**
     * The word typed over dictated text is finished: the fixed word, or
     * null. {@code at} is where the fix was made when the cursor has moved
     * away since, else -1; {@code split} when a space or a mark typed at the
     * cursor ends the word: the text after the cursor is then a word of its
     * own ("shed|make" → "shared make" is the fix "shared", not
     * "sharedmake"). The fix is over either way.
     */
    Finished finish(TextField field, int at, boolean split) {
        if (removed.length() == 0) {
            reset();
            return null;
        }
        String typedText = typed.toString();
        String heard = removed.toString();
        String sb = snapBefore;
        String sa = snapAfter;
        reset();
        String before = "";
        String after = "";
        if (at < 0) {
            CharSequence b = field.before(200);
            CharSequence a = field.after(64);
            before = b == null ? "" : b.toString();
            after = a == null || split ? "" : a.toString();
        } else if (sb != null) {
            // The cursor moved, or the field was emptied: the text as the fix left it.
            before = sb;
            after = sa;
        } else {
            String[] around = field.around(at, 200, 64);
            if (around != null) {
                before = around[0];
                after = around[1];
            }
        }
        String[] fixed = fixedWord(before, after, typedText, heard, dictated.toString());
        if (fixed == null) return null;
        return new Finished(fixed[0], fixed[1], fixed[2], before);
    }

    /**
     * The fixed word and how it was heard, from the text around the place
     * of the fix ({@code before} and {@code after} it), what was typed there
     * and the dictated text removed there. Only part of a word retyped or
     * deleted ("Gooi|lande" → "Gooiland", "Revolute" → "Revolut") is about
     * the whole word, and how the whole word was heard. A fix made only by
     * deleting counts when the whole heard word was dictated as a word of
     * its own, so a deleted "um" doesn't join the word next to it. Returns
     * {word, heard, the word's part before the place of the fix} or null.
     */
    static String[] fixedWord(String before, String after, String typed, String heard,
                              String dictated) {
        if (heard.isEmpty()) return null;
        String prefix = "";
        String suffix = "";
        if (before.endsWith(typed) && !Character.isWhitespace(heard.charAt(0))) {
            Matcher m = WORD_END.matcher(before);
            if (m.find() && m.group().length() > typed.length()) {
                prefix = m.group().substring(0, m.group().length() - typed.length());
            }
        }
        if (!Character.isWhitespace(heard.charAt(heard.length() - 1))
                && (typed.isEmpty() || !Character.isWhitespace(typed.charAt(typed.length() - 1)))) {
            Matcher m = WORD_START.matcher(after);
            if (m.find()) suffix = m.group();
        }
        String word = (prefix + typed.trim() + suffix).trim();
        String heardWord = prefix + heard + suffix;
        if (word.isEmpty()) return null;
        if (typed.isEmpty()) {
            if (heard.matches("(?s).*\\s.*") || prefix.isEmpty() && suffix.isEmpty()) return null;
            Pattern whole = Pattern.compile(
                    "(?<![\\p{L}\\p{N}])" + Pattern.quote(heardWord) + "(?![\\p{L}\\p{N}])",
                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            if (!whole.matcher(dictated).find()) return null;
        }
        return new String[]{word, heardWord, prefix + typed};
    }
}
