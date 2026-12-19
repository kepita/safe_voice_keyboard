package dev.notune.transcribe;

import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

/**
 * The few things the typing helpers ({@link TypingFix}, {@link SpaceFix})
 * do with the text field, so the JVM tests can give them a field of their
 * own. The keyboard passes {@link #of(InputConnection)}.
 */
interface TextField {
    /** Up to {@code n} characters before the cursor (null if unreadable). */
    CharSequence before(int n);

    /** Up to {@code n} characters after the cursor (null if unreadable). */
    CharSequence after(int n);

    /** The selected text (null or empty when none). */
    CharSequence selected();

    /**
     * Up to {@code nBefore} and {@code nAfter} characters around the
     * position {@code at} in the whole text: {before, after}, or null if
     * the field can't tell.
     */
    String[] around(int at, int nBefore, int nAfter);

    /** Deletes {@code n} characters before the cursor. */
    void deleteBefore(int n);

    /** Deletes {@code n} characters after the cursor. */
    void deleteAfter(int n);

    /** Puts {@code text} at the cursor (in place of a selection). */
    void commit(CharSequence text);

    static TextField of(InputConnection ic) {
        return new TextField() {
            @Override
            public CharSequence before(int n) {
                return ic.getTextBeforeCursor(n, 0);
            }

            @Override
            public CharSequence after(int n) {
                return ic.getTextAfterCursor(n, 0);
            }

            @Override
            public CharSequence selected() {
                return ic.getSelectedText(0);
            }

            @Override
            public String[] around(int at, int nBefore, int nAfter) {
                ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                int i = et == null || et.text == null ? -1 : at - et.startOffset;
                if (i < 0 || i > et.text.length()) return null;
                return new String[]{
                        et.text.subSequence(Math.max(0, i - nBefore), i).toString(),
                        et.text.subSequence(i, Math.min(et.text.length(), i + nAfter)).toString()};
            }

            @Override
            public void deleteBefore(int n) {
                ic.deleteSurroundingText(n, 0);
            }

            @Override
            public void deleteAfter(int n) {
                ic.deleteSurroundingText(0, n);
            }

            @Override
            public void commit(CharSequence text) {
                ic.commitText(text, 1);
            }
        };
    }
}
