package dev.notune.transcribe;

import android.view.inputmethod.EditorInfo;

import java.util.function.LongSupplier;

/**
 * "Add to my words?": sees when a dictated word is fixed ({@link TypingFix})
 * or a new one typed, and has it offered for the dictionary when
 * {@link FixedWords} says so. What is dictated is kept in memory only, never
 * stored or counted.
 */
final class WordFixes {
    private final TypingFix fix = new TypingFix();
    private final KnownWords words;
    private final WordLearner learner;
    private final LongSupplier clock;
    private final WordKeys.Host host;
    /** The language the field's dictations were in. */
    private String dictatedLanguage = "en";

    WordFixes(KnownWords words, WordLearner learner, LongSupplier clock, WordKeys.Host host) {
        this.words = words;
        this.learner = learner;
        this.clock = clock;
        this.host = host;
    }

    // --- What happens in the field ----------------------------------------------------

    /** Text the voice put in the field. */
    void dictated(String text, String language) {
        fix.noteDictation(text);
        dictatedLanguage = language;
    }

    /** Another field: its dictations are its own. */
    void clearField() {
        fix.clearField();
    }

    /** What is typed next has nothing to do with what was deleted. */
    void reset() {
        fix.reset();
    }

    /** This word was dictated into the field. */
    boolean isDictated(String word) {
        return fix.isDictated(word);
    }

    /** The keys have rested for a moment: a change of the cursor now is the user's. */
    boolean resting() {
        return fix.quiet(clock.getAsLong());
    }

    /** A character (or a selection) is deleted: dictated letters go to the fix, typed ones come off it. */
    void beforeDelete(TextField field) {
        fix.beforeDelete(field, clock.getAsLong());
    }

    /** A word is deleted whole: what's typed next may be its fix. */
    void wordDeleted(String word) {
        fix.startOver(word, clock.getAsLong());
    }

    /**
     * The typed letters are about to become {@code word} (a suggestion, the
     * space bar's fix): a fix under way records the word's letters instead,
     * so the offer sees the finished word.
     */
    void beforeReplace(String typed, String word) {
        fix.prepareForPick(typed, word, clock.getAsLong());
    }

    /**
     * A key typed: a letter adds to the fix; anything else (space, mark,
     * emoji, phrase) ends the word, which may then be offered for the
     * dictionary: a fix of dictated text, or a new word typed on the keys.
     */
    void beforeType(TextField field, String text) {
        if (fix.beforeType(field, text, clock.getAsLong())) {
            String typedWord = fix.takeTypedWord();
            learner.finished(field);
            // The space (or mark) goes in at the cursor, so what follows it is another word.
            if (!finish(field, -1, true)) offerTyped(field, typedWord);
        }
    }

    /** A mark typed at the cursor ends the word: learned, and offered as after a space. */
    void endWord(TextField field) {
        String typedWord = fix.endTypedWord();
        learner.finished(field);
        if (!finish(field, -1, true) && field != null) offerTyped(field, typedWord);
    }

    /** The field told a new cursor or selection. */
    void selectionChanged(TextField field, int oldStart, int newStart, int newEnd) {
        // The cursor moved without a key (a tap elsewhere): the next letters are another word.
        if (resting()) fix.moved();
        if (!fix.pending()) return;
        if (resting()) {
            // The cursor moved without a key (a tap elsewhere): the fixed word is finished.
            finish(field, oldStart);
        } else if (newStart == 0 && newEnd == 0 && field != null
                && field.textBefore(1).isEmpty() && field.textAfter(1).isEmpty()) {
            // The app sent the text with its own button and emptied the field.
            finish(field, oldStart);
        } else if (newStart == newEnd && field != null) {
            // The fix's own edit: keep the text as it now is.
            fix.snapshot(field);
        }
    }

    /** The app emptied its field and started it again: a fixed word just before still counts. */
    void fieldRestarted(TextField field) {
        if (fix.pending()) finish(field, 0);
    }

    // --- The offers -------------------------------------------------------------------

    /**
     * The word typed over dictated text is finished (a space, a mark, Send,
     * the cursor moving away): offer it, if {@link FixedWords#decide} says so,
     * in the language it was dictated in. {@code at} is
     * where the fix was made when the cursor has moved away since, else -1.
     */
    void finish(TextField field, int at) {
        finish(field, at, false);
    }

    /**
     * As above; {@code split} when a space or a mark typed at the cursor
     * ends the word: the text after the cursor is then a word of its own
     * ("shed|make" → "shared make" is the fix "shared", not "sharedmake").
     * True if the offer is showing.
     */
    private boolean finish(TextField field, int at, boolean split) {
        if (!host.canOffer() || field == null) {
            fix.reset();
            return false;
        }
        TypingFix.Finished done = fix.finish(field, at, split);
        if (done == null) return false;
        // The misheard word was counted with the dictation: take that back.
        if (done.before.endsWith(done.start)) {
            learner.unlearn(done.before.substring(0, done.before.length() - done.start.length()), done.heard);
        }
        FixedWords.Offer offer = FixedWords.decide(words.lookup(), done.word, done.heard, dictatedLanguage,
                done.nameLike());
        if (offer == null) return false;
        host.offer(offer);
        return true;
    }

    /** A dictated word ({@code heard}, after {@code before}) was replaced whole by {@code word}: offered if new. */
    void replaced(String before, String heard, String word) {
        if (!host.canOffer()) return;
        boolean nameLike = Character.isUpperCase(word.codePointAt(0)) && !TextRules.atSentenceStart(before);
        FixedWords.Offer offer = FixedWords.decide(words.lookup(), word, heard, dictatedLanguage, nameLike);
        if (offer != null) host.offer(offer);
    }

    /**
     * A word typed letter by letter was just finished ({@code typedWord},
     * still right before the cursor): offered for the dictionary if the
     * word list and your words don't have it (see {@link FixedWords#typedWord}).
     */
    private void offerTyped(TextField field, String typedWord) {
        if (typedWord == null || typedWord.isEmpty() || !host.canOffer() || !host.suggestsOnLetters()) return;
        EditorInfo info = host.info();
        if (info == null || FieldKind.isRawDictationField(info) || FieldKind.isWebAddressField(info)
                || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
            return;
        }
        if (!typedWord.equals(field.wordBeforeCursor())) return;
        String before = field.textBefore(120);
        offerNew(typedWord,
                TextRules.contextWords(before.substring(0, Math.max(0, before.length() - typedWord.length()))),
                false);
    }

    /**
     * Offers {@code word} for My words if the word list and your words don't
     * have it ({@link FixedWords#typedWord}); {@code chosen}: picked as typed
     * on the bar's left key, so even if it looks like a slip.
     */
    void offerNew(String word, String[] context, boolean chosen) {
        WordSuggest list = words.list();
        LearnedWords learned = words.learned();
        if (list == null || learned == null || !host.canOffer()) return;
        FixedWords.Offer offer;
        synchronized (learned) {
            offer = FixedWords.typedWord(words.lookup(), list, context[0], context[1], word, words.letters(),
                    words.mine(), words.counts(), learned.hiddenNorms(), words.language(), chosen);
        }
        if (offer != null) host.offer(offer);
    }
}
