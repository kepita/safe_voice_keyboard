package dev.notune.transcribe;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;

import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;

/** The first start: which languages you speak. */
final class OnboardingLanguages extends OnboardingPage {
    /** Gone to the full languages page: your languages are read back on return. */
    private boolean atFullPage;

    OnboardingLanguages(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void onResume() {
        if (!atFullPage) return;
        atFullPage = false;
        state.setLanguages(Languages.chosen(screen));
    }

    @Override
    boolean onNext() {
        save();
        return false;
    }

    @Override
    void show() {
        add(title(R.string.onboarding_languages_title, 28));
        if (state.restored) {
            add(callout(R.string.onboarding_languages_from_backup, true));
        } else {
            add(body(state.hasSpeechAtStart ? R.string.onboarding_languages_body
                    : R.string.onboarding_languages_body_no_model, 18));
        }
        for (String code : Onboarding.offered(Languages.fromPhone(Languages.phoneTags()), state.languages)) {
            add(row(code), 10);
        }
        MaterialButton more = textButton(R.string.onboarding_languages_more);
        more.setOnClickListener(v -> {
            save();
            atFullPage = true;
            screen.startActivity(new Intent(screen, LanguagesActivity.class));
        });
        add(more, 4);
        next.setEnabled(!state.languages.isEmpty());
    }

    private View row(String code) {
        boolean on = state.languages.contains(code);
        MaterialCardView card = card(on);
        LinearLayout row = new LinearLayout(screen);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(16), dp(8), dp(8), dp(8));
        LinearLayout labels = column(0);
        labels.addView(medium(text(Languages.name(code), 19)));
        labels.addView(body(KeyLayout.forLanguage(code).label(), 15));
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MaterialCheckBox box = new MaterialCheckBox(screen);
        box.setChecked(on);
        box.setClickable(false);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(box);
        card.addView(row);
        // Read out as a checkbox with the language's name and letters.
        ViewCompat.setAccessibilityDelegate(card, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(CheckBox.class.getName());
                info.setCheckable(true);
                info.setChecked(on);
            }
        });
        card.setOnClickListener(v -> {
            if (!state.languages.remove(code)) state.languages.add(code);
            // Another model may fit the new languages.
            state.speechChoice = 0;
            screen.show();
        });
        return card;
    }

    /** Your ticked languages become your languages, in the order ticked; a new one on its usual letters. */
    private void save() {
        if (state.languages.isEmpty()) return;
        Languages.State s = Languages.get(screen);
        s.languages.retainAll(state.languages);
        for (String code : state.languages) Languages.add(s, code);
        Languages.save(screen, s);
    }
}
