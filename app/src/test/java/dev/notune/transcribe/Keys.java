package dev.notune.transcribe;

import android.text.InputType;
import android.view.inputmethod.EditorInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * The keyboard as the tests use it: the app's own classes
 * ({@link WordKeys}, {@link WordFixes}, {@link WordLearner},
 * {@link Suggester}, {@link FieldEditor}) on a {@link FakeField}, with the
 * app's word lists and a dictionary and learned words of its own. The
 * offers it would show are kept in {@link #offers}, what it would count in
 * {@link #counted} and {@link #picked}. Time moves on by itself (a key
 * every 150 ms), and the app reports each change of the cursor, as Android
 * does.
 */
final class Keys implements KnownWords, WordKeys.Host {
    final FakeField field;
    /** What the field asks of keyboards: ordinary text. */
    final EditorInfo info = new EditorInfo();
    final List<FixedWords.Offer> offers = new ArrayList<>();
    final Dictionary.Data dictionary = new Dictionary.Data();
    final List<String> no = new ArrayList<>();
    final LearnedWords learned = new LearnedWords();
    final List<Metrics.Edit> counted = new ArrayList<>();
    /** Each suggestion picked: "LETTERS COMPLETE". */
    final List<String> picked = new ArrayList<>();
    /** The language on the key. */
    final String language;
    boolean fixOnSpace;
    boolean learns = true;
    /** The word lists are still loading. */
    boolean loading;
    /** The layout showing: the letters, or the Speak screen. */
    int layout = KeyboardLayouts.LETTERS;
    private long now = 10_000;

    final FieldEditor editor = new FieldEditor(() -> now, counted::add);
    final WordKeys keys = new WordKeys(this, editor, () -> now, this);

    Keys(String language) {
        this(language, "");
    }

    /** In a field with this text, the cursor at its end. */
    Keys(String language, String text) {
        this.language = language;
        field = new FakeField(text);
        info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    }

    // --- KnownWords -------------------------------------------------------------------

    @Override
    public String language() {
        return language;
    }

    @Override
    public String listLanguage() {
        return "en".equals(language) || "fr".equals(language) ? language : null;
    }

    @Override
    public WordSuggest list() {
        return loading || listLanguage() == null ? null : TestData.words(language);
    }

    @Override
    public LearnedWords learned() {
        return loading ? null : learned;
    }

    @Override
    public void learnedChanged() { }

    @Override
    public List<String> mine() {
        List<String> out = new ArrayList<>();
        for (Dictionary.Word w : dictionary.words) out.add(w.word);
        return out;
    }

    @Override
    public KeyLayout letters() {
        return "fr".equals(language) ? KeyLayout.AZERTY : KeyLayout.QWERTY;
    }

    @Override
    public boolean learns() {
        return learns;
    }

    @Override
    public boolean fixesOnSpace() {
        return fixOnSpace;
    }

    @Override
    public FixedWords.Lookup lookup() {
        return new FixedWords.Lookup() {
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
    }

    // --- WordKeys.Host ----------------------------------------------------------------

    @Override
    public EditorInfo info() {
        return info;
    }

    @Override
    public int layout() {
        return layout;
    }

    @Override
    public boolean suggestsOnLetters() {
        return layout == KeyboardLayouts.LETTERS && FieldKind.suggestsWords(info);
    }

    @Override
    public boolean canOffer() {
        return true;
    }

    @Override
    public void offer(FixedWords.Offer offer) {
        offers.add(offer);
    }

    @Override
    public void deletes(TextField field) {
        counted.add(Metrics.Edit.DELETE);
    }

    @Override
    public void deletesWord() {
        counted.add(Metrics.Edit.DELETE);
    }

    @Override
    public void picked(Metrics.Layout layout, Metrics.SuggestKind kind) {
        picked.add(layout + " " + kind);
    }

    // --- What the tests see -----------------------------------------------------------

    /** The last offer, or null. */
    FixedWords.Offer offer() {
        return offers.isEmpty() ? null : offers.get(offers.size() - 1);
    }

    String text() {
        return field.text();
    }

    /** Works out what the keys show now (the letters' bar or the Speak screen's keys), and shows it. */
    Suggester.Job suggest() {
        boolean here = FieldKind.suggestsWords(info);
        Suggester.Job job = keys.suggester.read(field, here && layout == KeyboardLayouts.LETTERS,
                here && layout == KeyboardLayouts.VOICE, 6, FieldKind.capitalsField(info), keys.fixes.resting());
        Suggester.work(job);
        keys.suggester.show(job);
        return job;
    }

    /** The words on the keys now. */
    List<String> shown() {
        Suggester.Job job = suggest();
        return layout == KeyboardLayouts.LETTERS ? job.letterWords : job.speakWords;
    }

    // --- What the user does -----------------------------------------------------------

    /** Does something after {@code ms}; the app then reports where the cursor is, if it moved. */
    private Keys after(long ms, Runnable act) {
        now += ms;
        int start = field.start();
        int end = field.cursor();
        act.run();
        if (field.start() != start || field.cursor() != end) {
            keys.fixes.selectionChanged(field, start, field.start(), field.cursor());
        }
        return this;
    }

    /** A dictation, as the voice puts it in the field. */
    Keys dictate(String text) {
        return after(2000, () -> {
            String before = field.textBefore(120);
            editor.step(field, null, () -> field.commit(text));
            keys.dictated(field, before, text, language);
        });
    }

    /** Keys typed one by one (letters, spaces, marks). */
    Keys type(String text) {
        text.codePoints().forEach(cp ->
                after(150, () -> keys.type(field, new String(Character.toChars(cp)))));
        return this;
    }

    /** The Delete key. */
    Keys delete(int times) {
        for (int i = 0; i < times; i++) after(150, () -> keys.delete(field));
        return this;
    }

    /** Holding Delete: the last word, with the spaces around it. */
    Keys holdDelete() {
        return after(600, () -> keys.deleteWord(field));
    }

    /** The user selects text (a long press), some time after the last key. */
    Keys select(String part) {
        int at = field.text().lastIndexOf(part);
        if (at < 0) throw new IllegalArgumentException(part);
        return after(1500, () -> field.select(at, at + part.length()));
    }

    /** The user taps elsewhere in the text, some time after the last key. */
    Keys tapAt(int at) {
        return after(1500, () -> field.moveCursor(at));
    }

    /** A suggestion tapped, on the letters' bar or the Speak screen's keys. */
    Keys pick(String word) {
        suggest();
        return after(300, () -> {
            if (layout == KeyboardLayouts.LETTERS) keys.pick(field, word);
            else keys.pickOnSpeakScreen(field, word);
        });
    }

    /** The Speak screen, in place of the letters. */
    Keys speakScreen() {
        layout = KeyboardLayouts.VOICE;
        return this;
    }

    /** The keyboard's Send. */
    Keys enter() {
        return after(300, () -> keys.finishWord(field));
    }

    /** The app's own Send button: it empties the field. */
    Keys appSends() {
        return after(300, field::clear);
    }

    /** The keyboard's Undo. */
    Keys undo() {
        return after(300, () -> {
            if (editor.undo(field, false)) keys.fixes.reset();
        });
    }
}
