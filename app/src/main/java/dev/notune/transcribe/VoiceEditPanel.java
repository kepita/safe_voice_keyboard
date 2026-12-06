package dev.notune.transcribe;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.widget.ImageViewCompat;

import com.google.android.material.color.MaterialColors;

/**
 * The panel across the top of the voice keyboard that shows what a voice edit
 * understood: the transcribed instruction, in full, with the edit's state
 * (editing, applied, couldn't edit).
 *
 * <p>After the text changes it stays for a reading time (2 s plus 0.3 s a
 * word, 4 to 10 s), shown by a line running down along its bottom. Holding
 * the panel stops the countdown while the finger stays, as in a story viewer;
 * a short tap closes it, as does a touch anywhere else on the keyboard. When
 * the edit fails it stays until the next touch. The instruction is only
 * shown, never kept.
 */
final class VoiceEditPanel {

    private static final long HOLD_MS = 300;

    private final View panel;
    private final View spinner;
    private final ImageView stateIcon;
    private final TextView stateText;
    private final TextView instruction;
    private final TextView hint;
    private final View timer;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int[] onScreen = new int[2];

    private ValueAnimator countdown;
    private boolean held;
    private final Runnable startHold = this::hold;

    @SuppressLint("ClickableViewAccessibility")
    VoiceEditPanel(View root) {
        panel = root.findViewById(R.id.ime_voice_edit_panel);
        spinner = root.findViewById(R.id.ime_voice_edit_spinner);
        stateIcon = root.findViewById(R.id.ime_voice_edit_state_icon);
        stateText = root.findViewById(R.id.ime_voice_edit_state);
        instruction = root.findViewById(R.id.ime_voice_edit_instruction);
        hint = root.findViewById(R.id.ime_voice_edit_hint);
        timer = root.findViewById(R.id.ime_voice_edit_timer);
        panel.setClipToOutline(true);
        // Hold to keep it, tap to close. Accessibility services click instead
        // (the panel is clickable), which closes it too.
        panel.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    handler.postDelayed(startHold, HOLD_MS);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (held) release();
                    else hide();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (held) release();
                    else handler.removeCallbacks(startHold);
                    return true;
                default:
                    return true;
            }
        });
        panel.setOnClickListener(v -> hide());
    }

    /** The instruction was transcribed and the language model is working on it. */
    void showEditing(String text) {
        stopCountdown();
        instruction.setText(panel.getContext().getString(R.string.ime_voice_edit_quoted, text.trim()));
        spinner.setVisibility(View.VISIBLE);
        stateIcon.setVisibility(View.GONE);
        stateText.setText(R.string.ime_voice_edit_running);
        hint.setVisibility(View.GONE);
        timer.setVisibility(View.GONE);
        panel.setVisibility(View.VISIBLE);
    }

    /** The edit went into the field: keep the instruction for a reading time. */
    void showApplied(String text) {
        if (!isShown()) return; // closed meanwhile: leave it closed
        setState(R.drawable.ic_check_circle, R.color.status_ok, R.string.ime_voice_edit_applied);
        hint.setVisibility(View.VISIBLE);
        int words = Metrics.words(text);
        long millis = Math.min(10_000, Math.max(4_000, 2_000 + 300L * words));
        timer.setVisibility(View.VISIBLE);
        timer.setAlpha(0.6f);
        timer.setPivotX(0);
        timer.setScaleX(1f);
        countdown = ValueAnimator.ofFloat(1f, 0f).setDuration(millis);
        countdown.setInterpolator(new LinearInterpolator());
        countdown.addUpdateListener(a -> timer.setScaleX((float) a.getAnimatedValue()));
        countdown.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (!cancelled) hide();
            }
        });
        countdown.start();
    }

    /** The edit couldn't be applied: say why and stay until the next touch. */
    void showFailed(int reasonRes) {
        if (!isShown()) return;
        setState(R.drawable.ic_error, 0, reasonRes);
        hint.setVisibility(View.VISIBLE);
    }

    void hide() {
        stopCountdown();
        if (held) {
            held = false;
            panel.animate().cancel();
            panel.setScaleX(1f);
            panel.setScaleY(1f);
        }
        panel.setVisibility(View.GONE);
    }

    boolean isShown() {
        return panel.getVisibility() == View.VISIBLE;
    }

    /**
     * A touch started somewhere on the keyboard (coordinates on screen): one
     * outside the panel closes it, like a short tap on it.
     */
    void onKeyboardTouch(MotionEvent e) {
        if (!isShown() || e.getActionMasked() != MotionEvent.ACTION_DOWN) return;
        // Both on screen: the keyboard's own window starts lower down, so
        // window coordinates would put every touch outside the panel.
        panel.getLocationOnScreen(onScreen);
        float x = e.getRawX() - onScreen[0], y = e.getRawY() - onScreen[1];
        if (x < 0 || y < 0 || x >= panel.getWidth() || y >= panel.getHeight()) hide();
    }

    /** The finger stayed on the panel: stop the countdown until it lifts. */
    private void hold() {
        held = true;
        panel.animate().scaleX(0.985f).scaleY(0.985f).setDuration(120).start();
        timer.setAlpha(0.25f);
        if (countdown != null) countdown.pause();
    }

    private void release() {
        held = false;
        panel.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        timer.setAlpha(0.6f);
        if (countdown != null) countdown.resume();
    }

    private void setState(int iconRes, int colorRes, int textRes) {
        spinner.setVisibility(View.GONE);
        stateIcon.setImageResource(iconRes);
        int color = colorRes != 0 ? panel.getContext().getColor(colorRes)
                : MaterialColors.getColor(panel, androidx.appcompat.R.attr.colorError);
        ImageViewCompat.setImageTintList(stateIcon, ColorStateList.valueOf(color));
        stateIcon.setVisibility(View.VISIBLE);
        stateText.setText(textRes);
    }

    private void stopCountdown() {
        handler.removeCallbacks(startHold);
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
        }
    }
}
