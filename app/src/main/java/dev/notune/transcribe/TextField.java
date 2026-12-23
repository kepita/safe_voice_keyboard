package dev.notune.transcribe;

import android.util.Log;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.inputmethod.CorrectionInfo;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

/**
 * The text field the keyboard is in: all it reads there and does to it. The
 * keyboard passes {@link #of(InputConnection)}; the JVM tests have a field of
 * their own. Changes go through {@link FieldEditor}, which keeps them for
 * Undo.
 */
interface TextField extends EditHistory.Field {

    // --- Reading ----------------------------------------------------------------------
    // Also before(n), after(n) and selected(), from EditHistory.Field: null if unreadable.

    /** Up to {@code n} characters before the cursor; "" if there are none, or they can't be read. */
    default String textBefore(int n) {
        CharSequence b = before(n);
        return b == null ? "" : b.toString();
    }

    /** Up to {@code n} characters after the cursor; "" if there are none, or they can't be read. */
    default String textAfter(int n) {
        CharSequence a = after(n);
        return a == null ? "" : a.toString();
    }

    /** Some of the text is selected. */
    default boolean hasSelection() {
        CharSequence s = selected();
        return s != null && s.length() > 0;
    }

    /** The word right before the cursor ("" if none); null with a selection or inside a word. */
    default String wordBeforeCursor() {
        if (hasSelection()) return null;
        CharSequence before = before(48);
        CharSequence after = after(1);
        if (before == null) return null;
        if (after != null && after.length() > 0 && Character.isLetterOrDigit(after.charAt(0))) return null;
        java.util.regex.Matcher m = TextRules.TYPED_WORD.matcher(before);
        return m.find() ? m.group() : "";
    }

    /** The whole text, or null if the field can't tell. */
    CharSequence whole();

    /** What Auto Fix and voice edit work on: the selection, else the whole text ("" if it can't be read). */
    default String selectedOrWhole() {
        CharSequence s = selected();
        if (s == null || s.length() == 0) s = whole();
        return s == null ? "" : s.toString();
    }

    /**
     * Up to {@code nBefore} and {@code nAfter} characters around the
     * position {@code at} in the whole text: {before, after}, or null if
     * the field can't tell.
     */
    String[] around(int at, int nBefore, int nAfter);

    // --- Changing the text ------------------------------------------------------------

    /** Puts {@code text} at the cursor (in place of a selection). False if the field is gone. */
    boolean commit(CharSequence text);

    /** Deletes {@code n} characters before the cursor. */
    void deleteBefore(int n);

    /** Deletes {@code n} characters after the cursor. */
    void deleteAfter(int n);

    /** The Delete key: the selection, or the character before the cursor. */
    void deleteKey();

    /** The Enter key: a new line, or what the app makes of it. */
    void enterKey();

    /** The app's own Paste. False if it has none. */
    boolean paste();

    /** Runs {@code edit} as one change for the app: it hears of it once, at the end. */
    void batch(Runnable edit);

    /**
     * Ends the app's current undo step, so that what the keyboard inserts
     * next (a dictation, a paste, a voice edit) undoes on its own. Android's
     * text fields merge an insertion that starts where the previous one ended
     * into the same undo step, so back-to-back dictations would otherwise
     * undo all at once. A correction report freezes the last step; an empty
     * one highlights nothing. Editors that don't support it ignore it.
     */
    void seal();

    // --- The rest ---------------------------------------------------------------------

    /** Selects from {@code start} to {@code end} in the whole text. */
    void select(int start, int end);

    /** The app's own Select all. False if it has none. */
    boolean selectAll();

    /** The app's own Undo (or Redo): Ctrl+Z, with Shift for Redo. */
    void undoKey(boolean redo);

    /** The field's action: Send, Search, Go… (an {@code EditorInfo.IME_ACTION_…}). */
    void act(int action);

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
            public CharSequence whole() {
                ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
                return et == null ? null : et.text;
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
            public boolean commit(CharSequence text) {
                return ic.commitText(text, 1);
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
            public void deleteKey() {
                press(KeyEvent.KEYCODE_DEL);
            }

            @Override
            public void enterKey() {
                press(KeyEvent.KEYCODE_ENTER);
            }

            private void press(int key) {
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
                ic.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
            }

            @Override
            public boolean paste() {
                return ic.performContextMenuAction(android.R.id.paste);
            }

            @Override
            public void batch(Runnable edit) {
                ic.beginBatchEdit();
                try {
                    edit.run();
                } finally {
                    ic.endBatchEdit();
                }
            }

            @Override
            public void seal() {
                try {
                    ic.commitCorrection(new CorrectionInfo(0, "", ""));
                } catch (RuntimeException e) {
                    Log.w("TextField", "commitCorrection failed", e);
                }
            }

            @Override
            public void select(int start, int end) {
                ic.setSelection(start, end);
            }

            @Override
            public boolean selectAll() {
                return ic.performContextMenuAction(android.R.id.selectAll);
            }

            @Override
            public void undoKey(boolean redo) {
                int meta = KeyEvent.META_CTRL_ON | KeyEvent.META_CTRL_LEFT_ON;
                if (redo) meta |= KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON;
                long now = android.os.SystemClock.uptimeMillis();
                int flags = KeyEvent.FLAG_SOFT_KEYBOARD | KeyEvent.FLAG_KEEP_TOUCH_MODE;
                ic.sendKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, meta,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
                ic.sendKeyEvent(new KeyEvent(now, android.os.SystemClock.uptimeMillis(), KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_Z, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
            }

            @Override
            public void act(int action) {
                ic.performEditorAction(action);
            }

            @Override
            public void replace(String text, int start, int end) {
                CharSequence before = ic.getTextBeforeCursor(EditHistory.MAX_CHARS + 1, 0);
                CharSequence selected = ic.getSelectedText(0);
                CharSequence after = ic.getTextAfterCursor(EditHistory.MAX_CHARS + 1, 0);
                ic.beginBatchEdit();
                if (selected != null && selected.length() > 0) ic.commitText("", 1);
                ic.deleteSurroundingText(before == null ? 0 : before.length(),
                        after == null ? 0 : after.length());
                ic.commitText(text, 1);
                int s = Math.max(0, Math.min(start, text.length()));
                int e = Math.max(s, Math.min(end, text.length()));
                ic.setSelection(s, e);
                ic.endBatchEdit();
            }
        };
    }
}
