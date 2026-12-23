package dev.notune.transcribe;

/**
 * Two texts to choose from, side by side (A and B), as each arrives. On the
 * keyboard: {@link AbPanel}, over the keys.
 */
interface AbView {
    /**
     * What is compared: Auto Fix's two instructions, or ({@code
     * transcription}) two speech models' texts, {@code nameA} and {@code nameB}
     * on their cards. Set before {@link #show}.
     */
    void use(boolean transcription, String nameA, String nameB);

    /** Opens it: A is being written, B waits. */
    void show();

    /**
     * A text arrived, with the model's time, or null text if there is none.
     * {@code noChange}: it is the field's text as it is.
     */
    void setResult(boolean b, String text, double secs, boolean noChange);

    /** Both are the same: one card, with both times. */
    void showSame(double secsA, double secsB);

    /** Both leave the text as it is: nothing to pick. */
    void showNoEdit(double secsA, double secsB);

    /** The picked one went in. */
    void showApplied(boolean b, boolean same);

    /** One that changes nothing was picked: the field keeps its text. */
    void showKept(boolean b);

    /** The field's text changed meanwhile: nothing went in. */
    void showChanged();

    void hide();
}
