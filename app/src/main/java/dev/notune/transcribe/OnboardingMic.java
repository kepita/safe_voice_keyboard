package dev.notune.transcribe;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;

import com.google.android.material.button.MaterialButton;

/** The first start: the microphone. */
final class OnboardingMic extends OnboardingPage {
    private boolean asked;

    OnboardingMic(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
    }

    @Override
    void save(Bundle out) {
        out.putBoolean("micAsked", asked);
    }

    @Override
    void load(Bundle saved) {
        asked = saved.getBoolean("micAsked");
    }

    @Override
    void show() {
        boolean allowed = KeyboardSetup.hasMicrophone(screen);
        add(roundIcon(R.drawable.ic_mic), 8);
        add(title(R.string.onboarding_mic_title, 28));
        add(body(R.string.onboarding_mic_body, 18));
        next.setEnabled(allowed);
        if (allowed) {
            add(okRow(R.string.onboarding_mic_allowed), 16);
            return;
        }
        // Asked and refused for good: only the app's settings can allow it now.
        boolean blocked = asked && !screen.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
        MaterialButton allow = outlinedButton(blocked ? R.string.onboarding_mic_settings : R.string.onboarding_mic_allow);
        allow.setOnClickListener(v -> {
            if (blocked) {
                screen.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", screen.getPackageName(), null)));
            } else {
                asked = true;
                screen.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            }
        });
        add(allow, 16);
        if (asked) add(warning(R.string.onboarding_mic_denied), 12);
        showSkip(R.string.onboarding_skip, null);
    }
}
