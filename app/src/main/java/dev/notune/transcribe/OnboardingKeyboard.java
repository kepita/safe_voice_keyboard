package dev.notune.transcribe;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/** The first start: switching the keyboard on in the phone's settings, and choosing it. */
final class OnboardingKeyboard extends OnboardingPage {

    OnboardingKeyboard(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void show() {
        boolean on = KeyboardSetup.isOn(screen);
        boolean chosen = on && KeyboardSetup.isChosen(screen);
        add(title(R.string.onboarding_keyboard_title, 28));
        add(body(R.string.onboarding_keyboard_body, 18));
        MaterialButton open = outlinedButton(R.string.onboarding_keyboard_on_button);
        open.setOnClickListener(v -> screen.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        add(card(1, on, !on, R.string.onboarding_keyboard_on_title, R.string.onboarding_keyboard_on_body, open), 16);
        MaterialButton pick = outlinedButton(R.string.onboarding_keyboard_choose_button);
        pick.setEnabled(on);
        pick.setOnClickListener(v -> {
            InputMethodManager imm = screen.getSystemService(InputMethodManager.class);
            if (imm != null) imm.showInputMethodPicker();
        });
        add(card(2, chosen, on && !chosen, R.string.onboarding_keyboard_choose_title,
                R.string.onboarding_keyboard_choose_body, pick), 12);
        next.setEnabled(chosen);
    }

    /** One of the two things to do: its number (or a tick), what it is, and its button until it is done. */
    private View card(int n, boolean done, boolean active, int titleRes, int bodyRes, View button) {
        MaterialCardView card = card(false);
        LinearLayout box = column(dp(16));
        LinearLayout head = new LinearLayout(screen);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = bold(text(done ? "✓" : String.valueOf(n), 17));
        badge.setGravity(Gravity.CENTER);
        badge.setBackgroundResource(R.drawable.bg_round_tonal);
        badge.setBackgroundTintList(ColorStateList.valueOf(done ? ContextCompat.getColor(screen, R.color.status_ok)
                : color(active ? androidx.appcompat.R.attr.colorPrimary
                        : com.google.android.material.R.attr.colorSurfaceContainerHighest)));
        badge.setTextColor(done || active ? 0xFFFFFFFF
                : color(com.google.android.material.R.attr.colorOnSurfaceVariant));
        head.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.setMarginStart(dp(12));
        head.addView(medium(text(titleRes, 19)), titleParams);
        box.addView(head);
        box.addView(body(bodyRes, 16), marginTop(match(), 10));
        if (!done) box.addView(button, marginTop(wrap(), 12));
        card.addView(box);
        return card;
    }
}
