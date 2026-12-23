package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Every kind of change the keyboard makes, each followed by Undo (and Redo). */
public class FieldEditorTest {

    private long now = 10_000;
    private final List<Metrics.Edit> counted = new ArrayList<>();
    private final FieldEditor editor = new FieldEditor(() -> now, counted::add);
    private final FakeField field = new FakeField();

    /** Keys typed one by one, a little apart, as the keyboard types them. */
    private void type(String keys) {
        for (String key : keys.split("")) {
            now += 150;
            editor.change(field, FieldEditor.typingKind(field, key), Metrics.Edit.KEY, () -> field.commit(key));
        }
    }

    private void delete(int times) {
        for (int i = 0; i < times; i++) {
            now += 150;
            editor.change(field, EditHistory.Kind.DELETE, null, field::deleteKey);
        }
    }

    private void undo(String expected) {
        assertTrue("one of the keyboard's steps", editor.undo(field, false));
        assertEquals(expected, field.text());
    }

    private void redo(String expected) {
        assertTrue("one of the keyboard's steps", editor.undo(field, true));
        assertEquals(expected, field.text());
    }

    @Test
    public void typingUndoesWordByWord() {
        type("Je vais bien.");
        undo("Je vais ");
        undo("Je ");
        undo("");
        redo("Je ");
        redo("Je vais ");
        redo("Je vais bien.");
        assertEquals("each key counts", Collections.nCopies(13, Metrics.Edit.KEY), counted);
    }

    @Test
    public void lettersDeletedInOneGoComeBackTogether() {
        type("Bonjour");
        delete(4);
        assertEquals("Bon", field.text());
        undo("Bonjour");
        assertEquals("the caller counts a delete", 7, counted.size());
    }

    @Test
    public void aPauseStartsAnotherStep() {
        type("Bonjour");
        delete(2);
        now += EditHistory.GROUP_MS + 1;
        delete(2);
        undo("Bonjo");
        undo("Bonjour");
    }

    @Test
    public void holdingDeleteIsOneStep() {
        FakeField field = new FakeField("one two three");
        for (int n : new int[]{5, 4}) {
            now += 250;
            editor.change(field, EditHistory.Kind.HOLD, null, () -> field.deleteBefore(n));
        }
        assertEquals("one ", field.text());
        assertTrue(editor.undo(field, false));
        assertEquals("one two three", field.text());
    }

    @Test
    public void severalEditsAreOneChange() {
        // A suggestion: the letters go, the word and a space come.
        type("bonj");
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.SUGGESTION, () -> {
            field.deleteBefore(4);
            field.commit("bonjour");
            field.commit(" ");
        });
        assertEquals("bonjour ", field.text());
        assertEquals("counted once", 1, Collections.frequency(counted, Metrics.Edit.SUGGESTION));
        undo("bonj");
        redo("bonjour ");
    }

    @Test
    public void aPasteIsItsOwnStepHereAndInTheApp() {
        type("Ici ");
        field.clipboard = "https://example.org";
        editor.step(field, Metrics.Edit.PASTE, field::paste);
        assertEquals("Ici https://example.org", field.text());
        assertEquals("ends the app's undo step before and after", 2, field.seals);
        assertEquals(Metrics.Edit.PASTE, counted.get(counted.size() - 1));
        undo("Ici ");
    }

    @Test
    public void dictationsUndoOneByOne() {
        editor.step(field, null, () -> field.commit("Hello "));
        editor.step(field, null, () -> field.commit("how are you "));
        undo("Hello ");
        undo("");
        assertEquals("the caller follows a dictation", Collections.emptyList(), counted);
    }

    @Test
    public void spacesTakenOutFirstAreInTheStep() {
        // "Also heard as": a spelling dictated after "hoy land " (the space typed) gives "hoy land, goy land".
        editor.step(field, null, () -> field.commit("hoy land"));
        type(" ");
        editor.step(field, null, () -> {
            field.deleteBefore(1);
            field.commit(", goy land");
        });
        assertEquals("hoy land, goy land", field.text());
        undo("hoy land ");
        undo("hoy land");
        undo("");
    }

    @Test
    public void replacesTheSelection() {
        FakeField field = new FakeField("I have went home. Bye");
        field.select(0, 17);
        assertTrue(editor.replaceIfUnchanged(field, true, "I have went home.", "I went home."));
        assertEquals("I went home. Bye", field.text());
        assertEquals(12, field.cursor());
        assertTrue(editor.undo(field, false));
        assertEquals("I have went home. Bye", field.text());
        assertEquals("the selection is back too", "I have went home.", field.selected().toString());
    }

    @Test
    public void replacesTheWholeText() {
        FakeField field = new FakeField("i have went home");
        field.moveCursor(3);
        assertTrue(editor.replaceIfUnchanged(field, false, "i have went home", "I went home"));
        assertEquals("I went home", field.text());
        assertEquals(2, field.seals);
        assertTrue(editor.undo(field, false));
        assertEquals("i have went home", field.text());
        assertTrue(editor.undo(field, true));
        assertEquals("I went home", field.text());
    }

    @Test
    public void leavesATextThatChangedMeanwhile() {
        FakeField field = new FakeField("i have went home now");
        assertFalse(editor.replaceIfUnchanged(field, false, "i have went home", "I went home"));
        field.select(0, 6);
        assertFalse(editor.replaceIfUnchanged(field, true, "i have went", "I went"));
        field.moveCursor(0);
        assertFalse("nothing is selected any more", editor.replaceIfUnchanged(field, true, "i have", "I"));
        field.readable = false;
        assertFalse(editor.replaceIfUnchanged(field, false, "i have went home now", "I went home"));
        field.readable = true;
        assertEquals("i have went home now", field.text());
        assertEquals("nothing was done", 0, field.seals);
        assertFalse(editor.undo(field, false));
    }

    @Test
    public void theAppsUndoOnceItChangedTheText() {
        type("Merci");
        field.commit(" (sent from my phone)");
        assertFalse(editor.undo(field, false));
        assertEquals("asked the app", 1, field.appUndos);
        assertEquals("Merci (sent from my phone)", field.text());
        // Its text is where the history starts again.
        type("!");
        undo("Merci (sent from my phone)");
    }

    @Test
    public void anotherFieldHasItsOwnChanges() {
        type("Merci");
        editor.forget();
        assertFalse(editor.undo(field, false));
        assertEquals("Merci", field.text());
    }

    @Test
    public void aFieldThatDoesntTellItsText() {
        field.readable = false;
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.PASTE, () -> field.commit("code"));
        assertEquals("code", field.text());
        assertEquals(Collections.singletonList(Metrics.Edit.PASTE), counted);
        assertFalse("only the app can undo it", editor.undo(field, false));
        assertEquals(1, field.appUndos);
    }

    @Test
    public void whatAKeyIsToTheHistory() {
        FakeField word = new FakeField("bon");
        assertEquals(EditHistory.Kind.TYPING, FieldEditor.typingKind(word, "j"));
        assertEquals(EditHistory.Kind.TYPING, FieldEditor.typingKind(word, " "));
        assertEquals(EditHistory.Kind.TYPING, FieldEditor.typingKind(word, "."));
        assertEquals(EditHistory.Kind.STEP, FieldEditor.typingKind(word, "@gmail.com"));
        for (String before : Arrays.asList("", "bon ", "bon\n")) {
            assertEquals(EditHistory.Kind.WORD, FieldEditor.typingKind(new FakeField(before), "j"));
            assertEquals(EditHistory.Kind.WORD, FieldEditor.typingKind(new FakeField(before), "7"));
        }
    }
}
