package dev.notune.transcribe;

import java.util.List;

/**
 * The words the keyboard goes by, for the language on the key: its word
 * list, the words learned from you, your dictionary, its letters. The
 * keyboard's are {@link PhoneWords}; the JVM tests have their own.
 */
interface KnownWords {
    /** The language on the key ("fr"). */
    String language();

    /** The word list's language, or null when the language on the key has none. */
    String listLanguage();

    /** The word list ({@link #listLanguage}); null when there is none, or it is still loading. */
    WordSuggest list();

    /** The words learned from you; null while they load. */
    LearnedWords learned();

    /** Some of them changed: they are to be kept. */
    void learnedChanged();

    /** Your dictionary's words (My words). */
    List<String> mine();

    /** Your dictionary, the words you said no to, and the common words. */
    FixedWords.Lookup lookup();

    /** The letters of the language on the key: slips of the finger are judged by them. */
    KeyLayout letters();

    /** "Learn the words I write" is on. */
    boolean learns();

    /** "Fix on space" is on. */
    boolean fixesOnSpace();

    /** Your counts for the word list's language, or null when nothing is learned. Holding {@link #learned}'s lock. */
    default LearnedWords.Data counts() {
        return learns() ? learned().data(listLanguage()) : null;
    }
}
