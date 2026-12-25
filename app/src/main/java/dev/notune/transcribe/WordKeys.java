package dev.notune.transcribe;

import android.view.inputmethod.EditorInfo;

import java.util.function.LongSupplier;
import java.util.regex.Matcher;

/**
 * What the keys do to the words of a text: letters and the space bar (Fix on
 * space), Delete, and the suggestions picked, each one Undo step
 * ({@link FieldEditor}). On the way words are learned ({@link WordLearner}),
 * and new or fixed ones offered for the dictionary ({@link WordFixes}).
 */
final class WordKeys {

    /** The keyboard around the keys: where it is, and what it shows and counts. */
    interface Host {
        /** What the field asks of keyboards, or null without a field. */
        EditorInfo info();

        /** The layout that shows ({@link KeyboardLayouts}). */
        int layout();

        /** The letters show, in a field where they suggest words ({@link FieldKind#suggestsWords}). */
        boolean suggestsOnLetters();

        /** "Add to my words?" can show. */
        boolean canOffer();

        void offer(FixedWords.Offer offer);

        /** One press of Delete is about to take the character before the cursor, or the selection. */
        void deletes(TextField field);

        /** Delete held: a whole word is about to go. */
        void deletesWord();

        /** A suggestion was picked (for the metrics; never which). */
        void picked(Metrics.Layout layout, Metrics.SuggestKind kind);
    }

    final WordLearner learner;
    final WordFixes fixes;
    final Suggester suggester;
    private final KnownWords words;
    private final FieldEditor editor;
    private final Host host;
    /** The space bar's last fix, {as typed, fixed}, for Delete right after; null otherwise. */
    private String[] slip;

    WordKeys(KnownWords words, FieldEditor editor, LongSupplier clock, Host host) {
        this.words = words;
        this.editor = editor;
        this.host = host;
        learner = new WordLearner(words, host::info);
        fixes = new WordFixes(words, learner, clock, host);
        suggester = new Suggester(words);
    }

    /** Something else was done than typing a word: Delete doesn't bring a fixed slip back any more. */
    void forgetSlip() {
        slip = null;
    }

    /** The keyboard opened in a field, or came back to it. */
    void opened() {
        slip = null;
        suggester.forgetSpoken();
    }

    /** A character (or an emoji) at the cursor. */
    void type(TextField field, String text) {
        type(field, text, FieldEditor.typingKind(field, text));
    }

    /** As above, as this kind of step for Undo. */
    void type(TextField field, String text, EditHistory.Kind kind) {
        slip = null;
        if (" ".equals(text) && words.fixesOnSpace() && host.suggestsOnLetters()) {
            String typed = field.wordBeforeCursor();
            WordSuggest.Suggestion fix = suggester.spaceWord(field, typed);
            if (fix != null) {
                // The slip and its fix are one step for Undo; Delete right after puts it back.
                String fixed = TextRules.caseLike(fix.word, typed);
                editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.KEY, () -> {
                    fixes.beforeReplace(typed, fixed);
                    field.deleteBefore(typed.length());
                    field.commit(fixed);
                    fixes.beforeType(field, text);
                    field.commit(text);
                });
                slip = new String[]{typed, fixed};
                return;
            }
        }
        editor.change(field, kind, Metrics.Edit.KEY, () -> {
            fixes.beforeType(field, text);
            field.commit(text);
        });
    }

    /** Delete: the letter before the cursor, or the selection. */
    void delete(TextField field) {
        if (slip != null) {
            // Right after the space bar fixed a word: the word as typed comes back.
            String[] undo = slip;
            slip = null;
            CharSequence before = field.before(undo[1].length() + 1);
            if (before != null && before.toString().equals(undo[1] + " ")) {
                editor.change(field, EditHistory.Kind.STEP, null, () -> {
                    field.deleteBefore(undo[1].length() + 1);
                    field.commit(undo[0]);
                });
                return;
            }
        }
        editor.change(field, EditHistory.Kind.DELETE, null, () -> press(field));
    }

    private void press(TextField field) {
        fixes.beforeDelete(field);
        host.deletes(field);
        // On the Speak screen whole words are taken out, and no letters put back: not two spaces in their place.
        int space = host.layout() == KeyboardLayouts.VOICE && field.hasSelection()
                ? TextRules.spaceLeftOver(field.textBefore(1), field.textAfter(1)) : 0;
        if (space == 0) {
            field.deleteKey();
            return;
        }
        field.batch(() -> {
            field.commit("");
            if (space < 0) field.deleteBefore(1);
            else field.deleteAfter(1);
        });
    }

    /** Delete held: the last word before the cursor, with the spaces around it; or the selection. */
    void deleteWord(TextField field) {
        if (field.hasSelection()) {
            editor.change(field, EditHistory.Kind.HOLD, null, () -> press(field));
            return;
        }
        String before = field.textBefore(200);
        Matcher m = TextRules.LAST_WORD.matcher(before);
        if (before.isEmpty() || !m.find()) return;
        // A dictated word deleted whole: what's typed next may be its fix.
        fixes.wordDeleted(before.substring(m.start()).replaceAll("\\s+$", ""));
        host.deletesWord();
        editor.change(field, EditHistory.Kind.HOLD, null, () -> field.deleteBefore(before.length() - m.start()));
    }

    /** Send or Enter: the last word is finished. */
    void finishWord(TextField field) {
        learner.finished(field);
        fixes.finish(field, -1);
    }

    /** A dictation ({@code text}, in {@code language}) went in after {@code before}. */
    void dictated(TextField field, String before, String text, String language) {
        fixes.dictated(text, language);
        // Dictated words are your words too: counted for the suggestions.
        learner.dictated(before, text);
        suggester.dictated(field);
    }

    // --- Suggestions picked ------------------------------------------------------------

    /** A suggestion over the letters: it replaces the word being typed, then a space (one Undo step). */
    void pick(TextField field, String word) {
        boolean onSpeakScreen = host.layout() == KeyboardLayouts.VOICE;
        if (suggester.lettersTouched() != null && host.layout() == KeyboardLayouts.LETTERS) {
            replaceTouched(field, word, suggester.lettersTouched(), Metrics.Layout.LETTERS);
            return;
        }
        String typed = field.wordBeforeCursor();
        if (typed == null) return;
        CharSequence after = field.after(1);
        boolean spaceFollows = after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0));
        // The word as typed, picked on the left key over the space bar's word: a new word, offered for My words.
        String[] asTyped = null;
        if (!typed.isEmpty() && word.equals(typed) && words.fixesOnSpace() && host.suggestsOnLetters()) {
            String before = field.textBefore(120);
            asTyped = TextRules.contextWords(before.substring(0, Math.max(0, before.length() - typed.length())));
        }
        slip = null;
        // A next word: apart from the word before it.
        String text = typed.isEmpty() ? TextRules.nextWord(field.textBefore(1), word) : word;
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.SUGGESTION, () -> {
            fixes.beforeReplace(typed, word);
            if (!typed.isEmpty()) field.deleteBefore(typed.length());
            field.commit(text);
            // The word is finished: if it fixed a dictated word, the dictionary offer follows.
            fixes.beforeType(field, " ");
            if (!spaceFollows) field.commit(" ");
        });
        host.picked(onSpeakScreen ? Metrics.Layout.VOICE : Metrics.Layout.LETTERS,
                typed.isEmpty() ? Metrics.SuggestKind.NEXT
                        : suggester.fixes(word, onSpeakScreen) ? Metrics.SuggestKind.FIX
                        : Metrics.SuggestKind.COMPLETE);
        if (asTyped != null) fixes.offerNew(typed, asTyped, true);
    }

    /**
     * A suggestion in the Speak screen's reply keys: it replaces a misheard
     * word (and the "Add to my words?" offer follows), or comes next. One
     * Undo step; the word is learned.
     */
    void pickOnSpeakScreen(TextField field, String word) {
        if (suggester.speakTouched() != null) {
            replaceTouched(field, word, suggester.speakTouched(), Metrics.Layout.VOICE);
            return;
        }
        slip = null;
        if (suggester.finishesWord()) {
            // Finishing a word being written or corrected: as on the letters
            // (replaced with a space, one Undo step, the dictionary offer).
            pick(field, word);
            return;
        }
        String before = field.textBefore(120);
        String heard = suggester.heard();
        if (heard != null && suggester.isLastSpoken(before)) {
            String start = before.replaceAll("\\s+$", "");
            int spaces = before.length() - start.length();
            String heardStart = start.substring(0, start.length() - heard.length());
            learner.unlearn(heardStart, heard);
            editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.SUGGESTION, () -> {
                field.deleteBefore(heard.length() + spaces);
                putWord(field, word);
            });
            suggester.forgetSpoken();
            host.picked(Metrics.Layout.VOICE, Metrics.SuggestKind.SPOKEN);
            fixes.replaced(heardStart, heard, word);
            return;
        }
        String text = TextRules.nextWord(before, word);
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.SUGGESTION, () -> putWord(field, text));
        host.picked(Metrics.Layout.VOICE, Metrics.SuggestKind.NEXT);
    }

    private void putWord(TextField field, String word) {
        field.commit(word);
        learner.finished(field);
        field.commit(" ");
    }

    /**
     * A suggestion for a tapped or selected word: it takes the whole word's
     * place, in one Undo step; a dictated word replaced is taken back from
     * the learned counts, and "Add to my words?" may follow.
     */
    private void replaceTouched(TextField field, String word, TouchedWord t, Metrics.Layout layout) {
        // The keys may be a moment behind the cursor.
        if (!t.stillAt(field, true)) return;
        slip = null;
        boolean dictated = fixes.isDictated(t.word);
        if (dictated) learner.unlearn(t.before, t.word);
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.SUGGESTION, () -> {
            field.batch(() -> t.replace(field, word));
            learner.finished(field);
        });
        fixes.reset();
        suggester.forgetSpoken();
        host.picked(layout, Metrics.SuggestKind.SPOKEN);
        if (dictated) fixes.replaced(t.before, t.word, word);
    }
}
