package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

/**
 * The Speak screen's delete key: a tap deletes a letter; held half a second,
 * it deletes the word before the cursor, then one more word every
 * {@link #WORD_REPEAT_MS} while the finger stays down. Only text before the
 * cursor goes (or a selection, first), so the message is never wiped at
 * once, and letting go stops it. The keyboard's Undo brings a whole hold
 * back in one step.
 */
final class DeleteHold {

    interface Actions {
        /** The finger went down on the key (close panels, stop reading…). */
        void touched();

        void letter();

        /** The word before the cursor (with the spaces around it), or the selection. */
        void word();
    }

    static final long WORD_MS = 500;
    /** Held on: one more word this often. */
    static final long WORD_REPEAT_MS = 400;

    private DeleteHold() {}

    @SuppressLint("ClickableViewAccessibility")
    static void attach(View key, Actions actions) {
        Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] fired = {false};
        Runnable word = new Runnable() {
            @Override
            public void run() {
                fired[0] = true;
                actions.word();
                handler.postDelayed(this, WORD_REPEAT_MS);
            }
        };
        key.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    actions.touched();
                    fired[0] = false;
                    v.setPressed(true);
                    handler.postDelayed(word, WORD_MS);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(word);
                    v.setPressed(false);
                    if (!fired[0] && e.getActionMasked() == MotionEvent.ACTION_UP) actions.letter();
                    return true;
                default:
                    return true;
            }
        });
        // TalkBack and Switch Access click without touch events: one letter.
        key.setOnClickListener(v -> actions.letter());
    }
}
