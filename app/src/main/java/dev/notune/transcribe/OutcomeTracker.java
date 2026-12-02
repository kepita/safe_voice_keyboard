package dev.notune.transcribe;

import android.content.Context;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;

/**
 * Follows a field after the keyboard put a dictation in it, until the text is
 * submitted or the field is left, counting the changes the keyboard made in
 * between; then records the dictation's event with that outcome. Several
 * dictations can be open in one field: a later dictation continues the text
 * (counted, not an edit), and each change counts for all of them.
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

    OutcomeTracker(Context context) {
        this.context = context.getApplicationContext();
    }

    boolean isTracking() {
        return !open.isEmpty();
    }

    /** A dictation just went into the field: follow it. */
    void start(Metrics.Event event) {
        for (Open o : open) o.moreDictations++;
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
            e.put("more_dictations", o.moreDictations);
            e.put("secs_to_end", (now - o.since) / 1000.0);
            Metrics.record(context, e);
        }
        open.clear();
    }
}
