package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Voice edits as commands: what the model gets, and what its answers do to the text. Most answers are Gemma 4 E2B's own. */
public class EditCommandsTest {

    private static final String NOTE = "Hi Sarah, thanks for your message. The meeting is on Monday at ten. "
            + "Mark will join us by phone. See you on Monday!";
    private static final String LETTER = "Dear Mr. Brown,\nThank you for the quote of 3,500 euros. Could you confirm it?"
            + "\nKind regards,\nAlex";
    private static final String LIST = "Shopping list:\n- apples\n- bread\n- cheese";

    private static String edit(String text, String answer) {
        return new EditCommands(text).apply(answer, words -> words);
    }

    // --- What the model gets ------------------------------------------------------------

    @Test
    public void theTextIsKnownBeforeTheInstruction() {
        EditCommands e = new EditCommands("Hi Tom, are you in? Call 3.5 hours later, see www.nos.nl.\n\nBye");
        String start = "Now edit this text.\n\nText (3 sentences):\n[1] Hi Tom, are you in?\n"
                + "[2] Call 3.5 hours later, see www.nos.nl.\n[3] Bye\nInstruction:";
        assertEquals(start, e.start());
        assertEquals(start + " make it\u00a0six\nCommands:", e.message(" make it\u00a0six \n"));
        assertTrue(new EditCommands("just this").start().contains("Text (1 sentence):\n[1] just this\n"));
    }

    @Test
    public void onlyForModelsThatAreGoodAtThem() {
        assertTrue(EditCommands.suits("gemma-4-E2B-it-Q4_0.gguf"));
        assertFalse(EditCommands.suits("Qwen3.5-2B-Q4_0.gguf"));
        assertFalse(EditCommands.suits(""));
    }

    // --- Its commands ---------------------------------------------------------------------

    @Test
    public void wordsAreReplacedEverywhere() {
        assertEquals(NOTE.replace("Monday", "Tuesday"), edit(NOTE, "replace: Monday => Tuesday"));
        // Whole words only, and with the capital they have there.
        assertEquals("The van and vans. Van!", edit("The car and vans. Car!", "replace: car => van"));
        assertEquals("Le chauffagiste est là, un chauffagiste.",
                edit("Le plombier est là, un plombier.", "replace: le plombier => le chauffagiste\nreplace: plombier => chauffagiste"));
        assertEquals("Call us in America.", edit("Call us in US.", "replace: US => America"));
        assertEquals("Prix : 12 $ (net).", edit("Prix : 10 € (net).", "replace: 10 € => 12 $"));
        // In quotes, or in other capitals than the text's.
        assertEquals("See you in Paris.", edit("See you in Rome.", "replace: \"Rome\" => \"Paris\""));
        assertEquals("See you in Paris.", edit("See you in Rome.", "replace: ROME => Paris"));
        // Two at once.
        assertEquals("Hi Ben, at three.", edit("Hi Tom, at two.", "replace: Tom => Ben\nreplace: at two => at three"));
    }

    @Test
    public void wordsTakenOut() {
        assertEquals("Bring bread, please.", edit("Bring bread and milk, please.", "replace: and milk =>"));
        assertEquals("Come at six.", edit("Please come at six.", "replace: Please => "));
        // Nothing left of a sentence: it goes.
        assertEquals("Hi. Bye.", edit("Hi. Soon! Bye.", "replace: Soon =>"));
    }

    @Test
    public void sentencesGo() {
        assertEquals(NOTE.replace(" Mark will join us by phone.", ""), edit(NOTE, "delete: 3"));
        assertEquals("The meeting is on Monday at ten. See you on Monday!", edit(NOTE, "delete: 1, [3]"));
        assertEquals("Hi Sarah, thanks for your message.", edit(NOTE, "delete: 2\ndelete: 3\ndelete: 4"));
        assertEquals(LIST.replace("\n- bread", ""), edit(LIST, "delete: 3"));
        assertEquals("- apples\n- bread\n- cheese", edit(LIST, "delete: 1"));
        // The end of a line: the next one stays below.
        assertEquals(LETTER.replace(" Could you confirm it?", ""), edit(LETTER, "delete: 4"));
    }

    @Test
    public void aSentenceWordedDifferently() {
        assertEquals(NOTE.replace("See you on Monday!", "I look forward to it."),
                edit(NOTE, "write 4: I look forward to it."));
        assertEquals(NOTE.replace("See you on Monday!", "I look forward to it."),
                edit(NOTE, "write [4]: [4] I look forward to it."));
    }

    @Test
    public void sentencesAreAdded() {
        assertEquals(NOTE + " Parking is free.", edit(NOTE, "add: Parking is free."));
        assertEquals(NOTE + " Parking is free.", edit(NOTE, "add 12: Parking is free."));
        assertEquals(NOTE.replace("at ten.", "at ten. Parking is free."), edit(NOTE, "add 2: Parking is free."));
        // After a dictation without its full stop.
        assertEquals("I arrive at noon. Thanks!", edit("I arrive at noon", "add: Thanks!"));
        assertEquals("grab some milk please", edit("grab some milk", "add: please"));
        assertEquals(NOTE.replace(" See you on Monday!", " Bring your laptop."),
                edit(NOTE, "delete: 4\nadd: Bring your laptop."));
    }

    @Test
    public void addedInALetterAndInAList() {
        // Before the closing; a name, or anything that isn't a sentence, at the very end.
        assertEquals(LETTER.replace("confirm it?", "confirm it? We are in a hurry."), edit(LETTER, "add: We are in a hurry."));
        assertEquals(LETTER + "\n06 12345678", edit(LETTER, "add: 06 12345678"));
        assertEquals(LIST + "\n- butter", edit(LIST, "add: - butter"));
        assertEquals(LIST.replace("bread", "bread\n- butter"), edit(LIST, "add 3: - butter"));
        assertEquals(LIST + "\nThat is all.", edit(LIST, "add: That is all."));
    }

    @Test
    public void sentencesWithTheirNumbersAndNoCommand() {
        assertEquals("Salut Marie, tu viens samedi ? Je fais des lasagnes.",
                edit("Salut Marie, tu viens samedi ?", "[1] Salut Marie, tu viens samedi ?\n[2] Je fais des lasagnes."));
        assertEquals("Coucou, je serai en retard.", edit("coucou je serai en retard", "[1] Coucou, je serai en retard."));
        // Some of them as they were: does it mean the others go? Not said.
        assertNull(edit(NOTE, "[1] Hi Sarah, thanks for your message.\n[2] The meeting is on Monday at ten."));
    }

    // --- Answers that are no use --------------------------------------------------------------

    @Test
    public void whatDoesNotFitTheText() {
        for (String answer : new String[]{null, "", "rewrite", "Sure! Here is the text.", "replace: Friday => Sunday",
                "replace: Mon => Tues", "delete: 5", "delete: 0", "write 9: Hello.", "delete: 3\nI removed the sentence.",
                "replace: Monday => Monday", "delete: 1,2,3,4", "delete: 99999999999"}) {
            assertNull(answer, edit(NOTE, answer));
        }
    }

    @Test
    public void whatLooksLikeAMistake() {
        String cat = "The cat has four kittens. One is black. We keep it.";
        // The changed sentence added instead of changed, and another one made up.
        assertNull(edit(cat, "add 1: The cat has five kittens."));
        assertNull(edit(cat, "add 1: Look!\nadd 2: They are so cute."));
        // A whole sentence in the place of a word.
        assertNull(edit("The demo is at 2 pm.", "replace: 2 => The demo is at three pm."));
        assertEquals("The demo is at 3 pm.", edit("The demo is at 2 pm.", "replace: 2 => 3"));
        assertEquals("We start at noon.", edit("We begin at ten.", "replace: We begin at ten. => We start at noon."));
    }

    @Test
    public void aChangeOfTheWholeText() {
        assertTrue(EditCommands.isRewrite("rewrite"));
        assertTrue(EditCommands.isRewrite(" Rewrite: Dear Sarah"));
        assertFalse(EditCommands.isRewrite("replace: a => b"));
        assertFalse(EditCommands.isRewrite(null));
    }

    @Test
    public void onlyNewWordsAreFixed() {
        // The dictionary's spelling for what the model wrote; what was there stays as it was.
        String text = "Ask revolute. Then call me.";
        assertEquals("Ask revolute. Then call Revolut.",
                new EditCommands(text).apply("replace: me => revolute", w -> w.replace("revolute", "Revolut")));
    }
}
