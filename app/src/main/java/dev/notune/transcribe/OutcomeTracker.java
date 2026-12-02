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
 */
final class OutcomeTracker {

    /** A change the keyboard made just now explains a field emptying itself. */
    private static final long OWN_CHANGE_MS = 600;

    private static final class Open {
        final Metrics.Event event;
        final long since = SystemClock.elapsedRealtime();
        int keys, deletes, undos, pastes, autoFixes, voiceEdits, moreDictations;

        Open(Metrics.Event event) {
            this.event = event;
        }

        int edits() {
            return keys + deletes + undos + pastes + autoFixes + voiceEdits;
        }
    }

    private final Context context;
    private final List<Open> open = new ArrayList<>();
    private long lastOwnChange = 0;
    /** Voice edits applied in this field since the last submit or leave. */
    private int voiceEdits = 0;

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
        if (event.type == Metrics.Type.DICTATION) {
            for (Open o : open) o.moreDictations++;
        } else if (event.type == Metrics.Type.VOICE_EDIT) {
            voiceEdits++;
        }
        open.add(new Open(event));
        lastOwnChange = SystemClock.uptimeMillis();
    }

    /** The keyboard changed the field's text (typed, deleted, undid, pasted, fixed…). */
    void onEdit(Metrics.Edit kind) {
        lastOwnChange = SystemClock.uptimeMillis();
        for (Open o : open) {
            switch (kind) {
                case KEY: o.keys++; break;
                case DELETE: o.deletes++; break;
                case UNDO: o.undos++; break;
                case PASTE: o.pastes++; break;
                case AUTO_FIX: o.autoFixes++; break;
                case VOICE_EDIT: o.voiceEdits++; break;
            }
        }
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
            e.put("keys", o.keys);
            e.put("deletes", o.deletes);
            e.put("undos", o.undos);
            e.put("pastes", o.pastes);
            e.put("auto_fixes", o.autoFixes);
            e.put("voice_edits", o.voiceEdits);
            if (e.type == Metrics.Type.DICTATION) e.put("more_dictations", o.moreDictations);
            e.put("secs_to_end", (now - o.since) / 1000.0);
            Metrics.record(context, e);
        }
        open.clear();
        voiceEdits = 0;
    }
}
