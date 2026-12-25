package dev.notune.transcribe;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The first start: what the app is, your languages, the speech model (on a
 * build without one: the download starts early and the file is picked after
 * the microphone and keyboard steps), the microphone, switching the keyboard
 * on and choosing it, a first dictation, and a few tips. Which steps there
 * are, and the model recommendation, are in {@link Onboarding}; each step is a
 * class of its own ({@link OnboardingPage}), and what was chosen so far is in
 * {@link OnboardingState}. This goes from one step to the next.
 */
public class OnboardingActivity extends AppCompatActivity {

    /** Set when the app starts again after a restore: carry on from the restore step. */
    static final String EXTRA_RESTORED = "restored";

    private OnboardingState state;
    private final Map<Onboarding.Step, OnboardingPage> pages = new EnumMap<>(Onboarding.Step.class);
    private List<Onboarding.Step> steps;
    private int index;

    private LinearLayout content;
    private MaterialButton next;
    private MaterialButton skip;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_onboarding);
        content = findViewById(R.id.onboarding_content);
        next = findViewById(R.id.onboarding_next);
        skip = findViewById(R.id.onboarding_skip);
        state = new OnboardingState(this);
        OnboardingRestore restore = new OnboardingRestore(this, state);
        pages.put(Onboarding.Step.WELCOME, new OnboardingWelcome(this, state));
        pages.put(Onboarding.Step.RESTORE, restore);
        pages.put(Onboarding.Step.LANGUAGES, new OnboardingLanguages(this, state));
        pages.put(Onboarding.Step.MODEL, new OnboardingSpeechModel(this, state));
        pages.put(Onboarding.Step.LLM, new OnboardingLlm(this, state));
        pages.put(Onboarding.Step.MIC, new OnboardingMic(this, state));
        pages.put(Onboarding.Step.KEYBOARD, new OnboardingKeyboard(this, state));
        pages.put(Onboarding.Step.IMPORT, new OnboardingImport(this, state));
        pages.put(Onboarding.Step.TRY, new OnboardingTry(this, state));
        pages.put(Onboarding.Step.DONE, new OnboardingDone(this, state));
        steps = state.steps();
        if (saved != null) {
            List<Onboarding.Step> before = steps;
            state.load(saved);
            for (OnboardingPage page : pages.values()) page.load(saved);
            steps = state.steps();
            index = Math.max(0, steps.indexOf(before.get(Math.min(saved.getInt("index"), before.size() - 1))));
        } else if (getIntent().getBooleanExtra(EXTRA_RESTORED, false)) {
            restore.restored();
            index = steps.indexOf(Onboarding.Step.RESTORE);
        }
        findViewById(R.id.onboarding_back).setOnClickListener(v -> back());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (index > 0) {
                    back();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
        next.setOnClickListener(v -> {
            if (!page().onNext()) forward();
        });
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("index", index);
        state.save(out);
        for (OnboardingPage page : pages.values()) page.save(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        for (OnboardingPage page : pages.values()) page.onResume();
        // Building the step with the text field again would close the keyboard.
        if (step() != Onboarding.Step.TRY) show();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The keyboard picker is a dialog over this screen: its choice shows when it closes.
        if (hasFocus) showIf(Onboarding.Step.KEYBOARD);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        show();
    }

    // --- From one step to the next ------------------------------------------------------

    private Onboarding.Step step() {
        return steps.get(index);
    }

    private OnboardingPage page() {
        return pages.get(step());
    }

    /** On to the next step, from its top. */
    void forward() {
        index = Math.min(steps.size() - 1, index + 1);
        show();
        ((ScrollView) findViewById(R.id.onboarding_scroll)).scrollTo(0, 0);
    }

    private void back() {
        if (page().onBack() || index == 0) return;
        index--;
        show();
    }

    /** The steps again after the language model choice changed, staying on the step shown. */
    void refreshSteps() {
        Onboarding.Step at = step();
        steps = state.steps();
        int i = steps.indexOf(at);
        index = i >= 0 ? i : Math.min(index, steps.size() - 1);
    }

    /** Done or put off: not shown again; the home screen takes over. */
    void finishOnboarding() {
        // After a restore this screen started the app on its own: open the home screen.
        if (isTaskRoot()) startActivity(new Intent(this, MainActivity.class));
        AppSettings.set(this, AppSettings.Switch.ONBOARDING_DONE, true);
        finish();
    }

    // --- Showing a step ---------------------------------------------------------------

    /** Shows the step again, if it is this one. */
    void showIf(Onboarding.Step step) {
        if (step() == step) show();
    }

    /** Builds the step it is at, after anything changed. */
    void show() {
        content.removeAllViews();
        boolean middle = index > 0 && index < steps.size() - 1;
        findViewById(R.id.onboarding_header).setVisibility(middle ? View.VISIBLE : View.INVISIBLE);
        int total = steps.size() - 2;
        LinearProgressIndicator progress = findViewById(R.id.onboarding_progress);
        progress.setProgressCompat(index * 100 / total, false);
        ((TextView) findViewById(R.id.onboarding_step)).setText(getString(R.string.onboarding_step, index, total));
        showBanner();
        skip.setVisibility(View.GONE);
        skip.setOnClickListener(v -> forward());
        next.setVisibility(View.VISIBLE);
        next.setText(R.string.onboarding_continue);
        page().show();
    }

    /** On the steps that fill the wait: what the browser is downloading meanwhile. */
    private void showBanner() {
        TextView banner = findViewById(R.id.onboarding_banner);
        boolean waiting = step() == Onboarding.Step.MIC || step() == Onboarding.Step.KEYBOARD;
        boolean speech = waiting && state.speech == OnboardingState.Download.DOWNLOADING;
        boolean llm = waiting && state.llm == OnboardingState.Llm.DOWNLOADING;
        banner.setVisibility(speech || llm ? View.VISIBLE : View.GONE);
        if (speech && llm) {
            banner.setText(getString(R.string.onboarding_downloading_banner_two,
                    state.speechModel().name, state.llmModel.displayName));
        } else if (speech) {
            banner.setText(getString(R.string.onboarding_downloading_banner,
                    state.speechModel().name, page().size(state.speechModel().size())));
        } else if (llm) {
            banner.setText(getString(R.string.onboarding_downloading_banner,
                    state.llmModel.displayName, page().size(state.llmModel.size())));
        }
    }
}
