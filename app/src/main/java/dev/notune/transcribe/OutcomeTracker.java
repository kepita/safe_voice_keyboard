package dev.notune.transcribe;

import android.content.Context;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * Follows a field after the keyboard put a step's text in it (a dictation,
 * an Auto Fix, a voice edit), until the text is submitted or the field is
 * left, counting the changes the keyboard made in between; then records each
 * step's event with that outcome. Several steps can be open in one field: a
 * later dictation continues the text (counted, not an edit), while an Auto
 * Fix or a voice edit counts as an edit of the steps before it.
 *
 * <p>Besides every edit, it counts corrections: changes that undo or fix the
 * step's own text, so a step can be "kept" without being sent untouched.
 * Typing more, a new line, a paste or a later dictation only add to the text;
 * deleting what was typed or dictated after the step, or the space added
 * after a dictation, isn't a correction either. Deleting the step's text, undo
 * and a voice edit are; so is a later Auto Fix of an Auto Fix or voice edit
 * (for a dictation, an Auto Fix is the usual clean-up, not a correction). An
 * undo takes back the latest step first, so it corrects that one only; the
 * next undo in a row, the one before it.
 */
final class OutcomeTracker {

    /** A change the keyboard made just now explains a field emptying itself. */
    private static final long OWN_CHANGE_MS = 600;

    private static final class Open {
        final Metrics.Event event;
        final long since = SystemClock.elapsedRealtime();
        int keys, deletes, undos, pastes, autoFixes, voiceEdits, suggestions, moreDictations;
        int corrections;
        /** Characters typed or dictated after the step that weren't deleted yet. */
        int typedPending;
        /** The space added after a dictation is still there to delete. */
        boolean trailingSpace;

        Open(Metrics.Event event) {
            this.event = event;
            trailingSpace = event.type == Metrics.Type.DICTATION;
        }

        /** One backspace: a correction only when it removes the step's own text. */
        void delete(boolean selection, boolean spaceBefore) {
            deletes++;
            if (selection) {
                corrections++;
            } else if (typedPending > 0) {
                typedPending--;
            } else if (trailingSpace && spaceBefore) {
                trailingSpace = false;
            } else {
                corrections++;
            }
        }

        int edits() {
            return keys + deletes + undos + pastes + autoFixes + voiceEdits + suggestions;
        }
    }

    private final Context context;
    private final List<Open> open = new ArrayList<>();
    private long lastOwnChange = 0;
    /** Voice edits applied in this field since the last submit or leave. */
    private int voiceEdits = 0;
    /** Undos in a row: which open step the next undo takes back (0 = the latest). */
    private int undoDepth = 0;

    OutcomeTracker(Context context) {
        this.context = context.getApplicationContext();
    }

    boolean isTracking() {
        return !open.isEmpty();
    }

    /** How many voice edits were applied in this field so far (for the next one's number). */
    int voiceEditsSoFar() {
        return voiceEdits;
    }

    /**
     * A step's text just went into the field: follow it. Call it after
     * {@link #onEdit} for an Auto Fix or voice edit, so the step doesn't count
     * as its own edit.
     */
    void start(Metrics.Event event) {
        start(event, 0);
    }

    /**
     * A dictation's text ({@code insertedChars} long, spaces included) just
     * went into the field: it continues the steps before it, so deleting it
     * later corrects only this dictation, not them.
     */
    void start(Metrics.Event event, int insertedChars) {
        undoDepth = 0;
        if (event.type == Metrics.Type.DICTATION) {
            for (Open o : open) {
                o.moreDictations++;
                o.typedPending += insertedChars;
            }
        } else if (event.type == Metrics.Type.VOICE_EDIT) {
            voiceEdits++;
        }
        open.add(new Open(event));
        lastOwnChange = SystemClock.uptimeMillis();
    }

    /** The keyboard changed the field's text (typed, deleted, undid, pasted, fixed…). */
    void onEdit(Metrics.Edit kind) {
        lastOwnChange = SystemClock.uptimeMillis();
        undoDepth = 0;
        for (Open o : open) {
            switch (kind) {
                case KEY: o.keys++; o.typedPending++; break;
                case DELETE: o.delete(false, false); break;
                case PASTE: o.pastes++; break;
                case AUTO_FIX:
                    o.autoFixes++;
                    if (o.event.type != Metrics.Type.DICTATION) o.corrections++;
                    break;
                case VOICE_EDIT: o.voiceEdits++; o.corrections++; break;
                case SUGGESTION: o.suggestions++; break;
            }
        }
    }

    /**
     * Undo (or redo) in the editor. Every open step counts it as an edit; an
     * undo corrects the step it takes back (the latest one, then the one
     * before it on the next undo in a row). A redo puts back what an undo
     * took, so it corrects nothing.
     */
    void onUndo(boolean redo) {
        lastOwnChange = SystemClock.uptimeMillis();
        for (Open o : open) o.undos++;
        if (redo) {
            if (undoDepth > 0) undoDepth--;
            return;
        }
        int target = open.size() - 1 - undoDepth;
        if (target >= 0) open.get(target).corrections++;
        undoDepth++;
    }

    /**
     * The keyboard deleted one character, or the selection. {@code spaceBefore}:
     * the character before the cursor was white space (only read at that
     * moment, never kept).
     */
    void onDelete(boolean selection, boolean spaceBefore) {
        lastOwnChange = SystemClock.uptimeMillis();
        undoDepth = 0;
        for (Open o : open) o.delete(selection, spaceBefore);
    }

    /**
     * Whether the field emptying now is the app sending it (its own send
     * button), rather than the keyboard deleting the text.
     */
    boolean emptiedByApp() {
        return isTracking() && SystemClock.uptimeMillis() - lastOwnChange > OWN_CHANGE_MS;
    }

    /** The text was sent (or the form moved on): close everything open. */
    void onSubmit(Metrics.Via via) {
        finish(Metrics.Next.SUBMITTED, via);
    }

    /** The field was left (another field, the keyboard went away): close everything open. */
    void onLeave() {
        finish(Metrics.Next.LEFT, null);
    }

    private void finish(Metrics.Next next, Metrics.Via via) {
        long now = SystemClock.elapsedRealtime();
        for (Open o : open) {
            Metrics.Event e = o.event;
            e.put("next", next);
            if (via != null) e.put("via", via);
            e.put("perfect", next == Metrics.Next.SUBMITTED && o.edits() == 0);
            e.put("edits", o.edits());
            e.put("corrections", o.corrections);
            e.put("keys", o.keys);
            e.put("deletes", o.deletes);
            e.put("undos", o.undos);
            e.put("pastes", o.pastes);
            e.put("auto_fixes", o.autoFixes);
            e.put("voice_edits", o.voiceEdits);
            e.put("suggestions", o.suggestions);
            if (e.type == Metrics.Type.DICTATION) e.put("more_dictations", o.moreDictations);
            e.put("secs_to_end", (now - o.since) / 1000.0);
            Metrics.record(context, e);
        }
        open.clear();
        voiceEdits = 0;
        undoDepth = 0;
    }
}
