package dev.notune.transcribe;

import android.view.inputmethod.EditorInfo;

import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;

/**
 * Learns the words you write and dictate, with the words before them, for
 * the suggestions ({@link LearnedWords} counts and keeps them): which text
 * is a word, once each, and only in fields meant for it.
 */
final class WordLearner {
    private final KnownWords words;
    private final Supplier<EditorInfo> info;
    /** The text before the cursor when a word was last learned: each word counts once. */
    private String lastLearned;

    /** @param info what the field the keyboard is in asks of keyboards */
    WordLearner(KnownWords words, Supplier<EditorInfo> info) {
        this.words = words;
        this.info = info;
    }

    /** Words are learned here: the setting, a language with a word list, and a field that allows it. */
    private boolean allowed() {
        return words.learns() && words.listLanguage() != null && FieldKind.learnsWords(info.get());
    }

    /** A word just finished (a space, a mark, Send, a suggestion): counted, with the words before it. */
    void finished(TextField field) {
        if (field == null || !allowed()) return;
        CharSequence b = field.before(120);
        if (b == null) return;
        String before = b.toString();
        if (before.equals(lastLearned)) return;
        Matcher m = TextRules.ANY_WORD.matcher(before);
        String word = null;
        int start = 0;
        while (m.find()) {
            if (m.end() == before.length()) {
                word = m.group();
                start = m.start();
            }
        }
        if (word == null) return;
        lastLearned = before;
        String[] context = TextRules.contextWords(before.substring(0, start));
        learn(context[0], context[1], word);
    }

    /** A dictation's words, after the text that was before it. */
    void dictated(String before, String text) {
        if (!allowed()) return;
        String[] context = TextRules.contextWords(before);
        String p2 = context[0];
        String p1 = context[1];
        Matcher m = TextRules.WORD_OR_END.matcher(text);
        while (m.find()) {
            if (m.group(2) != null) {
                p2 = "";
                p1 = "^";
                continue;
            }
            learn(p2, p1, m.group(1));
            p2 = p1;
            p1 = LearnedWords.lower(m.group(1));
        }
    }

    private void learn(String p2, String p1, String word) {
        String language = words.listLanguage();
        LearnedWords learned = words.learned();
        if (language == null || learned == null) return;
        WordSuggest list = words.list();
        List<String> mine = words.mine();
        learned.learn(language, p2, p1, word, "^".equals(p1), w -> {
            if (list != null && list.knows(w)) return true;
            for (String d : mine) if (d.equalsIgnoreCase(w)) return true;
            return false;
        });
        words.learnedChanged();
    }

    /** A dictated word replaced: its count (and pair and triple) from the dictation is taken back. */
    void unlearn(String before, String heard) {
        if (heard == null || heard.trim().isEmpty() || heard.trim().contains(" ")) return;
        String language = words.listLanguage();
        LearnedWords learned = words.learned();
        if (language == null || learned == null || !words.learns()) return;
        String[] context = TextRules.contextWords(before);
        learned.unlearn(language, context[0], context[1], heard.trim());
        words.learnedChanged();
    }
}
