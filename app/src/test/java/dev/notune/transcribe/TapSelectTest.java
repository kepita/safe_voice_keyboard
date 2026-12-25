package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Taps on words select them; the cursor moving in any other way doesn't. */
public class TapSelectTest implements TapSelect.Host {
    private static final String TEXT =
            "Hi Anna, we arrive on Monday at six with the kids. Can you keep the suitcase until the week-end? Thanks";

    private FakeField field = new FakeField(TEXT);
    private boolean wanted = true;
    private boolean idle = true;
    private long now = 10_000;
    private long changed = -10_000;
    private final List<Runnable> waiting = new ArrayList<>();
    private final TapSelect taps = new TapSelect(() -> now, () -> changed, this);

    {
        taps.opened(field.start(), field.cursor());
        now += 5_000;
    }

    @Override
    public boolean wanted() {
        return wanted;
    }

    @Override
    public boolean idle() {
        return idle;
    }

    @Override
    public TextField field() {
        return field;
    }

    @Override
    public void later(Runnable r, long ms) {
        waiting.add(r);
    }

    /** The app puts the cursor there, and says so. */
    private void cursor(int at) {
        field.moveCursor(at);
        taps.moved(at, at);
    }

    /** Time passes: what waits runs, and the app tells back a selection made. */
    private void rest() {
        now += 300;
        List<Runnable> due = new ArrayList<>(waiting);
        waiting.clear();
        for (Runnable r : due) r.run();
        taps.moved(field.start(), field.cursor());
        now += 1_000;
    }

    /** A tap in the middle of {@code word}. */
    private void tap(String word) {
        cursor(field.text().indexOf(word) + word.length() / 2);
        rest();
    }

    private void selected(String expected) {
        CharSequence s = field.selected();
        assertEquals(expected, s == null ? null : s.toString());
    }

    // --- The taps ------------------------------------------------------------------------

    @Test
    public void aWordThenAnother() {
        tap("Monday");
        selected("Monday");
        tap("six");
        selected("Monday at six");
    }

    @Test
    public void backwardsToo() {
        tap("kids");
        tap("with");
        selected("with the kids");
    }

    /** A near miss: another tap moves the end, also to the other side of the first word. */
    @Test
    public void aThirdWordMovesTheEnd() {
        tap("Monday");
        tap("with");
        tap("kids");
        selected("Monday at six with the kids");
        tap("arrive");
        selected("arrive on Monday");
    }

    @Test
    public void insideTheSelection() {
        tap("Monday");
        tap("kids");
        tap("with");
        selected("with");
        // Once more: the cursor, where it was tapped.
        tap("with");
        selected(null);
        assertEquals(TEXT.indexOf("with") + 2, field.cursor());
    }

    @Test
    public void afterTheText() {
        tap("Monday");
        cursor(TEXT.length());
        rest();
        selected(null);
        assertEquals(TEXT.length(), field.cursor());
        // And the next tap starts anew.
        tap("six");
        selected("six");
    }

    /** What the keyboard, or the app's own long press, selected isn't gone on from. */
    @Test
    public void anotherSelectionIsNotAFirstWord() {
        field.select(0, TEXT.length());
        taps.moved(0, TEXT.length());
        now += 2_000;
        tap("six");
        selected("six");
    }

    /** The app selects the word itself on a double tap: it stays, whatever was waiting. */
    @Test
    public void aDoubleTap() {
        int at = TEXT.indexOf("Monday");
        cursor(at + 3);
        now += 60;
        field.select(at, at + 6);
        taps.moved(at, at + 6);
        rest();
        selected("Monday");
        // It is the first word all the same.
        tap("six");
        selected("Monday at six");
    }

    /** The word just spoken in the place of another can be tapped at once. */
    @Test
    public void theWordJustPutThere() {
        tap("Monday");
        field.commit("Tuesday");
        changed = now;
        taps.moved(field.start(), field.cursor());
        now += 2_000;
        selected(null);
        cursor(field.cursor() - 2);
        rest();
        selected("Tuesday");
    }

    /** Android's Paste menu, 0.3 s after a tap when something was just copied, takes a selection away: after it. */
    @Test
    public void rightAfterACopy() {
        List<Long> waits = new ArrayList<>();
        TapSelect t = new TapSelect(() -> now, () -> changed, new TapSelect.Host() {
            @Override public boolean wanted() { return true; }
            @Override public boolean idle() { return true; }
            @Override public TextField field() { return field; }
            @Override public void later(Runnable r, long ms) {
                waits.add(ms);
                r.run();
            }
        });
        t.opened(field.start(), field.cursor());
        t.copied();
        for (long wait : new long[]{5_000, 20_000}) {
            now += wait;
            field.moveCursor((int) (wait / 1_000));
            t.moved(field.start(), field.cursor());
        }
        assertEquals(java.util.Arrays.asList(TapSelect.COPIED_SETTLE_MS, TapSelect.SETTLE_MS), waits);
    }

    // --- Not taps ------------------------------------------------------------------------

    @Test
    public void draggingTheCursor() {
        // Quick steps of any size…
        int at = TEXT.indexOf("Monday");
        for (int i = 0; i < 12; i++) {
            cursor(at + i * 4);
            now += 40;
        }
        rest();
        selected(null);
        // …and slow ones, a letter at a time.
        for (int i = 0; i < 9; i++) {
            cursor(field.cursor() - 1);
            rest();
            selected(null);
        }
    }

    @Test
    public void theTapThatOpensTheKeyboard() {
        taps.opened(0, 0);
        now += 200;
        cursor(TEXT.indexOf("Monday") + 2);
        rest();
        selected(null);
    }

    @Test
    public void theKeyboardsOwnChanges() {
        // The app tells of two places, the first when the text is changed already.
        field.moveCursor(5);
        field.commit(" and Paul");
        changed = now;
        taps.moved(5, 5);
        now += 30;
        taps.moved(field.cursor(), field.cursor());
        rest();
        selected(null);
    }

    @Test
    public void theAppChangesTheText() {
        field.replace("Something else entirely", 4, 4);
        taps.moved(4, 4);
        rest();
        selected(null);
        tap("else");
        selected("else");
    }

    @Test
    public void whileRecordingOrOnTheLetters() {
        idle = false;
        tap("Monday");
        selected(null);
        idle = true;
        wanted = false;
        tap("six");
        selected(null);
        // Back on the Speak screen, the first tap counts.
        wanted = true;
        taps.shown();
        tap("kids");
        selected("kids");
    }

    @Test
    public void aFieldThatDoesntTellItsText() {
        field.readable = false;
        tap("Monday");
        tap("six");
        selected(null);
    }

    // --- The app says it was tapped --------------------------------------------------------

    /** The cursor is on the word already, so it doesn't move. */
    @Test
    public void tappedWhereTheCursorIs() {
        taps.opened(0, 0);
        field.moveCursor(TEXT.indexOf("Monday") + 2);
        taps.moved(field.cursor(), field.cursor());
        now += 3_000;
        taps.clicked();
        rest();
        selected("Monday");
    }

    /** It says so first, then where the cursor went. */
    @Test
    public void clickedThenMoved() {
        field.moveCursor(TEXT.indexOf("Monday") + 2);
        taps.moved(field.cursor(), field.cursor());
        rest();
        tap("Monday");
        taps.clicked();
        int six = TEXT.indexOf("six") + 1;
        cursor(six);
        rest();
        selected(TEXT.substring(TEXT.indexOf("six"), TEXT.indexOf("six") + 3));
    }

    // --- What a word is ------------------------------------------------------------------

    private static String word(String textWithCursor) {
        int at = textWithCursor.indexOf('|');
        String t = textWithCursor.replace("|", "");
        int[] w = TapSelect.wordAt(t, at);
        return w == null ? null : t.substring(w[0], w[1]);
    }

    @Test
    public void words() {
        assertEquals("kids", word("the kids|. Can"));
        assertEquals("kids", word("the |kids. Can"));
        assertNull(word("the kids.| Can"));
        assertEquals("j'arrive", word("oui, j'ar|rive"));
        assertEquals("week-end", word("ce week|-end !"));
        assertEquals("14:30", word("à 1|4:30, oui"));
        assertEquals("3,50", word("3,|50 €"));
        assertEquals("jean.dupont@gmail.com", word("à jean.dupont@gm|ail.com."));
        assertEquals("kids", word("the ki|ds.Can you"));
        assertEquals("élève", word("un e\u0301l|ève".replace("e\u0301", "é")));
        assertEquals("quoted", word("“quo|ted”"));
        assertEquals("привет", word("ну при|вет!"));
        assertNull(word("ok 😀| oui"));
        assertNull(word("a  |  b"));
        assertNull(word("|"));
    }

    /** Without spaces between the words, not the whole sentence. */
    @Test
    public void wordsWithoutSpaces() {
        String t = "これは日本語のメッセージです。";
        int[] w = TapSelect.wordAt(t, 11);
        assertEquals(true, w[0] <= 11 && w[1] > 11 && w[1] - w[0] < t.length() - 1);
    }

    @Test
    public void theRuleAlone() {
        int[] first = {0, 2};
        TapSelect.Choice c = TapSelect.choose("ab cd ef ", first, new int[]{0, 2}, 4);
        assertArrayEquals(new int[]{0, 5, 0, 2}, new int[]{c.start, c.end, c.first[0], c.first[1]});
        // At the very end, before or after the space there.
        assertNull(TapSelect.choose("ab cd ef ", first, new int[]{0, 2}, 8));
        assertNull(TapSelect.choose("ab cd ef ", first, new int[]{0, 2}, 9));
        assertNull(TapSelect.choose("", null, null, 0));
    }
}
