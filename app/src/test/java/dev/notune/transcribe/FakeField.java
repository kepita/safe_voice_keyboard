package dev.notune.transcribe;

/**
 * A text field for the JVM tests: the text, the cursor and the selection,
 * changed the way an app's editor changes them.
 */
final class FakeField implements TextField, EditHistory.Field {
    private final StringBuilder text = new StringBuilder();
    private int selStart;
    private int selEnd;

    FakeField() {}

    FakeField(String text) {
        this.text.append(text);
        selStart = selEnd = text.length();
    }

    String text() {
        return text.toString();
    }

    int cursor() {
        return selEnd;
    }

    void select(int start, int end) {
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
        return text.substring(Math.max(0, selStart - n), selStart);
    }

    @Override
    public CharSequence after(int n) {
        return text.substring(selEnd, Math.min(text.length(), selEnd + n));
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

    /** The Delete key: the selection, or the character before the cursor. */
    void deleteKey() {
        if (selStart != selEnd) {
            commit("");
        } else {
            deleteBefore(1);
        }
    }

    @Override
    public void commit(CharSequence s) {
        text.replace(selStart, selEnd, s.toString());
        selStart = selEnd = selStart + s.length();
    }

    @Override
    public void replace(String t, int start, int end) {
        text.setLength(0);
        text.append(t);
        select(start, end);
    }
}
