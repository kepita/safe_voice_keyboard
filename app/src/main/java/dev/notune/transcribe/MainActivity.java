package dev.notune.transcribe;

import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Arrays;
import java.util.List;

/**
 * The home screen: a card for each thing to set up, and the settings. Every
 * card is a class of its own ({@link HomeCard}) with a layout file of its own;
 * this only makes them and passes on what Android and the engine say.
 */
public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";

    static {
        try {
            System.loadLibrary("c++_shared");
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "Failed to load c++_shared", e);
        }
        System.loadLibrary("android_transcribe_app");
    }

    private SetupCard setup;
    private SpeechModelCard speechModel;
    private List<HomeCard> cards;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (savedInstanceState == null) startFirstStart();
        setup = new SetupCard(this);
        speechModel = new SpeechModelCard(this);
        cards = Arrays.asList(setup, speechModel, new PageCards(this), new KeyboardSettings(this),
                new GeneralSettings(this, () -> reloadModelNative(this)), new BackupSettings(this),
                new MetricsSettings(this), new DeveloperSettings(this));
    }

    /**
     * A fresh install starts with the first-start steps; someone who already
     * has the keyboard on (an update) doesn't, and isn't asked again.
     */
    private void startFirstStart() {
        if (AppSettings.isOn(this, AppSettings.Switch.ONBOARDING_DONE)) return;
        if (Onboarding.shouldShow(false, KeyboardSetup.isOn(this))) {
            startActivity(new Intent(this, OnboardingActivity.class));
        } else {
            AppSettings.set(this, AppSettings.Switch.ONBOARDING_DONE, true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from the phone's settings, a permission prompt or a page of the app.
        Languages.apply(this);
        for (HomeCard card : cards) card.refresh();
        // (Re)load the engine: on first start, and after models were added or
        // removed. Reports "Ready" right away if it is already loaded.
        initNative(this);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == SetupCard.MIC_REQUEST) setup.refresh();
    }

    // Called from Rust
    public void onStatusUpdate(int code, String text) {
        runOnUiThread(() -> speechModel.onStatus(EngineStatus.of(code), text));
    }

    private native void initNative(MainActivity activity);

    private native void reloadModelNative(MainActivity activity);
}
