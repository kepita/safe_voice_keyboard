package dev.notune.transcribe;

/**
 * A text field for the JVM tests: the text, the cursor and the selection,
 * changed the way an app's editor changes them.
 */
final class FakeField implements TextField {
    private final StringBuilder text = new StringBuilder();
    private int selStart;
    private int selEnd;
    /** False: an app that doesn't tell its text. */
    boolean readable = true;
    /** What the app's own Paste puts in; null: it has none. */
    String clipboard;
    /** How often the keyboard ended the app's undo step, and asked for the app's Undo or Redo. */
    int seals;
    int appUndos;

    FakeField() {}

    FakeField(String text) {
        this.text.append(text);
        selStart = selEnd = text.length();
    }

    String text() {
        return text.toString();
    }

    /** Where the selection starts: the cursor, without one. */
    int start() {
        return selStart;
    }

    int cursor() {
        return selEnd;
    }

    @Override
    public void select(int start, int end) {
        selStart = start;
        selEnd = end;
    }

    void moveCursor(int at) {
        select(at, at);
    }

    /** The app emptied the field (its own Send button). */
    void clear() {
        text.setLength(0);
        selStart = selEnd = 0;
    }

    @Override
    public CharSequence before(int n) {
        return readable ? text.substring(Math.max(0, selStart - n), selStart) : null;
    }

    @Override
    public CharSequence after(int n) {
        return readable ? text.substring(selEnd, Math.min(text.length(), selEnd + n)) : null;
    }

    @Override
    public CharSequence selected() {
        return selStart == selEnd ? null : text.substring(selStart, selEnd);
    }

    @Override
    public String[] around(int at, int nBefore, int nAfter) {
        if (at < 0 || at > text.length()) return null;
        return new String[]{text.substring(Math.max(0, at - nBefore), at),
                text.substring(at, Math.min(text.length(), at + nAfter))};
    }

    @Override
    public void deleteBefore(int n) {
        int from = Math.max(0, selStart - n);
        text.delete(from, selStart);
        int removed = selStart - from;
        selStart -= removed;
        selEnd -= removed;
    }

    @Override
    public void deleteAfter(int n) {
        text.delete(selEnd, Math.min(text.length(), selEnd + n));
    }

    @Override
    public void deleteKey() {
        if (selStart != selEnd) {
            commit("");
        } else {
            deleteBefore(1);
        }
    }

    @Override
    public boolean commit(CharSequence s) {
        text.replace(selStart, selEnd, s.toString());
        selStart = selEnd = selStart + s.length();
        return true;
    }

    @Override
    public CharSequence whole() {
        return readable ? text.toString() : null;
    }

    @Override
    public void enterKey() {
        commit("\n");
    }

    @Override
    public boolean paste() {
        if (clipboard == null) return false;
        commit(clipboard);
        return true;
    }

    @Override
    public void batch(Runnable edit) {
        edit.run();
    }

    @Override
    public void seal() {
        seals++;
    }

    @Override
    public boolean selectAll() {
        return false;
    }

    @Override
    public void undoKey(boolean redo) {
        appUndos++;
    }

    @Override
    public void act(int action) {
        clear();
    }

    @Override
    public void replace(String t, int start, int end) {
        text.setLength(0);
        text.append(t);
        select(start, end);
    }
}
