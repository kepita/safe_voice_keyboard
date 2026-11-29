package dev.notune.transcribe;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.io.IOException;
import java.util.ArrayList;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    private static final int PERM_REQ_CODE = 101;

    static {
        try {
            System.loadLibrary("c++_shared");
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "Failed to load c++_shared", e);
        }
        System.loadLibrary("android_transcribe_app");
    }

    private TextView statusText;
    private TextView voiceStatusText;
    private ImageView voiceStatusIcon;
    private Button voiceGrantButton;
    private Button voiceAddModelButton;
    private Button voiceTryButton;
    private Button voiceDefaultButton;
    private Button voiceHelpButton;
    private View voiceHeader;
    private ImageView imeStatusIcon;
    private Button modelsButton;
    private TextView themeValueText;
    private Button benchButton;
    private TextView benchResultText;
    private boolean benchRunning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = findViewById(R.id.text_status);
        voiceStatusText = findViewById(R.id.text_voice_status);
        voiceStatusIcon = findViewById(R.id.img_voice_status);
        voiceGrantButton = findViewById(R.id.btn_voice_grant);
        voiceAddModelButton = findViewById(R.id.btn_voice_add_model);
        voiceTryButton = findViewById(R.id.btn_voice_try);
        voiceDefaultButton = findViewById(R.id.btn_voice_default);
        voiceHelpButton = findViewById(R.id.btn_voice_help);
        voiceHeader = findViewById(R.id.voice_header);
        Button imeSettingsButton = findViewById(R.id.btn_ime_settings);
        imeStatusIcon = findViewById(R.id.img_ime_status);

        voiceGrantButton.setOnClickListener(v -> checkAndRequestPermissions());
        voiceAddModelButton.setOnClickListener(v ->
                startActivity(new Intent(this, ModelsActivity.class)));
        // Both fire RECOGNIZE_SPEECH: from a chooser the user can pick us and
        // "Always", which makes this app the default.
        voiceTryButton.setOnClickListener(v -> launchVoiceTest());
        voiceDefaultButton.setOnClickListener(v -> launchVoiceTest());
        voiceHelpButton.setOnClickListener(v -> showHelpDialog());

        imeSettingsButton.setOnClickListener(v -> {
             Intent intent = new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS);
             startActivity(intent);
        });

        // Live subtitles and their settings have their own page.
        findViewById(R.id.btn_subs_open).setOnClickListener(v ->
                startActivity(new Intent(this, SubtitlesActivity.class)));

        modelsButton = findViewById(R.id.btn_models);
        modelsButton.setOnClickListener(v ->
                startActivity(new Intent(this, ModelsActivity.class)));
        if (!ModelStore.hasBuiltinModel(this)) {
            ((TextView) findViewById(R.id.text_models_desc)).setText(R.string.models_desc_no_builtin);
        }

        showVersion();

        // Settings stored as marker files in filesDir (readable from the
        // keyboard service and native code).
        bindMarkerSwitch(R.id.switch_auto_record, "auto_record", false);
        // Pause audio and record-in-background default to ON; their marker
        // files are the opt-outs.
        bindMarkerSwitch(R.id.switch_pause_audio, SettingsMigration.PAUSE_AUDIO_OFF, true);
        bindMarkerSwitch(R.id.switch_record_background, "stop_on_hide", true);
        bindMarkerSwitch(R.id.switch_auto_stop, "auto_stop", false);

        // Theme: one row showing the current choice; tapping it opens a picker.
        themeValueText = findViewById(R.id.text_theme_value);
        findViewById(R.id.row_theme).setOnClickListener(v -> showThemeDialog());
        updateThemeRow();

        // Advanced: CPU threads and benchmark.
        setupThreadsSpinner();
        benchButton = findViewById(R.id.btn_benchmark);
        benchResultText = findViewById(R.id.text_bench_result);
        benchButton.setOnClickListener(v -> runBenchmark());

        // Initial check
        updateVoiceInputStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Re-check on return from the keyboard chooser, settings, or a test run.
        updateVoiceInputStatus();
        updateKeyboardStatus();
        updateModelState();
        // (Re)load the engine: on first start, and after models were added or
        // removed. Reports "Ready" right away if it is already loaded.
        initNative(this);
    }

    /**
     * Without any speech model (F-Droid builds start without one), nothing
     * that transcribes can work: say so in red and lead to the models screen.
     */
    private void updateModelState() {
        boolean hasModel = ModelStore.hasAnyModel(this);
        findViewById(R.id.text_no_model).setVisibility(hasModel ? View.GONE : View.VISIBLE);
        statusText.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        modelsButton.setText(hasModel ? R.string.btn_models : R.string.btn_add_model);
        benchButton.setEnabled(hasModel && !benchRunning);
    }

    /**
     * Reflects whether the primary voice-input flow is ready. Apps (SwiftKey,
     * Firefox, …) fire {@link RecognizerIntent#ACTION_RECOGNIZE_SPEECH} via
     * {@code startActivityForResult}, which {@link RecognizeActivity} handles.
     * The flow works when (a) the mic permission is granted, (b) a speech model
     * is available and (c) our activity
     * is what Android resolves that intent to — either because it is the sole
     * handler or because the user picked us as the default. This is deliberately
     * judged on the activity path, NOT on being the default {@code RecognitionService}.
     */
    private void updateVoiceInputStatus() {
        boolean micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;

        boolean hasModel = ModelStore.hasAnyModel(this);
        boolean isDefault = micGranted && hasModel && isOurAppDefaultRecognizer();

        voiceGrantButton.setVisibility(micGranted ? View.GONE : View.VISIBLE);
        voiceAddModelButton.setVisibility(micGranted && !hasModel ? View.VISIBLE : View.GONE);
        voiceDefaultButton.setVisibility(micGranted && hasModel && !isDefault
                ? View.VISIBLE : View.GONE);
        // The self-test lives in the speech model card.
        voiceTryButton.setEnabled(micGranted && hasModel);

        if (!micGranted) {
            setVoiceStatus(false, getString(R.string.voice_status_need_mic));
        } else if (!hasModel) {
            setVoiceStatus(false, getString(R.string.voice_status_need_model));
        } else if (isDefault) {
            setVoiceStatus(true, getString(R.string.voice_status_ready));
        } else {
            setVoiceStatus(false, getString(R.string.voice_status_almost));
        }

        // Once ready, the card shrinks to its header (title + green tick).
        setCardCompact(isDefault, voiceHeader, voiceStatusText, voiceHelpButton);
    }

    /**
     * Shows whether the voice keyboard is enabled in the system's keyboard
     * settings; once it is, the card shrinks to its header with a green tick.
     */
    private void updateKeyboardStatus() {
        boolean enabled = isOurKeyboardEnabled();
        setStatusIcon(imeStatusIcon, enabled, getString(R.string.section_ime_enable));
        setCardCompact(enabled, findViewById(R.id.ime_header),
                findViewById(R.id.text_ime_desc), findViewById(R.id.btn_ime_settings));
    }

    /** True if this app's input method is enabled in the system settings. */
    private boolean isOurKeyboardEnabled() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (getPackageName().equals(info.getPackageName())) return true;
        }
        return false;
    }

    /** A done card shows only its header: hides the details and drops the header's gap. */
    private void setCardCompact(boolean compact, View header, View... details) {
        for (View v : details) {
            v.setVisibility(compact ? View.GONE : View.VISIBLE);
        }
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) header.getLayoutParams();
        lp.bottomMargin = compact ? 0 : Math.round(8 * getResources().getDisplayMetrics().density);
        header.setLayoutParams(lp);
    }

    /** True if our RecognizeActivity is what RECOGNIZE_SPEECH resolves to. */
    private boolean isOurAppDefaultRecognizer() {
        Intent recog = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        ResolveInfo resolved = getPackageManager()
                .resolveActivity(recog, PackageManager.MATCH_DEFAULT_ONLY);
        return resolved != null && resolved.activityInfo != null
                && getPackageName().equals(resolved.activityInfo.packageName);
    }

    private void setVoiceStatus(boolean ready, String message) {
        voiceStatusText.setText(message);
        setStatusIcon(voiceStatusIcon, ready, message);
    }

    /** Green tick when done, red error mark otherwise. */
    private void setStatusIcon(ImageView icon, boolean ready, String description) {
        icon.setImageResource(ready ? R.drawable.ic_check_circle : R.drawable.ic_error);
        int tint = ready
                ? ContextCompat.getColor(this, R.color.status_ok)
                : themeColor(androidx.appcompat.R.attr.colorError);
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint));
        icon.setContentDescription(description);
    }

    private int themeColor(int attrRes) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attrRes, tv, true);
        return tv.resourceId != 0 ? ContextCompat.getColor(this, tv.resourceId) : tv.data;
    }

    /**
     * One-tap self-test: fires the exact intent a keyboard's mic does. If ours is
     * the sole handler it launches straight away; if several apps handle it the
     * system shows a chooser, where the user can pick us and "Always" — which sets
     * the default and flips the status to ready on return.
     */
    private void launchVoiceTest() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        try {
            voiceTest.launch(intent);
        } catch (android.content.ActivityNotFoundException e) {
            Log.w(TAG, "No RECOGNIZE_SPEECH handler", e);
            snackbar(getString(R.string.voice_test_failed));
        }
    }

    /** Result of {@link #launchVoiceTest()}: shows what was heard. */
    private final ActivityResultLauncher<Intent> voiceTest = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> onVoiceTestResult(result.getResultCode(), result.getData()));

    private void onVoiceTestResult(int resultCode, Intent data) {
        if (resultCode == RESULT_OK && data != null) {
            ArrayList<String> results =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            String heard = (results != null && !results.isEmpty()) ? results.get(0) : null;
            snackbar(heard != null && !heard.trim().isEmpty()
                    ? getString(R.string.voice_test_ok, heard)
                    : getString(R.string.voice_test_empty));
        }
        // onResume() also refreshes, but do it here too for an immediate update.
        updateVoiceInputStatus();
    }

    /** Theme choices, in the order the picker lists them. */
    private static final int[] THEME_MODES = {
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
    };
    private static final int[] THEME_LABELS = {
            R.string.theme_system, R.string.theme_light, R.string.theme_dark,
    };

    private int themeIndex() {
        int mode = ThemePrefs.getMode(this);
        for (int i = 0; i < THEME_MODES.length; i++) {
            if (THEME_MODES[i] == mode) return i;
        }
        return 0;
    }

    private void updateThemeRow() {
        themeValueText.setText(THEME_LABELS[themeIndex()]);
    }

    private void showThemeDialog() {
        CharSequence[] labels = new CharSequence[THEME_LABELS.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = getString(THEME_LABELS[i]);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.section_appearance)
                .setSingleChoiceItems(labels, themeIndex(), (dialog, which) -> {
                    dialog.dismiss();
                    if (THEME_MODES[which] != ThemePrefs.getMode(this)) {
                        // Applies at once; AppCompat recreates this activity.
                        ThemePrefs.setMode(this, THEME_MODES[which]);
                    }
                    updateThemeRow();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showHelpDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.voice_help_title)
                .setMessage(R.string.voice_help_body)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void snackbar(String message) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show();
    }

    /**
     * Binds a switch to a marker file in filesDir. With {@code inverted}, the
     * file's presence means the switch is OFF (used for default-on settings).
     */
    private void bindMarkerSwitch(int switchId, String fileName, boolean inverted) {
        CompoundButton sw = findViewById(switchId);
        File marker = new File(getFilesDir(), fileName);
        sw.setChecked(marker.exists() != inverted);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            boolean shouldExist = isChecked != inverted;
            if (shouldExist) {
                try {
                    marker.createNewFile();
                } catch (IOException e) {
                    Log.e(TAG, "Failed to create " + fileName + " file", e);
                }
            } else {
                marker.delete();
            }
        });
    }

    private void checkAndRequestPermissions() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, PERM_REQ_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERM_REQ_CODE) {
            updateVoiceInputStatus();
        }
    }

    /** Shows which build this is (versionName, see app/build.gradle.kts). */
    private void showVersion() {
        TextView view = findViewById(R.id.text_version);
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            view.setText(getString(R.string.app_version, name));
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            view.setVisibility(View.GONE);
        }
    }

    // --- Advanced: inference threads --------------------------------------

    /**
     * CPU thread count for inference, stored in {@code model_threads}. Empty =
     * automatic (the engine derives it from the CPU topology). Offered values
     * cover the realistic range on phones; the engine treats anything invalid
     * as automatic. A change reloads the model.
     */
    private void setupThreadsSpinner() {
        Spinner spinner = findViewById(R.id.spinner_threads);
        String stored = readConfig("model_threads");

        List<String> values = new ArrayList<>(
                Arrays.asList("", "1", "2", "3", "4", "5", "6", "8"));
        if (!stored.isEmpty() && !values.contains(stored)) {
            values.add(stored);
        }

        List<String> labels = new ArrayList<>(values.size());
        for (String v : values) {
            labels.add(v.isEmpty() ? getString(R.string.models_threads_auto) : v);
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, values.indexOf(stored)), false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String value = values.get(position);
                if (value.equals(readConfig("model_threads"))) return;
                writeConfig("model_threads", value);
                if (ModelStore.hasAnyModel(MainActivity.this)) {
                    statusText.setText(R.string.models_loading);
                    reloadModelNative(MainActivity.this);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private String readConfig(String name) {
        File f = new File(getFilesDir(), name);
        if (!f.exists()) return "";
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            return "";
        }
    }

    private void writeConfig(String name, String value) {
        File f = new File(getFilesDir(), name);
        if (value == null || value.isEmpty()) {
            f.delete();
            return;
        }
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(value.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.e(TAG, "Failed to write " + name, e);
        }
    }

    // --- Advanced: benchmark ----------------------------------------------

    /**
     * Transcribes the bundled test clip through the active model and shows the
     * speed as a real-time factor. The clip is a fixed English recording so
     * results are comparable across models and devices; the run uses the
     * current model settings (language hint, translate).
     */
    private void runBenchmark() {
        benchRunning = true;
        benchButton.setEnabled(false);
        benchResultText.setVisibility(View.VISIBLE);
        benchResultText.setText(R.string.bench_running);

        new Thread(() -> {
            float[] samples;
            try {
                samples = readWavAsset("bench.wav");
            } catch (IOException e) {
                Log.e(TAG, "Failed to read benchmark clip", e);
                runOnUiThread(() -> {
                    benchResultText.setText(getString(R.string.bench_error, e.getMessage()));
                    benchRunning = false;
                    benchButton.setEnabled(true);
                });
                return;
            }
            benchmarkNative(this, samples, samples.length);
        }, "benchmark-load").start();
    }

    // Called from Rust when the benchmark run finishes.
    public void onBenchmarkResult(float audioSecs, float computeSecs, String error) {
        runOnUiThread(() -> {
            benchRunning = false;
            benchButton.setEnabled(true);
            benchResultText.setVisibility(View.VISIBLE);
            if (error != null && !error.isEmpty()) {
                benchResultText.setText(getString(R.string.bench_error, error));
            } else {
                benchResultText.setText(getString(R.string.bench_result,
                        String.format(java.util.Locale.getDefault(), "%.1f", audioSecs),
                        String.format(java.util.Locale.getDefault(), "%.1f", computeSecs),
                        String.format(java.util.Locale.getDefault(), "%.1f",
                                computeSecs > 0 ? audioSecs / computeSecs : 0)));
            }
        });
    }

    /**
     * Reads a 16 kHz mono 16-bit PCM WAV from assets into float samples. Only
     * handles the format the bundled clip is stored in; no general WAV support.
     */
    private float[] readWavAsset(String name) throws IOException {
        byte[] bytes;
        try (java.io.InputStream in = getAssets().open(name);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[64 * 1024];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            bytes = out.toByteArray();
        }

        // Find the "data" chunk instead of assuming a 44-byte header.
        int offset = 12;
        while (offset + 8 <= bytes.length) {
            int chunkSize = (bytes[offset + 4] & 0xff) | ((bytes[offset + 5] & 0xff) << 8)
                    | ((bytes[offset + 6] & 0xff) << 16) | ((bytes[offset + 7] & 0xff) << 24);
            if (bytes[offset] == 'd' && bytes[offset + 1] == 'a'
                    && bytes[offset + 2] == 't' && bytes[offset + 3] == 'a') {
                int start = offset + 8;
                int count = Math.min(chunkSize, bytes.length - start) / 2;
                float[] samples = new float[count];
                for (int i = 0; i < count; i++) {
                    int lo = bytes[start + 2 * i] & 0xff;
                    int hi = bytes[start + 2 * i + 1];
                    samples[i] = ((hi << 8) | lo) / 32768.0f;
                }
                return samples;
            }
            offset += 8 + chunkSize + (chunkSize & 1);
        }
        throw new IOException("no data chunk in " + name);
    }

    // Called from Rust
    public void onStatusUpdate(String status) {
        runOnUiThread(() -> statusText.setText(ModelStore.displayStatus(this, status)));
    }

    private native void initNative(MainActivity activity);

    private native void reloadModelNative(MainActivity activity);

    private native void benchmarkNative(MainActivity activity, float[] samples, int length);
}
