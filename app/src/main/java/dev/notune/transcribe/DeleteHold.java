package dev.notune.transcribe;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;

import com.google.android.material.color.MaterialColors;

/**
 * The delete key of both keyboards' voice screens: a tap deletes a letter,
 * holding half a second deletes the last word, and holding on to a second
 * and a half clears the text. A red bar along the key's bottom edge fills
 * up while it is held, towards clearing everything.
 */
final class DeleteHold {

    interface Actions {
        /** The finger went down on the key (close panels, stop reading…). */
        void touched();

        void letter();

        void word();

        void all();
    }

    static final long WORD_MS = 500;
    static final long ALL_MS = 1500;

    private DeleteHold() {}

    @SuppressLint("ClickableViewAccessibility")
    static void attach(View key, Actions actions) {
        Handler handler = new Handler(Looper.getMainLooper());
        Bar bar = new Bar(MaterialColors.getColor(key, androidx.appcompat.R.attr.colorError),
                5 * key.getResources().getDisplayMetrics().density);
        key.setForeground(bar);
        final int[] fired = {0};
        final ValueAnimator[] animator = {null};
        Runnable word = () -> {
            fired[0] = 1;
            actions.word();
        };
        Runnable all = () -> {
            fired[0] = 2;
            bar.set(0f);
            actions.all();
        };
        key.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    actions.touched();
                    fired[0] = 0;
                    v.setPressed(true);
                    handler.postDelayed(word, WORD_MS);
                    handler.postDelayed(all, ALL_MS);
                    ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
                    a.setDuration(ALL_MS);
                    a.addUpdateListener(an -> {
                        if (fired[0] < 2) bar.set((float) an.getAnimatedValue());
                    });
                    a.start();
                    animator[0] = a;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(word);
                    handler.removeCallbacks(all);
                    if (animator[0] != null) animator[0].cancel();
                    bar.set(0f);
                    v.setPressed(false);
                    if (fired[0] == 0 && e.getActionMasked() == MotionEvent.ACTION_UP) actions.letter();
                    return true;
                default:
                    return true;
            }
        });
        // TalkBack and Switch Access click without touch events: one letter.
        key.setOnClickListener(v -> actions.letter());
    }

    /** The red bar: how far the hold has gone towards clearing everything. */
    private static final class Bar extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float height;
        private float progress;

        Bar(int color, float height) {
            paint.setColor(color);
            this.height = height;
        }

        void set(float p) {
            if (p == progress) return;
            progress = p;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            if (progress <= 0f) return;
            Rect b = getBounds();
            canvas.drawRect(b.left, b.bottom - height, b.left + b.width() * progress, b.bottom, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
