package dev.notune.transcribe;

import java.text.BreakIterator;
import java.util.function.LongSupplier;

/**
 * Selecting by tapping on words, while the Speak screen shows: a tap on a
 * word selects it, and a tap on another one everything from the first to
 * the second, so that what is said next takes its place. A tap on another
 * word still moves the end; one inside the selection keeps only that word,
 * and once more puts the cursor there. A tap after the text puts the cursor
 * at its end, as ever.
 *
 * <p>A keyboard doesn't see taps, only where the cursor went. So a tap is
 * the cursor going elsewhere on its own, in a text that stayed the same: not
 * after the keyboard's own changes, not as the field opens, and not in small
 * or quick steps (the cursor being dragged, or arrow keys). Plain Java, for
 * the JVM tests.
 */
final class TapSelect {
    /** How long the cursor rests before it counts as tapped there: a drag goes on sooner. */
    static final long SETTLE_MS = 120;
    /**
     * The same when something was copied or cut just before: Android's text
     * fields then open their Paste menu 0.3 s after a tap, which takes a
     * selection away. After it, the selection stays.
     */
    static final long COPIED_SETTLE_MS = 450;
    /** How long Android's text fields do that. */
    static final long COPIED_MS = 15_000;
    /** After the app said that it was tapped, the cursor's move has this long to follow. */
    static final long CLICK_MS = 250;
    /** After a drag or a step, the cursor's next moves belong to it for this long. */
    static final long DRAG_MS = 600;
    /** The tap that opens the keyboard only places the cursor. */
    static final long OPENING_MS = 600;
    /** After one of the keyboard's own changes, the app may report the cursor several times. */
    static final long OWN_CHANGE_MS = 500;
    /** A longer text is left alone: it is read whole for each tap. */
    static final int MAX_CHARS = 20_000;

    /** The keyboard around it. */
    interface Host {
        /** The Speak screen shows, in a field for ordinary text, and this is switched on. */
        boolean wanted();

        /** Nothing is being recorded, written or edited: the selection is free. */
        boolean idle();

        /** The field, or null. */
        TextField field();

        /** Runs {@code r} after {@code ms}, on the same thread. */
        void later(Runnable r, long ms);
    }

    private final Host host;
    private final LongSupplier clock;
    /** When the keyboard last changed the text itself. */
    private final LongSupplier ownChange;
    /** When something was last copied, on the phone. */
    private long copiedAt = Long.MIN_VALUE / 2;

    /** Where the cursor, or the selection, is as far as the app said. */
    private int start = -1;
    private int end = -1;
    /** The text as it was then; null if unknown. In memory only, while the field is open. */
    private String text;
    /**
     * What the taps selected ({start, end}), and the first word tapped (or
     * selected by the app); null without such a selection.
     */
    private int[] mine;
    private int[] first;
    /** The cursor was put where it is by hand, not by a change of the text. */
    private boolean placed;
    private long openedAt;
    private long dragUntil;
    /** Raised by every move, so that a tap waiting to settle knows it is over. */
    private int move;
    /** A move of the cursor is waiting to settle: another one now makes it a drag. */
    private boolean settling;

    TapSelect(LongSupplier clock, LongSupplier ownChange, Host host) {
        this.clock = clock;
        this.ownChange = ownChange;
        this.host = host;
    }

    /** The keyboard opened in a field, with the cursor or selection there. */
    void opened(int start, int end) {
        this.start = start;
        this.end = end;
        openedAt = clock.getAsLong();
        shown();
    }

    /** The Speak screen came back: the text may have changed on another layout. */
    void shown() {
        forget();
        placed = false;
        text = host.wanted() ? read() : null;
    }

    /** The field was left. */
    void closed() {
        forget();
        text = null;
    }

    /** Something was copied or cut. */
    void copied() {
        copiedAt = clock.getAsLong();
    }

    /** The app says where the cursor or the selection is now. */
    void moved(int newStart, int newEnd) {
        if (newStart == start && newEnd == end) return;
        int from = start == end ? start : -1;
        start = newStart;
        end = newEnd;
        // The selection made here, told back.
        if (mine != null && newStart == mine[0] && newEnd == mine[1]) return;
        int[] hadFirst = first;
        int[] hadMine = mine;
        boolean unsettled = settling;
        forget();
        if (!host.wanted()) {
            text = null;
            return;
        }
        String before = text;
        text = read();
        long now = clock.getAsLong();
        if (text == null || !text.equals(before) || now - ownChange.getAsLong() < OWN_CHANGE_MS) {
            placed = false;
            return;
        }
        if (newStart != newEnd) {
            // The app selected a word itself (a double tap, a long press): the first word all the same.
            int[] word = wordAt(text, newStart);
            if (word != null && word[0] == newStart && word[1] == newEnd) first = mine = word;
            return;
        }
        if (now - openedAt < OPENING_MS) return;
        if (unsettled || now < dragUntil || isStep(from, newStart)) {
            // The cursor is being dragged, or moved by keys.
            dragUntil = now + DRAG_MS;
            placed = true;
            return;
        }
        settling = true;
        settle(hadFirst, hadMine, now - copiedAt < COPIED_MS ? COPIED_SETTLE_MS : SETTLE_MS);
    }

    /**
     * The app says its field was tapped (not every app does): the cursor may
     * be there already, and then doesn't move.
     */
    void clicked() {
        long now = clock.getAsLong();
        if (start < 0 || start != end || settling || !host.wanted() || text == null
                || now - openedAt < OPENING_MS || now < dragUntil) return;
        settle(null, null, CLICK_MS);
    }

    private boolean isStep(int from, int to) {
        return from >= 0 && Math.abs(to - from) <= (placed ? 2 : 1);
    }

    /** Waits for the cursor to rest, then takes it as a tap. */
    private void settle(int[] hadFirst, int[] hadMine, long ms) {
        int at = start;
        int turn = ++move;
        host.later(() -> {
            if (turn != move) return;
            settling = false;
            if (host.wanted() && host.idle()) tapped(at, hadFirst, hadMine);
        }, ms);
    }

    private void tapped(int at, int[] hadFirst, int[] hadMine) {
        TextField field = host.field();
        if (field == null || text == null || !text.equals(read())) return;
        Choice choice = choose(text, hadFirst, hadMine, at);
        placed = choice == null;
        if (choice == null) return;
        first = choice.first;
        mine = new int[]{choice.start, choice.end};
        field.select(choice.start, choice.end);
    }

    private void forget() {
        move++;
        settling = false;
        first = null;
        mine = null;
    }

    /** The field's whole text, if positions in it are the app's own. */
    private String read() {
        TextField field = host.field();
        CharSequence whole = field == null ? null : field.whole();
        if (whole == null || whole.length() > MAX_CHARS || start < 0 || start > whole.length()) return null;
        String t = whole.toString();
        // Some apps give only a part of a long text.
        String before = field.textBefore(24);
        return t.startsWith(before, start - before.length()) ? t : null;
    }

    // --- The rule ----------------------------------------------------------------------

    /** What to select, and the first word tapped, which the next tap goes from. */
    static final class Choice {
        final int start;
        final int end;
        final int[] first;

        Choice(int start, int end, int[] first) {
            this.start = start;
            this.end = end;
            this.first = first;
        }
    }

    /**
     * What a tap at {@code at} selects in {@code text}, where the taps before
     * it selected {@code mine} from the word {@code first} (both null for
     * nothing); null to leave the cursor where it is.
     */
    static Choice choose(String text, int[] first, int[] mine, int at) {
        // After the last word: to carry on there.
        if (text.substring(at).trim().isEmpty()) return null;
        int[] word = wordAt(text, at);
        if (word == null) return null;
        Choice only = new Choice(word[0], word[1], word);
        if (first == null || mine == null) return only;
        boolean several = mine[0] != first[0] || mine[1] != first[1];
        if (word[0] >= mine[0] && word[1] <= mine[1]) return several ? only : null;
        return new Choice(Math.min(first[0], word[0]), Math.max(first[1], word[1]), first);
    }

    /**
     * The word at {@code at}, inside it or at either end: {start, end}, or
     * null. With what holds it together (j'arrive, week-end, 14:30,
     * jean@gmail.com), without the punctuation around it.
     */
    static int[] wordAt(String text, int at) {
        int from = at;
        while (from > 0 && isWordPart(text, from - 1)) from--;
        int to = at;
        while (to < text.length() && isWordPart(text, to)) to++;
        if (from == to) return null;
        return isUnspaced(text.codePointAt(from)) ? unspacedWord(text, from, to, at) : new int[]{from, to};
    }

    private static boolean isWordPart(String text, int i) {
        if (isLetterOrDigit(text, i)) return true;
        if (i == 0 || i + 1 == text.length()) return false;
        if (!isLetterOrDigit(text, i - 1) || !isLetterOrDigit(text, i + 1)) return false;
        char c = text.charAt(i);
        char next = text.charAt(i + 1);
        switch (c) {
            case '\'': case '\u2019': case '-': case '@': case '_': case '&': return true;
            // An address (gmail.com), not two sentences without a space (kids.Can).
            case '.': return !Character.isUpperCase(next);
            case ',': case ':': return Character.isDigit(text.charAt(i - 1)) && Character.isDigit(next);
            default: return false;
        }
    }

    private static boolean isLetterOrDigit(String text, int i) {
        boolean second = Character.isLowSurrogate(text.charAt(i)) && i > 0;
        int cp = text.codePointAt(second ? i - 1 : i);
        int type = Character.getType(cp);
        return Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }

    /** Written without spaces between the words. */
    private static boolean isUnspaced(int cp) {
        switch (Character.UnicodeScript.of(cp)) {
            case HAN: case HIRAGANA: case KATAKANA: case THAI: case LAO: case KHMER: case MYANMAR: return true;
            default: return false;
        }
    }

    private static int[] unspacedWord(String text, int from, int to, int at) {
        BreakIterator words = BreakIterator.getWordInstance();
        words.setText(text.substring(from, to));
        int in = Math.min(at, to - 1) - from;
        int stop = words.following(in);
        int start = words.previous();
        return stop == BreakIterator.DONE || start == BreakIterator.DONE ? new int[]{from, to}
                : new int[]{from + start, from + stop};
    }
}
