package dev.notune.transcribe;

import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

/** The first start: the optional language model, for Auto Fix and voice edit. */
final class OnboardingLlm extends OnboardingPage {

    OnboardingLlm(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void show() {
        add(title(R.string.onboarding_llm_title, 28));
        TextView optional = in(bold(text(R.string.onboarding_llm_optional, 14)),
                com.google.android.material.R.attr.colorOnSecondaryContainer);
        optional.setBackgroundResource(R.drawable.bg_callout);
        optional.setPadding(dp(10), dp(4), dp(10), dp(4));
        optional.setLayoutParams(wrap());
        add(optional, 10);
        add(body(R.string.onboarding_llm_body, 18), 12);

        LinearLayout fix = example(R.string.onboarding_llm_fix_title, 16);
        TextView before = body(R.string.onboarding_llm_fix_before, 15);
        before.setPaintFlags(before.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        fix.addView(before, marginTop(match(), 8));
        fix.addView(text(R.string.onboarding_llm_fix_after, 16), marginTop(match(), 4));
        fix.addView(note(R.string.onboarding_llm_fix_body), marginTop(match(), 8));
        LinearLayout edit = example(R.string.onboarding_llm_edit_title, 12);
        edit.addView(text(R.string.onboarding_llm_edit_body, 16), marginTop(match(), 8));

        boolean undecided = !state.hasLlmFile();
        boolean downloading = state.llm == OnboardingState.Llm.DOWNLOADING;
        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        box.addView(bold(text(state.llmModel.displayName, 20)));
        if (state.llmModel == state.llmRecommended) {
            box.addView(in(text(state.phoneGb > 0 ? screen.getString(R.string.llm_recommended_for_phone, state.phoneGb)
                    : screen.getString(R.string.onboarding_recommended), 15), androidx.appcompat.R.attr.colorPrimary));
        }
        box.addView(body(size(state.llmModel.size()) + " · " + screen.getString(state.llmModel == LlmChoice.Model.GEMMA
                ? R.string.llm_desc_gemma4_e2b : R.string.llm_desc_qwen35_2b), 16));
        if (undecided) {
            MaterialButton get = filledButton(R.string.onboarding_model_download);
            get.setOnClickListener(v -> {
                if (download(state.llmModel.url)) decide(OnboardingState.Llm.DOWNLOADING);
            });
            box.addView(get, marginTop(match(), 12));
        } else {
            box.addView(okRow(downloading ? R.string.onboarding_model_downloading
                    : R.string.onboarding_model_pick_later), marginTop(match(), 12));
        }
        card.addView(box);
        add(card, 16);
        if (undecided) {
            showOtherWays();
        } else {
            next.setText(downloading ? R.string.onboarding_continue_downloading : R.string.onboarding_continue);
            next.setEnabled(true);
        }
    }

    /** A card that shows what one of the two keys does. */
    private LinearLayout example(int titleRes, int topDp) {
        MaterialCardView card = card(false);
        LinearLayout box = column(dp(16));
        box.addView(bold(text(titleRes, 18)));
        card.addView(box);
        add(card, topDp);
        return box;
    }

    /** The other model, "I have the file", and Not now: the step's own buttons. */
    private void showOtherWays() {
        LlmChoice.Model other = state.llmModel.other();
        MaterialButton instead = textButton(screen.getString(R.string.onboarding_llm_instead,
                other.displayName, size(other.size())));
        instead.setOnClickListener(v -> {
            state.llmModel = other;
            screen.show();
        });
        add(instead, 4);
        MaterialButton have = textButton(R.string.onboarding_model_have_file);
        have.setOnClickListener(v -> decide(OnboardingState.Llm.HAVE_FILE));
        add(have, 0);
        add(note(screen.getString(R.string.onboarding_llm_wifi, size(state.llmModel.size()))), 8);
        next.setVisibility(View.GONE);
        showSkip(R.string.onboarding_llm_not_now, () -> decide(OnboardingState.Llm.SKIPPED));
    }

    private void decide(OnboardingState.Llm choice) {
        state.llm = choice;
        screen.refreshSteps();
        screen.forward();
    }
}
