package dev.notune.transcribe;

import android.view.inputmethod.InputConnection;

import java.util.ArrayDeque;

/**
 * The keyboard's own Undo and Redo. Apps differ: many merge everything into
 * one undo step, some keep no redo, some have no undo at all, so sending
 * them Ctrl+Z gave a different result in each (often the whole text gone).
 * Every change the keyboard makes is a step here instead: a dictation, a
 * word typed in one go, a hold of delete, a Fix or voice edit, a paste.
 * Undo and Redo walk through them while the field is as the keyboard left
 * it; once the text was changed some other way (the app, the user's other
 * keyboard, a sent message), the history starts over and the app's own
 * undo takes over. Memory only: never saved, never in the metrics.
 */
final class EditHistory {

    /** What a change is, to group the ones made in one go. */
    enum Kind {
        /** Letters, marks, emoji typed one after another. */
        TYPING,
        /** The first letter of a word (after a space): starts the word's own step. */
        WORD,
        /** Letters deleted one at a time. */
        DELETE,
        /** One hold of the delete key (word after word). */
        HOLD,
        /** A step of its own: a dictation, a paste, a reply, a Fix, a new line. */
        STEP
    }

    /** The field as the history sees it: its text and selection. */
    interface Field {
        /** Up to {@code n} characters before the cursor (null if unreadable). */
        CharSequence before(int n);

        CharSequence selected();

        CharSequence after(int n);

        /** Puts {@code text} in place of the whole text, selecting start..end. */
        void replace(String text, int start, int end);
    }

    static final class State {
        final String text;
        final int start;
        final int end;

        State(String text, int start, int end) {
            this.text = text;
            this.start = start;
            this.end = end;
        }
    }

    /** Longer fields aren't read whole: the app's own undo only. */
    static final int MAX_CHARS = 20000;
    static final int MAX_STEPS = 50;
    /** Typing or deleting letters this soon after the last one stays in the same step. */
    static final long GROUP_MS = 2000;
    /** Steps of one delete hold come this close together. */
    static final long HOLD_MS = 2500;

    private final ArrayDeque<State> undo = new ArrayDeque<>();
    private final ArrayDeque<State> redo = new ArrayDeque<>();
    /** The field as the keyboard's last change (or Undo, or Redo) left it. */
    private State last;
    private Kind lastKind;
    private long lastAt;

    /** The whole field, or null when it can't be read or is too long. */
    static State read(Field f) {
        CharSequence before = f.before(MAX_CHARS + 1);
        CharSequence selected = f.selected();
        CharSequence after = f.after(MAX_CHARS + 1);
        if (before == null || after == null) return null;
        String sel = selected == null ? "" : selected.toString();
        if (before.length() + sel.length() + after.length() > MAX_CHARS) return null;
        String b = before.toString();
        return new State(b + sel + after, b.length(), b.length() + sel.length());
    }

    /** Before the keyboard changes the field. */
    void before(Field f, Kind kind, long now) {
        State state = read(f);
        if (state == null) {
            clear();
            return;
        }
        if (last == null || !state.text.equals(last.text)) {
            // Changed some other way (or a first change): start over.
            undo.clear();
            redo.clear();
        }
        boolean sameKind = kind == lastKind
                || (kind == Kind.TYPING && lastKind == Kind.WORD);
        boolean merge = last != null && state.text.equals(last.text) && !undo.isEmpty()
                && sameKind && kind != Kind.STEP && kind != Kind.WORD
                && now - lastAt < (kind == Kind.HOLD ? HOLD_MS : GROUP_MS);
        if (!merge) {
            undo.push(state);
            while (undo.size() > MAX_STEPS) undo.removeLast();
        }
        redo.clear();
    }

    /** After the keyboard changed the field: what it is now. */
    void after(Field f, Kind kind, long now) {
        last = read(f);
        lastKind = kind;
        lastAt = now;
        if (last == null) clear();
    }

    /** One step back, if the field is as the keyboard left it; false: the app's undo. */
    boolean undo(Field f) {
        return move(f, undo, redo);
    }

    /** One step forward again; false: the app's redo. */
    boolean redo(Field f) {
        return move(f, redo, undo);
    }

    private boolean move(Field f, ArrayDeque<State> from, ArrayDeque<State> to) {
        if (from.isEmpty() || last == null) return false;
        State state = read(f);
        if (state == null || !state.text.equals(last.text)) {
            clear();
            return false;
        }
        State target = from.pop();
        to.push(state);
        f.replace(target.text, target.start, target.end);
        last = target;
        // The next change after an Undo starts a step of its own.
        lastKind = null;
        return true;
    }

    void clear() {
        undo.clear();
        redo.clear();
        last = null;
        lastKind = null;
    }

    /** The input connection as a {@link Field}. */
    static Field of(InputConnection ic) {
        return new Field() {
            @Override
            public CharSequence before(int n) {
                return ic.getTextBeforeCursor(n, 0);
            }

            @Override
            public CharSequence selected() {
                return ic.getSelectedText(0);
            }

            @Override
            public CharSequence after(int n) {
                return ic.getTextAfterCursor(n, 0);
            }

            @Override
            public void replace(String text, int start, int end) {
                CharSequence before = ic.getTextBeforeCursor(MAX_CHARS + 1, 0);
                CharSequence selected = ic.getSelectedText(0);
                CharSequence after = ic.getTextAfterCursor(MAX_CHARS + 1, 0);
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
