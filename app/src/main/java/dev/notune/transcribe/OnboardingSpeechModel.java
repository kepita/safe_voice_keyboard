package dev.notune.transcribe;

import android.view.View;
import android.widget.LinearLayout;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

/**
 * The first start of a build without a speech model: which one to download,
 * for your languages. The file is picked later ({@link OnboardingImport}),
 * so the steps in between fill the wait.
 */
final class OnboardingSpeechModel extends OnboardingPage {
    private boolean othersOpen;

    OnboardingSpeechModel(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void show() {
        Onboarding.Choice model = state.speechModel();
        String size = size(model.size());
        List<String> names = new ArrayList<>();
        for (String code : state.languages) names.add(Languages.name(code));
        add(title(R.string.onboarding_model_title, 28));
        add(body(screen.getString(R.string.onboarding_model_body,
                Onboarding.list(names, screen.getString(R.string.onboarding_and))), 18));

        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        box.addView(bold(text(model.name, 20)));
        String tag = tag(model);
        if (!tag.isEmpty()) box.addView(in(text(tag, 15), androidx.appcompat.R.attr.colorPrimary));
        box.addView(body(size + " · " + screen.getString(model.descRes), 16));
        if (state.speech == OnboardingState.Download.NONE) {
            MaterialButton get = filledButton(R.string.onboarding_model_download);
            get.setOnClickListener(v -> {
                if (download(model.url())) {
                    state.speech = OnboardingState.Download.DOWNLOADING;
                    othersOpen = false;
                }
                screen.show();
            });
            box.addView(get, marginTop(match(), 12));
        } else {
            box.addView(okRow(state.speech == OnboardingState.Download.DOWNLOADING
                    ? R.string.onboarding_model_downloading : R.string.onboarding_model_pick_later), marginTop(match(), 12));
        }
        card.addView(box);
        add(card, 16);
        if (!size.isEmpty()) add(note(screen.getString(R.string.onboarding_model_wifi, size)), 12);
        if (state.speech == OnboardingState.Download.NONE) showOthers();
        next.setText(state.speech == OnboardingState.Download.DOWNLOADING
                ? R.string.onboarding_continue_downloading : R.string.onboarding_continue);
        next.setEnabled(state.speech != OnboardingState.Download.NONE);
    }

    /** "Best · Recommended", either, or nothing. */
    private String tag(Onboarding.Choice model) {
        List<String> parts = new ArrayList<>();
        if (model.tagRes != 0) parts.add(screen.getString(model.tagRes));
        if (state.speechChoice == 0) parts.add(screen.getString(R.string.onboarding_recommended));
        return String.join(" · ", parts);
    }

    /** The other models, once asked for, and "I have the file". */
    private void showOthers() {
        int n = state.speechChoices().size();
        if (n > 1) {
            MaterialButton others = textButton(othersOpen
                    ? R.string.onboarding_model_others_hide : R.string.onboarding_model_others);
            others.setOnClickListener(v -> {
                othersOpen = !othersOpen;
                screen.show();
            });
            add(others, 4);
            for (int i = 0; othersOpen && i < n; i++) {
                if (i != state.speechChoice) add(other(i), 8);
            }
        }
        MaterialButton have = textButton(R.string.onboarding_model_have_file);
        have.setOnClickListener(v -> {
            state.speech = OnboardingState.Download.HAVE_FILE;
            screen.show();
        });
        add(have, 0);
    }

    private View other(int i) {
        Onboarding.Choice model = state.speechChoices().get(i);
        MaterialCardView card = card(false);
        LinearLayout box = column(dp(14));
        box.addView(medium(text(model.name + (model.tagRes != 0 ? " · " + screen.getString(model.tagRes) : ""), 17)));
        box.addView(body(size(model.size()) + " · " + screen.getString(model.descRes), 15));
        card.addView(box);
        card.setOnClickListener(v -> {
            state.speechChoice = i;
            othersOpen = false;
            screen.show();
        });
        return card;
    }
}
