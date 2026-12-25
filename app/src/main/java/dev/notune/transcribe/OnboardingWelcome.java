package dev.notune.transcribe;

import android.content.res.ColorStateList;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The first start's first step: what the app is. */
final class OnboardingWelcome extends OnboardingPage {

    OnboardingWelcome(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void show() {
        ImageView icon = new ImageView(screen);
        icon.setImageResource(R.drawable.ic_mic);
        icon.setColorFilter(color(com.google.android.material.R.attr.colorOnPrimary));
        icon.setBackgroundResource(R.drawable.bg_round_tonal);
        icon.setBackgroundTintList(ColorStateList.valueOf(color(androidx.appcompat.R.attr.colorPrimary)));
        int pad = dp(22);
        icon.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
        lp.topMargin = dp(32);
        content.addView(icon, lp);
        add(title(R.string.app_name, 34));
        add(body(R.string.onboarding_welcome_sub, 20));
        int[] points = {R.string.onboarding_point_1, R.string.onboarding_point_2, R.string.onboarding_point_3};
        for (int i = 0; i < points.length; i++) {
            LinearLayout row = new LinearLayout(screen);
            TextView n = in(bold(text(String.valueOf(i + 1), 18)), androidx.appcompat.R.attr.colorPrimary);
            n.setMinWidth(dp(24));
            row.addView(n);
            row.addView(text(points[i], 18), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            add(row, 12);
        }
        boolean any = ModelStore.hasAnyModel(screen);
        add(callout(ModelStore.hasBuiltinModel(screen) ? R.string.onboarding_model_included
                : any ? R.string.onboarding_model_installed : R.string.onboarding_model_missing, any), 24);
        next.setText(R.string.onboarding_start);
        next.setEnabled(true);
        showSkip(R.string.onboarding_later, screen::finishOnboarding);
    }
}
