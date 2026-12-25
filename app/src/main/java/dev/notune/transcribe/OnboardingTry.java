package dev.notune.transcribe;

import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;

/** The first start: a first dictation. */
final class OnboardingTry extends OnboardingPage {
    private boolean typedSomething;

    OnboardingTry(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void show() {
        add(title(R.string.onboarding_try_title, 28));
        add(body(R.string.onboarding_try_body, 18));
        EditText field = new EditText(screen);
        field.setHint(R.string.onboarding_try_hint);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        field.setMinLines(3);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setPadding(dp(16), dp(14), dp(16), dp(14));
        field.setBackgroundResource(R.drawable.bg_callout);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override
            public void afterTextChanged(Editable s) {
                // Only the buttons change: building the step again would close the keyboard.
                typedSomething = !s.toString().trim().isEmpty();
                showButtons();
            }
        });
        add(field, 20);
        add(note(R.string.onboarding_try_other), 12);
        if (LlmStore.hasModel(screen)) add(callout(R.string.onboarding_try_llm, false), 12);
        skip.setText(R.string.onboarding_skip);
        showButtons();
    }

    private void showButtons() {
        next.setEnabled(typedSomething);
        skip.setVisibility(typedSomething ? View.GONE : View.VISIBLE);
    }
}
