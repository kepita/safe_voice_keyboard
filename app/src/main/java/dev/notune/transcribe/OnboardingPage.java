package dev.notune.transcribe;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;

/**
 * One step of the first start ({@link Onboarding.Step}): what it shows, and
 * what its buttons do. {@link OnboardingActivity} goes from one to the next.
 */
abstract class OnboardingPage extends OnboardingParts {
    final OnboardingActivity screen;
    final OnboardingState state;
    /** The big button along the bottom: Continue, unless the step calls it something else. */
    final MaterialButton next;
    /** The one under it, hidden unless the step has a use for it. */
    final MaterialButton skip;

    OnboardingPage(OnboardingActivity screen, OnboardingState state) {
        super(screen.findViewById(R.id.onboarding_content));
        this.screen = screen;
        this.state = state;
        next = screen.findViewById(R.id.onboarding_next);
        skip = screen.findViewById(R.id.onboarding_skip);
    }

    /** Builds the step, in the empty column and with the buttons as usual. */
    abstract void show();

    /** Continue was tapped. True if the step deals with it, false to go on to the next one. */
    boolean onNext() {
        return false;
    }

    /** Back was tapped. True if the step deals with it, false to go back to the one before. */
    boolean onBack() {
        return false;
    }

    /** The screen shows again, on whichever step: back from the phone's settings, the browser… */
    void onResume() {}

    void save(Bundle out) {}

    void load(Bundle saved) {}

    /** The second button, for {@code tap}; null: it goes on to the next step. */
    final void showSkip(int label, Runnable tap) {
        skip.setText(label);
        skip.setVisibility(View.VISIBLE);
        if (tap != null) skip.setOnClickListener(v -> tap.run());
    }

    /** A message along the bottom of the screen. */
    final void say(int message) {
        Snackbar.make(content, message, Snackbar.LENGTH_LONG).show();
    }

    /** Opens a model's download in the browser; false if there is none. */
    final boolean download(String url) {
        try {
            screen.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            return true;
        } catch (ActivityNotFoundException e) {
            say(R.string.models_no_browser);
            return false;
        }
    }
}
