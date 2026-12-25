package dev.notune.transcribe;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Every change the keyboard makes to a text field goes through here: it is
 * kept for the keyboard's own Undo ({@link EditHistory}) and counted for the
 * metrics, so neither can be forgotten. What to change is the caller's; how
 * it is one step is decided here.
 */
final class FieldEditor {
    private final EditHistory history = new EditHistory();
    private final LongSupplier clock;
    private final Consumer<Metrics.Edit> counter;
    /** When the last change was made. */
    private long changedAt = Long.MIN_VALUE / 2;

    /**
     * @param clock   the time in ms, for grouping what is typed in one go
     * @param counter told of each change that counts as an edit
     */
    FieldEditor(LongSupplier clock, Consumer<Metrics.Edit> counter) {
        this.clock = clock;
        this.counter = counter;
    }

    /**
     * One change, however many edits it takes: Undo takes it back whole
     * (letters typed or deleted one after another: together, see
     * {@link EditHistory.Kind}). {@code counted}: what it counts as in the
     * metrics, or null when the caller counts it in another way.
     */
    void change(TextField field, EditHistory.Kind kind, Metrics.Edit counted, Runnable edit) {
        history.before(field, kind, clock.getAsLong());
        edit.run();
        changedAt = clock.getAsLong();
        history.after(field, kind, changedAt);
        if (counted != null) counter.accept(counted);
    }

    /**
     * A step of its own, also for the app's own Undo ({@link TextField#seal}):
     * a dictation, a paste, an Auto Fix.
     */
    void step(TextField field, Metrics.Edit counted, Runnable edit) {
        change(field, EditHistory.Kind.STEP, counted, () -> {
            field.seal();
            edit.run();
            field.seal();
        });
    }

    /**
     * Puts {@code text} in place of {@code original}, the selection or else
     * the whole text, if it is still there unchanged. False, changing
     * nothing, if it isn't: it was changed while the language model worked.
     */
    boolean replaceIfUnchanged(TextField field, boolean selection, String original, String text) {
        CharSequence now = selection ? field.selected() : field.whole();
        if (now == null || !original.contentEquals(now)) return false;
        boolean[] done = new boolean[1];
        step(field, null, () -> {
            if (selection) {
                done[0] = field.commit(text);
                return;
            }
            field.batch(() -> {
                field.select(0, original.length());
                done[0] = field.commit(text);
            });
        });
        return done[0];
    }

    /**
     * Undo or Redo: the keyboard's own steps first; the app's, once the text
     * was changed some other way. True if it was one of the keyboard's.
     */
    boolean undo(TextField field, boolean redo) {
        changedAt = clock.getAsLong();
        if (redo ? history.redo(field) : history.undo(field)) return true;
        field.undoKey(redo);
        return false;
    }

    /** When the keyboard last changed a text, by the clock given. */
    long changedAt() {
        return changedAt;
    }

    /** Another field: its changes are its own. */
    void forget() {
        history.clear();
    }

    /**
     * What typing {@code text} is to the history: the first letter of a word
     * starts a step, the next letters and marks join it, and a whole phrase,
     * address or emoji is a step of its own.
     */
    static EditHistory.Kind typingKind(TextField field, String text) {
        if (text.codePointCount(0, text.length()) > 1) return EditHistory.Kind.STEP;
        int cp = text.isEmpty() ? 0 : text.codePointAt(0);
        if (!Character.isLetterOrDigit(cp)) return EditHistory.Kind.TYPING;
        CharSequence before = field.before(1);
        boolean start = before == null || before.length() == 0 || Character.isWhitespace(before.charAt(0));
        return start ? EditHistory.Kind.WORD : EditHistory.Kind.TYPING;
    }
}
