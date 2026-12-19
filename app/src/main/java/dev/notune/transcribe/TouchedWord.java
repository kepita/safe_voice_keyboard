package dev.notune.transcribe;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The word the cursor is on after a tap (inside it, at its start, or at its
 * end) or a selected word: the suggestion keys then offer other words for
 * it, and a tap on one replaces the whole word. Plain Java, for the JVM
 * tests.
 */
final class TouchedWord {
    /** The word's letters before the cursor ("" for a selection or at its start). */
    final String left;
    /** The word's letters after the cursor ("" for a selection or at its end). */
    final String right;
    /** The word: left + right, or the selection. */
    final String word;
    final boolean selected;
    /** The text before the word, and after it. */
    final String before;
    final String after;

    private static final Pattern END = Pattern.compile("\\p{L}[\\p{L}'\u2019-]*$");
    private static final Pattern START = Pattern.compile("^[\\p{L}'\u2019-]*");
    private static final Pattern WHOLE = Pattern.compile("\\p{L}[\\p{L}'\u2019-]*");
    /** The first word after the touched one, in the same sentence. */
    private static final Pattern NEXT = Pattern.compile("^[\\s,;:\"'«»“”()-]*(\\p{L}[\\p{L}'\u2019-]*)");

    private TouchedWord(String left, String right, String word, boolean selected, String before, String after) {
        this.left = left;
        this.right = right;
        this.word = word;
        this.selected = selected;
        this.before = before;
        this.after = after;
    }

    /**
     * The touched word, from the text {@code before} and {@code after} the
     * cursor and the {@code selected} text; null when the cursor isn't on a
     * word or the selection isn't one word. {@code atEnd}: a cursor right
     * after a word counts too (not while a word is being typed or corrected
     * there).
     */
    static TouchedWord find(String before, String selected, String after, boolean atEnd) {
        if (before == null) before = "";
        if (after == null) after = "";
        if (selected != null && !selected.isEmpty()) {
            String s = selected.trim();
            if (!WHOLE.matcher(s).matches()) return null;
            // Spaces selected around the word stay as they are.
            int lead = selected.indexOf(s);
            return new TouchedWord("", "", s, true, before + selected.substring(0, lead),
                    selected.substring(lead + s.length()) + after);
        }
        Matcher l = END.matcher(before);
        String left = l.find() ? l.group() : "";
        Matcher r = START.matcher(after);
        String right = r.find() ? r.group() : "";
        if (left.isEmpty()) {
            // At a word's start: the word must start with a letter.
            Matcher whole = WHOLE.matcher(right);
            if (right.isEmpty() || !whole.lookingAt()) return null;
            right = whole.group();
        }
        if (right.isEmpty() && !atEnd) return null;
        // Part of a longer run of letters and digits (a code, an address): not a word.
        String rest = after.substring(right.length());
        String head = before.substring(0, before.length() - left.length());
        if (!rest.isEmpty() && (Character.isLetterOrDigit(rest.charAt(0)) || rest.charAt(0) == '@')) return null;
        if (!head.isEmpty() && (Character.isDigit(head.charAt(head.length() - 1)) || head.endsWith("@"))) return null;
        return new TouchedWord(left, right, left + right, false, head, rest);
    }

    /** The word after this one in the same sentence, or null. */
    String next() {
        Matcher m = NEXT.matcher(after);
        return m.find() ? m.group(1) : null;
    }

    /** Puts {@code replacement} in the word's place; the cursor ends up after it. */
    void replace(TextField field, String replacement) {
        if (selected) {
            CharSequence sel = field.selected();
            if (sel != null && sel.length() > 0 && !sel.toString().trim().equals(word)) return;
            String s = sel == null ? word : sel.toString();
            int lead = s.indexOf(word);
            field.commit(s.substring(0, Math.max(0, lead)) + replacement
                    + (lead < 0 ? "" : s.substring(lead + word.length())));
            return;
        }
        field.deleteBefore(left.length());
        field.deleteAfter(right.length());
        field.commit(replacement);
    }

    /** True if the field still shows this word around the cursor (the keys may be a moment behind). */
    boolean stillAt(TextField field, boolean atEnd) {
        CharSequence b = field.before(before.length() + left.length() + 1);
        CharSequence s = field.selected();
        CharSequence a = field.after(right.length() + 1);
        TouchedWord now = find(b == null ? "" : b.toString(), s == null ? null : s.toString(),
                a == null ? "" : a.toString(), atEnd);
        return now != null && now.word.equals(word) && now.left.equals(left) && now.selected == selected;
    }
}
