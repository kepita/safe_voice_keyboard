package dev.notune.transcribe;

/** The first start's last step: a few tips. */
final class OnboardingDone extends OnboardingPage {

    OnboardingDone(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    boolean onNext() {
        screen.finishOnboarding();
        return true;
    }

    @Override
    void show() {
        add(roundIcon(R.drawable.ic_check_circle), 24);
        add(title(R.string.onboarding_done_title, 30));
        String key = Languages.label(state.languages.isEmpty() ? Languages.current(screen) : state.languages.get(0));
        add(tip(screen.getString(R.string.onboarding_tip_language, key)), 16);
        add(tip(R.string.onboarding_tip_word), 12);
        add(tip(R.string.onboarding_tip_words), 12);
        if (LlmStore.hasModel(screen)) {
            add(tip(R.string.onboarding_tip_fix), 12);
            add(tip(R.string.onboarding_tip_edit), 12);
        } else if (state.offerLlm) {
            add(tip(R.string.onboarding_tip_llm_later), 12);
        }
        next.setText(R.string.onboarding_done_button);
        next.setEnabled(true);
    }
}
