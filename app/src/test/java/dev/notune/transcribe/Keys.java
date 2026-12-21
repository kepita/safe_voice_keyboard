package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The keyboard as the tests use it: each key does what RustInputMethodService
 * does with {@link TypingFix}, {@link SpaceFix} and {@link FixedWords}, on a
 * {@link FakeField}, and the offers it would show are kept in
 * {@link #offers}. Time moves on by itself (a key every 150 ms).
 */
final class Keys {
    final FakeField field = new FakeField();
    final TypingFix fix = new TypingFix();
    final List<FixedWords.Offer> offers = new ArrayList<>();
    final Dictionary.Data dictionary = new Dictionary.Data();
    final List<String> no = new ArrayList<>();
    final LearnedWords learned = new LearnedWords();
    /** The voice model and the word list: "en" or "fr". */
    final String language;
    final KeyLayout qwerty;
    boolean fixOnSpace;
    private long now = 10_000;

    private static final Pattern TYPED_WORD = Pattern.compile("\\p{L}[\\p{L}'\u2019-]*$");
    private static final Pattern LAST_WORD = Pattern.compile("\\s*\\S+\\s*$");

    Keys(String language) {
        this.language = language;
        this.qwerty = "en".equals(language) ? KeyLayout.QWERTY : KeyLayout.AZERTY;
    }

    final FixedWords.Lookup lookup = new FixedWords.Lookup() {
        @Override
        public Dictionary.Data dictionary() {
            return dictionary;
        }

        @Override
        public boolean excluded(String word) {
            for (String w : no) if (Dictionary.key(w).equals(Dictionary.key(word))) return true;
            return false;
        }

        @Override
        public boolean common(String language, String phrase) {
            return TestData.isCommon(language, phrase);
        }
    };

    /** The last offer, or null. */
    FixedWords.Offer offer() {
        return offers.isEmpty() ? null : offers.get(offers.size() - 1);
    }

    String text() {
        return field.text();
    }

    private void tick(long ms) {
        now += ms;
    }

    /** The app's selection update right after a key: the fix keeps the text as it now is. */
    private void selectionUpdate(int oldSel) {
        if (fix.quiet(now)) fix.moved();
        if (fix.pending()) {
            if (fix.quiet(now)) {
                finishFix(oldSel, false);
            } else if (field.cursor() == 0 && field.text().isEmpty()) {
                finishFix(oldSel, false);
            } else {
                fix.snapshot(field);
            }
        }
    }

    // --- What the keyboard does -------------------------------------------------------

    /** A dictation, as the voice puts it in the field. */
    Keys dictate(String text) {
        tick(2000);
        int old = field.cursor();
        field.commit(text);
        fix.noteDictation(text);
        learnText(text);
        selectionUpdate(old);
        return this;
    }

    /** Keys typed one by one (letters, spaces, marks). */
    Keys type(String keys) {
        for (int i = 0; i < keys.length(); ) {
            int cp = keys.codePointAt(i);
            key(new String(Character.toChars(cp)));
            i += Character.charCount(cp);
        }
        return this;
    }

    /** One key: commitKey. */
    Keys key(String text) {
        tick(150);
        int old = field.cursor();
        if (" ".equals(text) && fixOnSpace) {
            String typed = wordBeforeCursor();
            WordSuggest.Suggestion slip = spaceFix(typed);
            if (slip != null) {
                String fixed = RustInputMethodService.caseLike(slip.word, typed);
                fix.prepareForPick(typed, fixed, now);
                field.deleteBefore(typed.length());
                field.commit(fixed);
                beforeType(text);
                field.commit(text);
                selectionUpdate(old);
                return this;
            }
        }
        beforeType(text);
        field.commit(text);
        selectionUpdate(old);
        return this;
    }

    /** fixBeforeType. */
    private void beforeType(String text) {
        if (fix.beforeType(field, text, now)) {
            String typedWord = fix.takeTypedWord();
            learnFinishedWord();
            if (!finishFix(-1, true)) offerTypedWord(typedWord);
        }
    }

    /** The Delete key. */
    Keys delete(int times) {
        for (int i = 0; i < times; i++) {
            tick(150);
            int old = field.cursor();
            fix.beforeDelete(field, now);
            field.deleteKey();
            selectionUpdate(old);
        }
        return this;
    }

    /** Holding Delete: the last word, with the spaces around it. */
    Keys holdDelete() {
        tick(600);
        int old = field.cursor();
        String before = field.before(200).toString();
        Matcher m = LAST_WORD.matcher(before);
        if (m.find()) {
            fix.startOver(before.substring(m.start()).replaceAll("\\s+$", ""), now);
            field.deleteBefore(before.length() - m.start());
        }
        selectionUpdate(old);
        return this;
    }

    /** The user selects text (a long press), some time after the last key. */
    Keys select(String part) {
        tick(1500);
        int old = field.cursor();
        int at = field.text().lastIndexOf(part);
        if (at < 0) throw new IllegalArgumentException(part);
        field.select(at, at + part.length());
        selectionUpdate(old);
        return this;
    }

    /** The user taps elsewhere in the text, some time after the last key. */
    Keys tapAt(int at) {
        tick(1500);
        int old = field.cursor();
        field.moveCursor(at);
        selectionUpdate(old);
        return this;
    }

    /** A suggestion tapped (letters, or the Speak screen finishing a word): pickSuggestion. */
    Keys pick(String word) {
        tick(300);
        int old = field.cursor();
        String typed = wordBeforeCursor();
        String[] asTyped = null;
        if (fixOnSpace && !typed.isEmpty() && word.equals(typed)) {
            String b = field.before(120).toString();
            asTyped = RustInputMethodService.contextWords(b.substring(0, b.length() - typed.length()));
        }
        fix.prepareForPick(typed, word, now);
        if (!typed.isEmpty()) field.deleteBefore(typed.length());
        field.commit(word);
        beforeType(" ");
        field.commit(" ");
        selectionUpdate(old);
        if (asTyped != null) {
            FixedWords.Offer o = FixedWords.typedWord(lookup, TestData.words(language), asTyped[0], asTyped[1],
                    typed, qwerty, myWords(), learned.data(language), learned.hiddenNorms(), language, true);
            if (o != null) offers.add(o);
        }
        return this;
    }

    /** The send key of the keyboard: pressEnter. */
    Keys enter() {
        tick(300);
        learnFinishedWord();
        finishFix(-1, false);
        return this;
    }

    /** The app's own Send button: it empties the field. */
    Keys appSends() {
        tick(300);
        int old = field.cursor();
        field.clear();
        selectionUpdate(old);
        return this;
    }

    // --- Inside the keyboard ---------------------------------------------------------

    /** finishFixWord. */
    private boolean finishFix(int at, boolean split) {
        TypingFix.Finished done = fix.finish(field, at, split);
        if (done == null) return false;
        FixedWords.Offer o = FixedWords.decide(lookup, done.word, done.heard, language, done.nameLike());
        if (o == null) return false;
        offers.add(o);
        return true;
    }

    /** offerTypedWord. */
    private void offerTypedWord(String typedWord) {
        if (typedWord.isEmpty() || !typedWord.equals(wordBeforeCursor())) return;
        String before = field.before(120).toString();
        String[] context = RustInputMethodService.contextWords(
                before.substring(0, before.length() - typedWord.length()));
        FixedWords.Offer o = FixedWords.typedWord(lookup, TestData.words(language), context[0], context[1],
                typedWord, qwerty, myWords(), learned.data(language), learned.hiddenNorms(), language);
        if (o != null) offers.add(o);
    }

    private WordSuggest.Suggestion spaceFix(String typed) {
        if (typed == null || typed.isEmpty()) return null;
        String before = field.before(120).toString();
        String upTo = before.substring(0, before.length() - typed.length());
        String[] context = RustInputMethodService.contextWords(upTo);
        boolean nameLike = Character.isUpperCase(typed.codePointAt(0)) && !RustInputMethodService.atSentenceStart(upTo);
        return SpaceFix.spaceWord(TestData.words(language), context[0], context[1], typed, qwerty, myWords(),
                learned.data(language), learned.hiddenNorms(), nameLike);
    }

    private String lastLearned;

    private void learnFinishedWord() {
        String before = field.before(120).toString();
        if (before.equals(lastLearned)) return;
        Matcher m = Pattern.compile("[\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*").matcher(before);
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
        String[] c = RustInputMethodService.contextWords(before.substring(0, start));
        WordSuggest data = TestData.words(language);
        learned.learn(language, c[0], c[1], word, "^".equals(c[1]), data::knows);
    }

    private void learnText(String text) {
        Matcher m = Pattern.compile("[\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*").matcher(text);
        WordSuggest data = TestData.words(language);
        while (m.find()) learned.learn(language, null, null, m.group(), false, data::knows);
    }

    private List<String> myWords() {
        List<String> out = new ArrayList<>();
        for (Dictionary.Word w : dictionary.words) out.add(w.word);
        return out.isEmpty() ? Collections.emptyList() : out;
    }

    /** The word right before the cursor ("" if none); null with a selection or inside a word. */
    String wordBeforeCursor() {
        CharSequence selected = field.selected();
        if (selected != null && selected.length() > 0) return null;
        CharSequence after = field.after(1);
        if (after.length() > 0 && Character.isLetterOrDigit(after.charAt(0))) return null;
        Matcher m = TYPED_WORD.matcher(field.before(48));
        return m.find() ? m.group() : "";
    }
}
