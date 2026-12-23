package dev.notune.transcribe;

import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * The words the keys suggest: over the letters (the word being typed, or the
 * next one) and on the Speak screen's reply keys (also other words for the
 * last one dictated), or other words for one that is tapped or selected.
 * In three parts, as the word lists take a moment: {@link #read} what the
 * field has, {@link #work} the words out (off the main thread), and
 * {@link #show} them, which is when they become what a tap picks.
 */
final class Suggester {
    private static final String TAG = "Suggester";

    private final KnownWords words;

    // What the keys show now, and for which word.
    private List<WordSuggest.Suggestion> letters = Collections.emptyList();
    private List<WordSuggest.Suggestion> speak = Collections.emptyList();
    /** The misheard word the Speak screen's keys offer others for (null: none). */
    private String heard;
    /** The word being written or corrected before the cursor, when the Speak screen's keys finish it. */
    private String speakTyped;
    /** The word tapped or selected that the letters' bar, or the Speak screen, offers other words for. */
    private TouchedWord lettersTouched;
    private TouchedWord speakTouched;
    /** The last dictation's last word, and the text before the cursor right after it. */
    private String[] lastSpoken;

    Suggester(KnownWords words) {
        this.words = words;
    }

    /** What one list needs (read on the main thread) and what was found. */
    static final class Job {
        /** The words are still loading: try again shortly. */
        boolean waiting;
        /** The list is worked out for the letters' bar, for the Speak screen. */
        boolean letters;
        boolean speak;

        private WordSuggest list;
        private LearnedWords learned;
        private String language;
        private boolean learn;
        private List<String> mine;
        private Set<String> hidden;
        private KeyLayout layout;
        // The letters' bar: the word being typed ("" after a space) and the two words before.
        private String typed = "";
        private String[] context;
        private boolean capital;
        // The word after the cursor, when typing in the middle of a sentence (else null).
        private String next;
        // Fix on space: the middle key shows what the space bar puts in.
        private boolean fixOnSpace;
        private boolean nameLike;
        // The Speak screen's keys: how many, the last dictated word if unchanged, the word before the cursor.
        private int keys;
        private String heard;
        private String[] heardContext;
        private String speakWord;
        private String[] speakContext;
        // A word tapped or selected: other words for it (letters' bar, Speak screen).
        private TouchedWord lettersTouched;
        private TouchedWord speakTouched;
        // The field takes a capital at a sentence's start.
        private boolean capitals;
        // Found:
        private List<WordSuggest.Suggestion> lettersList = Collections.emptyList();
        private List<WordSuggest.Suggestion> speakList = Collections.emptyList();
        private String speakHeard;
        private String speakTyped;

        /** What the letters' bar shows, and which of them fix a slip. */
        final List<String> letterWords = new ArrayList<>();
        final List<Boolean> letterFixes = new ArrayList<>();
        /** What the Speak screen's keys show, and which of them fix a word. */
        final List<String> speakWords = new ArrayList<>();
        final List<Boolean> speakFixes = new ArrayList<>();
    }

    /**
     * What the field has now, for the words over the letters
     * ({@code wantLetters}) or on the Speak screen ({@code wantSpeak}, on
     * {@code speakKeys} keys). {@code capitals}: the field takes a capital at
     * a sentence's start. {@code resting}: no key was used just now.
     */
    Job read(TextField field, boolean wantLetters, boolean wantSpeak, int speakKeys, boolean capitals,
             boolean resting) {
        Job job = new Job();
        if (field == null || words.listLanguage() == null || !wantLetters && !wantSpeak) return job;
        WordSuggest list = words.list();
        LearnedWords learned = words.learned();
        if (list == null || learned == null) {
            job.waiting = true;
            return job;
        }
        job.list = list;
        job.learned = learned;
        job.language = words.listLanguage();
        job.learn = words.learns();
        job.mine = new ArrayList<>(words.mine());
        job.hidden = learned.hiddenNorms();
        job.layout = words.letters();
        job.capitals = capitals;
        job.keys = speakKeys;
        String before = field.textBefore(120);
        String word = field.wordBeforeCursor();
        CharSequence sel = field.selected();
        String selected = sel == null ? null : sel.toString();
        String after = field.textAfter(64);
        job.next = WordSuggest.wordAfter(after);
        if (wantLetters && word != null) {
            job.letters = true;
            job.typed = word;
            String upTo = before.substring(0, Math.max(0, before.length() - word.length()));
            job.context = TextRules.contextWords(upTo);
            // After a space, or at the start: next words, with a capital at a sentence's start.
            job.capital = word.isEmpty() && capitals && TextRules.atSentenceStart(field.textBefore(200));
            job.fixOnSpace = words.fixesOnSpace();
            job.nameLike = !word.isEmpty() && Character.isUpperCase(word.codePointAt(0))
                    && !TextRules.atSentenceStart(upTo);
        } else if (wantLetters) {
            // Inside a word, or a word selected: other words for it.
            job.lettersTouched = TouchedWord.find(before, selected, after, false);
            job.letters = job.lettersTouched != null;
        }
        // The Speak screen: a word tapped (also at its end, unless it is being
        // written or corrected there, or was just dictated) or selected.
        boolean nothingSelected = selected == null || selected.isEmpty();
        boolean justDictated = isLastSpoken(before) && nothingSelected;
        if (wantSpeak && !justDictated) job.speakTouched = TouchedWord.find(before, selected, after, resting);
        if (job.speakTouched != null) {
            job.speak = true;
        } else if (wantSpeak && nothingSelected && !TextRules.atSentenceStart(before)) {
            job.speak = true;
            if (justDictated) {
                String trimmed = before.replaceAll("\\s+$", "");
                job.heard = lastSpoken[0];
                job.heardContext = TextRules.contextWords(
                        trimmed.substring(0, trimmed.length() - lastSpoken[0].length()));
            }
            job.speakWord = word;
            String upTo = word == null || word.isEmpty() ? before
                    : before.substring(0, before.length() - word.length());
            job.speakContext = TextRules.contextWords(upTo);
        }
        return job;
    }

    /** Works the lists out (on any thread), while the learned words hold still. */
    static void work(Job job) {
        if (!job.letters && !job.speak) return;
        try {
            synchronized (job.learned) {
                LearnedWords.Data counts = job.learn ? job.learned.data(job.language) : null;
                if (job.lettersTouched != null) {
                    job.lettersList = others(job, job.lettersTouched, WordSuggest.SHOWN, counts);
                } else if (job.letters) {
                    job.lettersList = job.typed.isEmpty()
                            ? job.list.next(job.context[0], job.context[1], job.next, WordSuggest.SHOWN, job.mine,
                                    counts, job.hidden)
                            : job.list.typing(job.context[0], job.context[1], job.typed, job.next, job.layout,
                                    job.mine, counts, job.hidden, WordSuggest.SHOWN);
                    if (job.fixOnSpace && !job.typed.isEmpty()) {
                        job.lettersList = SpaceFix.spaceFirst(job.lettersList, job.typed, SpaceFix.spaceWord(job.list,
                                job.context[0], job.context[1], job.typed, job.next, job.layout, job.mine, counts,
                                job.hidden, job.nameLike));
                    }
                }
                if (job.speakTouched != null) {
                    job.speakList = others(job, job.speakTouched, job.keys, counts);
                } else if (job.speak) {
                    job.speakList = speakWords(job, counts);
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Suggestions failed", e);
            job.lettersList = Collections.emptyList();
            job.speakList = Collections.emptyList();
        }
    }

    /** Other words for one that is tapped or selected. */
    private static List<WordSuggest.Suggestion> others(Job job, TouchedWord t, int n, LearnedWords.Data counts) {
        String[] c = TextRules.contextWords(t.before);
        return job.list.touched(c[0], c[1], t.word, t.next(), job.layout, n, job.mine, counts, job.hidden);
    }

    private static List<WordSuggest.Suggestion> speakWords(Job job, LearnedWords.Data counts) {
        if (job.heard != null) {
            // Right after a dictation: other words for its last word, if it looks misheard.
            List<WordSuggest.Suggestion> list = job.list.spoken(job.heardContext[0], job.heardContext[1], job.heard,
                    job.keys, job.mine, counts, job.hidden);
            if (!list.isEmpty()) {
                job.speakHeard = job.heard;
                return list;
            }
        }
        if (job.speakWord != null && !job.speakWord.isEmpty()) {
            // A word being written or corrected (letters deleted): finish or fix it,
            // as on the letters.
            job.speakTyped = job.speakWord;
            return job.list.typing(job.speakContext[0], job.speakContext[1], job.speakWord, job.next, job.layout,
                    job.mine, counts, job.hidden, job.keys);
        }
        return job.list.next(job.speakContext[0], job.speakContext[1], job.next, job.keys, job.mine, counts,
                job.hidden);
    }

    /** What was found is what the keys show from now on, and what a tap picks: {@code job}'s words, as written. */
    void show(Job job) {
        letters = job.lettersList;
        lettersTouched = job.lettersList.isEmpty() ? null : job.lettersTouched;
        for (WordSuggest.Suggestion s : job.lettersList) {
            String word = TextRules.caseLike(s.word, lettersTouched != null ? lettersTouched.word : job.typed);
            boolean capital = job.capital || startsSentence(lettersTouched, job.capitals);
            job.letterWords.add(capital ? TextRules.upperFirst(word) : word);
            job.letterFixes.add(s.fix);
        }
        speak = job.speakList;
        heard = job.speakHeard;
        speakTyped = job.speakTyped;
        speakTouched = job.speakList.isEmpty() ? null : job.speakTouched;
        String along = speakTouched != null ? speakTouched.word : heard != null ? heard : speakTyped;
        for (WordSuggest.Suggestion s : job.speakList) {
            String word = along != null ? TextRules.caseLike(s.word, along) : s.word;
            job.speakWords.add(startsSentence(speakTouched, job.capitals) ? TextRules.upperFirst(word) : word);
            job.speakFixes.add(speakTouched != null || heard != null || speakTyped != null && s.fix);
        }
    }

    /** True for a touched word at a sentence's start, in a field that takes capitals there. */
    private static boolean startsSentence(TouchedWord t, boolean capitals) {
        return t != null && capitals && TextRules.atSentenceStart(t.before);
    }

    // --- What the keys show ------------------------------------------------------------

    /** The word tapped or selected that the letters' bar offers other words for, or null. */
    TouchedWord lettersTouched() {
        return lettersTouched;
    }

    /** The same for the Speak screen's keys. */
    TouchedWord speakTouched() {
        return speakTouched;
    }

    /** The misheard word the Speak screen's keys offer others for, or null. */
    String heard() {
        return heard;
    }

    /** The Speak screen's keys finish a word being written or corrected. */
    boolean finishesWord() {
        return speakTyped != null && heard == null;
    }

    /** True if {@code word} was shown as fixing a slip (rather than finishing the word). */
    boolean fixes(String word, boolean onSpeakScreen) {
        String n = WordSuggest.norm(word.trim());
        for (WordSuggest.Suggestion s : onSpeakScreen ? speak : letters) {
            if (WordSuggest.norm(s.word).equals(n) || n.endsWith(WordSuggest.norm(s.word))) return s.fix;
        }
        return false;
    }

    // --- The last word dictated ---------------------------------------------------------

    /** A dictation just went in: its last word may be misheard. */
    void dictated(TextField field) {
        lastSpoken = null;
        CharSequence b = field.before(120);
        if (b == null) return;
        String before = b.toString();
        Matcher m = TextRules.TYPED_WORD.matcher(before.replaceAll("\\s+$", ""));
        if (m.find()) lastSpoken = new String[]{m.group(), before};
    }

    /** The text before the cursor ends with it, as it was dictated. */
    boolean isLastSpoken(String before) {
        return lastSpoken != null && lastSpoken[1].equals(before);
    }

    void forgetSpoken() {
        lastSpoken = null;
    }

    // --- Fix on space ------------------------------------------------------------------

    /**
     * What the space bar puts in place of {@code typed}, the word before
     * the cursor ({@link SpaceFix#spaceWord}); null to leave it. The bar's
     * middle key shows the same ({@link SpaceFix#spaceFirst}).
     * Worked out now, so a space typed right after the last letter doesn't
     * miss the fix while the bar's list is still on its way.
     */
    WordSuggest.Suggestion spaceWord(TextField field, String typed) {
        if (typed == null || typed.isEmpty()) return null;
        WordSuggest list = words.list();
        LearnedWords learned = words.learned();
        // Still loading: no fix rather than a fix of one of your own words.
        if (list == null || learned == null) return null;
        String before = field.textBefore(120);
        String upTo = before.endsWith(typed) ? before.substring(0, before.length() - typed.length()) : before;
        String[] context = TextRules.contextWords(upTo);
        boolean nameLike = Character.isUpperCase(typed.codePointAt(0)) && !TextRules.atSentenceStart(upTo);
        String next = WordSuggest.wordAfter(field.textAfter(64));
        synchronized (learned) {
            return SpaceFix.spaceWord(list, context[0], context[1], typed, next, words.letters(), words.mine(),
                    words.counts(), learned.hiddenNorms(), nameLike);
        }
    }
}
