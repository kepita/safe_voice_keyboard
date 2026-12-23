package dev.notune.transcribe;

import java.util.Set;
import java.util.function.Supplier;

/**
 * A text for the language model to work on, as it was when the key was
 * tapped: the selection, or else the whole text of the field. Auto Fix and
 * voice edit are both this; {@link TextJobRunner} does the steps.
 */
final class TextJob {
    /** Longest text sent to the language model at once. */
    static final int MAX_CHARS = 6000;

    /** The two keys: what they count as, and what they say. */
    enum Kind {
        AUTO_FIX(Metrics.Type.AUTO_FIX, Metrics.Edit.AUTO_FIX,
                R.string.ime_cleanup_nothing, R.string.ime_cleanup_failed),
        VOICE_EDIT(Metrics.Type.VOICE_EDIT, Metrics.Edit.VOICE_EDIT,
                R.string.ime_voice_edit_nothing, R.string.ime_voice_edit_failed);

        final Metrics.Type type;
        /** What it is to the steps before it, once its text went in. */
        final Metrics.Edit edit;
        /** The messages for no text to work on, and no good answer. */
        final int nothing;
        final int failed;

        Kind(Metrics.Type type, Metrics.Edit edit, int nothing, int failed) {
            this.type = type;
            this.edit = edit;
            this.nothing = nothing;
            this.failed = failed;
        }
    }

    final Kind kind;
    final boolean selection;
    final String original;
    /** The text before the selection ("" for the whole field). */
    private final String before;
    private final boolean dropFullStop;

    private TextJob(Kind kind, boolean selection, String original, String before, boolean dropFullStop) {
        this.kind = kind;
        this.selection = selection;
        this.original = original;
        this.before = before;
        this.dropFullStop = dropFullStop;
    }

    /**
     * What the key works on in {@code field}. The answer goes in without the
     * model's final full stop, like a dictation, unless
     * {@code keepsFullStop} (the setting) asks for it, the text already ended
     * with one, or more text follows the selection (the full stop ends a
     * sentence there).
     */
    static TextJob read(Kind kind, TextField field, boolean keepsFullStop) {
        boolean selection = field.hasSelection();
        String original = field.selectedOrWhole();
        boolean atEnd = !selection || field.textAfter(64).trim().isEmpty();
        return new TextJob(kind, selection, original, selection ? field.textBefore(100) : "",
                atEnd && !keepsFullStop && !original.trim().endsWith("."));
    }

    boolean isEmpty() {
        return original.trim().isEmpty();
    }

    boolean isTooLong() {
        return original.length() > MAX_CHARS;
    }

    /**
     * The model's answer as it goes into the field: a selection that
     * continues a sentence keeps its lower-case start, one that starts a
     * sentence gets a capital if the field takes them ({@code capitals}; see
     * {@link TextRules#fitSentence}, also for {@code names}).
     */
    String finished(String answer, boolean capitals, Supplier<Set<String>> names) {
        return TextRules.fitSentence(before,
                dropFullStop ? TextRules.dropFinalFullStop(answer).trim() : answer.trim(), capitals, names);
    }

    /** This final text is the field's text as it is: nothing would change. */
    boolean isUnchanged(String text) {
        return text != null && text.equals(original.trim());
    }
}
