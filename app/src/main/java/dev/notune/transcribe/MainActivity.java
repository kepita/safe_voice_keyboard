package dev.notune.transcribe;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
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

import com.google.android.material.color.MaterialColors;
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
    /** True while the engine's last status is an error (shown under the model card). */
    private boolean statusError;
    private ImageView imeStatusIcon;
    private TextView imeDescText;
    private Button imeSettingsButton;
    private Button micGrantButton;
    private Button modelsButton;
    private TextView themeValueText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // A fresh install starts with the first-start steps; someone who already
        // has the keyboard on (an update) doesn't, and isn't asked again.
        File onboarded = new File(getFilesDir(), Onboarding.DONE_FILE);
        if (savedInstanceState == null && !onboarded.exists()) {
            if (Onboarding.shouldShow(false, isOurKeyboardEnabled())) {
                startActivity(new Intent(this, OnboardingActivity.class));
            } else {
                try {
                    if (!onboarded.createNewFile()) Log.w(TAG, "Could not mark the first start done");
                } catch (java.io.IOException e) {
                    Log.w(TAG, "Could not mark the first start done", e);
                }
            }
        }

        statusText = findViewById(R.id.text_status);
        imeSettingsButton = findViewById(R.id.btn_ime_settings);
        imeStatusIcon = findViewById(R.id.img_ime_status);
        imeDescText = findViewById(R.id.text_ime_desc);
        micGrantButton = findViewById(R.id.btn_mic_grant);
        micGrantButton.setOnClickListener(v -> checkAndRequestPermissions());

        imeSettingsButton.setOnClickListener(v -> {
             Intent intent = new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS);
             startActivity(intent);
        });

        // The optional on-device language model has its own page.
        findViewById(R.id.btn_llm).setOnClickListener(v ->
                startActivity(new Intent(this, LlmActivity.class)));

        // Your languages and their models.
        findViewById(R.id.btn_languages).setOnClickListener(v ->
                startActivity(new Intent(this, LanguagesActivity.class)));

        // The user's dictionary has its own page too.
        findViewById(R.id.btn_dictionary).setOnClickListener(v ->
                startActivity(new Intent(this, DictionaryActivity.class)));

        // The Speak screen's replies, emoji and language have their own page.
        findViewById(R.id.btn_speak_screen).setOnClickListener(v ->
                startActivity(new Intent(this, BigKeysActivity.class)));

        modelsButton = findViewById(R.id.btn_models);
        modelsButton.setOnClickListener(v ->
                startActivity(new Intent(this, ModelsActivity.class)));

        showVersion();

        // Settings stored as marker files in filesDir (readable from the
        // keyboard service and native code).
        bindMarkerSwitch(R.id.switch_auto_record, "auto_record", false);
        // Pause audio and record-in-background default to ON; their marker
        // files are the opt-outs.
        bindMarkerSwitch(R.id.switch_pause_audio, SettingsMigration.PAUSE_AUDIO_OFF, true);
        bindMarkerSwitch(R.id.switch_record_background, "stop_on_hide", true);
        bindMarkerSwitch(R.id.switch_final_full_stop, RustInputMethodService.FINAL_FULL_STOP, false);
        bindMarkerSwitch(R.id.switch_full_stop_space, RustInputMethodService.FULL_STOP_SPACE_OFF, true);

        // Theme: one row showing the current choice; tapping it opens a picker.
        themeValueText = findViewById(R.id.text_theme_value);
        findViewById(R.id.row_theme).setOnClickListener(v -> showThemeDialog());
        updateThemeRow();

        // Keyboard: letters, how keys type, where it opens, and its height in
        // percent of the screen's. All apply the next time the keyboard opens.
        // Each language has its own letters, set in Your languages.
        findViewById(R.id.row_big_letters).setOnClickListener(v ->
                startActivity(new Intent(this, LanguagesActivity.class)));
        CompoundButton lift = findViewById(R.id.switch_big_lift);
        lift.setChecked(BigKeysPrefs.liftToType(this));
        lift.setOnCheckedChangeListener((b, checked) -> BigKeysPrefs.setLiftToType(this, checked));
        CompoundButton fixSpace = findViewById(R.id.switch_big_fix_space);
        fixSpace.setChecked(BigKeysPrefs.fixOnSpace(this));
        fixSpace.setOnCheckedChangeListener((b, checked) -> BigKeysPrefs.setFixOnSpace(this, checked));
        CompoundButton learn = findViewById(R.id.switch_big_learn);
        learn.setChecked(BigKeysPrefs.learnTyping(this));
        learn.setOnCheckedChangeListener((b, checked) -> BigKeysPrefs.setLearnTyping(this, checked));
        findViewById(R.id.btn_hidden_words).setOnClickListener(v -> showHiddenWords());
        findViewById(R.id.btn_forget_learned).setOnClickListener(v ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.big_keys_forget_title)
                        .setMessage(R.string.big_keys_forget_message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.big_keys_forget_button, (d, w) -> {
                            LearnedWords learned = LearnedWords.get(this);
                            learned.forget();
                            learned.saveSoon(this);
                        })
                        .show());
        CompoundButton startSpeak = findViewById(R.id.switch_big_start_speak);
        startSpeak.setChecked(BigKeysPrefs.startOnSpeak(this));
        startSpeak.setOnCheckedChangeListener((b, checked) -> BigKeysPrefs.setStartOnSpeak(this, checked));
        com.google.android.material.slider.Slider height = findViewById(R.id.slider_keyboard_height);
        TextView heightValue = findViewById(R.id.text_keyboard_height);
        int percent = BigKeysPrefs.heightPercent(this);
        height.setValue(percent);
        heightValue.setText(getString(R.string.setting_keyboard_height_value, percent));
        height.setLabelFormatter(v -> getString(R.string.setting_keyboard_height_value, Math.round(v)));
        height.addOnChangeListener((s, value, fromUser) -> {
            heightValue.setText(getString(R.string.setting_keyboard_height_value, Math.round(value)));
            if (fromUser) BigKeysPrefs.setHeightPercent(this, Math.round(value));
        });

        // How fast held delete removes words: one every so many milliseconds,
        // shown in seconds in the phone's own number format.
        com.google.android.material.slider.Slider speed = findViewById(R.id.slider_delete_speed);
        TextView speedValue = findViewById(R.id.text_delete_speed);
        speed.setValueFrom(BigKeysPrefs.DELETE_REPEAT_MIN);
        speed.setValueTo(BigKeysPrefs.DELETE_REPEAT_MAX);
        speed.setStepSize(50);
        int ms = BigKeysPrefs.deleteRepeatMs(this);
        speed.setValue(ms);
        speedValue.setText(deleteSpeedText(ms));
        speed.setLabelFormatter(v -> deleteSpeedText(Math.round(v)));
        speed.addOnChangeListener((s, value, fromUser) -> {
            speedValue.setText(deleteSpeedText(Math.round(value)));
            if (fromUser) BigKeysPrefs.setDeleteRepeatMs(this, Math.round(value));
        });

        // Advanced: CPU threads, the usage metrics, and in debug builds the
        // Debug mode switch and the language model's instructions.
        setupThreadsSpinner();
        setupBackup();
        setupMetrics();
        setupDebugPrompts();

        // Initial check
        updateKeyboardStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Re-check on return from the keyboard settings or the permission prompt.
        updateKeyboardStatus();
        updateLanguages();
        updateModelState();
        updateDictionarySummary();
        updateSpeakChips();
        refreshMetrics();
        // (Re)load the engine: on first start, and after models were added or
        // removed. Reports "Ready" right away if it is already loaded.
        initNative(this);
    }

    /**
     * The Speak screen card's chips: the quick replies and favourite emoji
     * the keyboard shows now, for the language on the key.
     */
    private void updateSpeakChips() {
        com.google.android.material.chip.ChipGroup group = findViewById(R.id.speak_chips);
        group.removeAllViews();
        String code = Languages.current(this);
        android.content.Context language = BigKeysPrefs.localized(this, BigKeysPrefs.locale(code));
        java.util.List<String> items = new java.util.ArrayList<>(
                java.util.Arrays.asList(BigKeysPrefs.replies(language, code)));
        items.addAll(java.util.Arrays.asList(BigKeysPrefs.emoji(this)));
        for (String item : items) {
            if (item == null || item.trim().isEmpty()) continue;
            com.google.android.material.chip.Chip chip = new com.google.android.material.chip.Chip(this);
            chip.setText(item);
            chip.setClickable(false);
            chip.setFocusable(false);
            chip.setEnsureMinTouchTargetSize(false);
            group.addView(chip);
        }
    }

    /** "One word every 0.25 s", in the phone's number format. */
    private String deleteSpeedText(int ms) {
        java.text.NumberFormat f = java.text.NumberFormat.getNumberInstance();
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return getString(R.string.setting_delete_speed_value, f.format(ms / 1000.0));
    }

    /**
     * The languages card: your languages ("French · English"), and until you
     * saved them once, a request to check them (they start as the phone's).
     */
    private void updateLanguages() {
        Languages.apply(this);
        java.util.List<String> names = new java.util.ArrayList<>();
        for (String code : Languages.chosen(this)) names.add(Languages.name(code));
        ((TextView) findViewById(R.id.text_languages)).setText(android.text.TextUtils.join(" \u00b7 ", names));
        // Settings › Keyboard: "French AZERTY · English QWERTY".
        java.util.List<String> letters = new java.util.ArrayList<>();
        for (String code : Languages.chosen(this)) {
            letters.add(getString(R.string.big_keys_letters_of, Languages.name(code), Languages.layout(this, code).label()));
        }
        ((TextView) findViewById(R.id.text_big_letters)).setText(android.text.TextUtils.join(" \u00b7 ", letters));
        boolean confirmed = Languages.confirmed(this);
        TextView desc = findViewById(R.id.text_languages_desc);
        desc.setText(confirmed ? R.string.languages_card_desc : R.string.languages_card_check);
        desc.setTextColor(MaterialColors.getColor(this, confirmed
                ? com.google.android.material.R.attr.colorOnSurfaceVariant : androidx.appcompat.R.attr.colorPrimary, 0));
    }

    /** The dictionary card's counts, once it has any entry. */
    private void updateDictionarySummary() {
        Dictionary.Data dict = Dictionary.load(this);
        TextView summary = findViewById(R.id.text_dictionary_summary);
        boolean any = !dict.words.isEmpty() || !dict.never.isEmpty();
        summary.setVisibility(any ? View.VISIBLE : View.GONE);
        if (any) {
            summary.setText(getString(R.string.dictionary_card_summary,
                    dict.words.size(), dict.never.size()));
        }
    }

    /**
     * Without any speech model (F-Droid builds start without one), nothing
     * that transcribes can work: say so in red and lead to the models screen.
     */
    private void updateModelState() {
        boolean hasModel = ModelStore.hasAnyModel(this);
        findViewById(R.id.text_no_model).setVisibility(hasModel ? View.GONE : View.VISIBLE);
        TextView activeModels = findViewById(R.id.text_active_models);
        activeModels.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        if (hasModel) activeModels.setText(activeModelsText());
        // Only errors are shown; "Ready" and loading need no line of their own.
        statusText.setVisibility(hasModel && statusError ? View.VISIBLE : View.GONE);
        modelsButton.setText(hasModel ? R.string.btn_models : R.string.btn_add_model);
        setStatusIcon(findViewById(R.id.img_model_status), hasModel,
                getString(hasModel ? R.string.models_section : R.string.no_model_short));
        findViewById(R.id.img_llm_status).setVisibility(
                LlmStore.hasModel(this) ? View.VISIBLE : View.GONE);
    }

    /** One line per language of yours: "French: <model>", names in bold. */
    private CharSequence activeModelsText() {
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (String code : Languages.chosen(this)) {
            String model = Languages.model(this, code);
            appendModelLine(text, Languages.name(code), modelDisplayName(Languages.BUILTIN.equals(model) ? "" : model));
        }
        return text;
    }

    private void appendModelLine(SpannableStringBuilder text, String language, String name) {
        if (text.length() > 0) text.append('\n');
        text.append(getString(R.string.main_model_role, language));
        int start = text.length();
        text.append(name);
        text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurface, 0)),
                start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** An imported file without ".gguf", or the bundled model's name for "". */
    private String modelDisplayName(String fileName) {
        if (fileName.isEmpty()) return getString(R.string.models_builtin);
        return ModelStore.isGguf(fileName) ? fileName.substring(0, fileName.length() - 5) : fileName;
    }

    /**
     * Shows whether the keyboard is ready: enabled in the system's keyboard
     * settings, with microphone access for dictation. Once both are done,
     * the card shrinks to its header with a green tick.
     */
    private void updateKeyboardStatus() {
        boolean enabled = isOurKeyboardEnabled();
        boolean micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean ready = enabled && micGranted;
        setStatusIcon(imeStatusIcon, ready, getString(R.string.section_ime_enable));
        imeDescText.setText(enabled && !micGranted ? R.string.voice_status_need_mic : R.string.desc_ime);
        imeSettingsButton.setVisibility(enabled ? View.GONE : View.VISIBLE);
        micGrantButton.setVisibility(micGranted ? View.GONE : View.VISIBLE);
        setCardCompact(ready, findViewById(R.id.ime_header), imeDescText);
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

    /**
     * Usage metrics (on by default, on the phone only, never text): the
     * switch, how many events are kept, the dashboard for the last 7 days, Copy
     * summary, Export CSV (every event, to a file the user picks) and Reset.
     */
    /** Settings › Advanced: export every setting and the personal data to one file, or import one. */
    private void setupBackup() {
        findViewById(R.id.btn_backup_export).setOnClickListener(v -> {
            try {
                exportBackup.launch("safe-voice-keyboard-" + Metrics.day(new java.util.Date()) + ".zip");
            } catch (android.content.ActivityNotFoundException e) {
                snackbar(getString(R.string.backup_export_failed));
            }
        });
        findViewById(R.id.btn_backup_import).setOnClickListener(v -> {
            try {
                importBackup.launch(new String[]{"application/zip", "application/octet-stream"});
            } catch (android.content.ActivityNotFoundException e) {
                snackbar(getString(R.string.backup_import_failed));
            }
        });
    }

    private final ActivityResultLauncher<String> exportBackup = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/zip"), uri -> {
                if (uri == null) return;
                android.content.Context app = getApplicationContext();
                new Thread(() -> {
                    boolean ok;
                    try (OutputStream out = app.getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new IOException("no output stream");
                        Backup.write(app, app.getFilesDir(), out);
                        ok = true;
                    } catch (IOException | RuntimeException e) {
                        Log.w(TAG, "Export failed", e);
                        ok = false;
                    }
                    boolean done = ok;
                    runOnUiThread(() -> snackbar(getString(done
                            ? R.string.backup_exported : R.string.backup_export_failed)));
                }).start();
            });

    private final ActivityResultLauncher<String[]> importBackup = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.backup_import_title)
                        .setMessage(R.string.backup_import_message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.backup_import_button, (d, w) -> restoreBackup(uri))
                        .show();
            });

    /** Replaces the settings and data with the backup's, then starts the app again (fresh caches). */
    private void restoreBackup(android.net.Uri uri) {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                Backup.restore(app.getPackageName(), app.getFilesDir(), in);
                ok = true;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Import failed", e);
                ok = false;
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (!done) {
                    snackbar(getString(R.string.backup_import_failed));
                    return;
                }
                // Everything read before (the keyboard's too) is from before the import:
                // start again from the files.
                Intent restart = new Intent(app, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(restart);
                Runtime.getRuntime().exit(0);
            });
        }).start();
    }

    private void setupMetrics() {
        CompoundButton metricsSwitch = findViewById(R.id.switch_metrics);
        metricsSwitch.setChecked(Metrics.isEnabled(this));
        metricsSwitch.setOnCheckedChangeListener((button, on) -> Metrics.setEnabled(this, on));
        findViewById(R.id.btn_metrics_copy).setOnClickListener(v -> copyMetricsSummary());
        findViewById(R.id.btn_metrics_export).setOnClickListener(v -> {
            try {
                exportMetrics.launch("safe-voice-metrics-" + Metrics.day(new java.util.Date()) + ".csv");
            } catch (android.content.ActivityNotFoundException e) {
                snackbar(getString(R.string.metrics_export_failed));
            }
        });
        findViewById(R.id.btn_metrics_reset).setOnClickListener(v ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.metrics_reset_title)
                        .setMessage(R.string.metrics_reset_message)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.metrics_reset, (d, w) ->
                                Metrics.reset(this, () -> runOnUiThread(() -> {
                                    refreshMetrics();
                                    snackbar(getString(R.string.metrics_reset_done));
                                })))
                        .show());
    }

    /** The event count and the dashboard, read off the main thread. */
    private void refreshMetrics() {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            int n = Metrics.count(app);
            Metrics.Stats stats = Metrics.dashboard(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                TextView count = findViewById(R.id.text_metrics_count);
                count.setText(getResources().getQuantityString(R.plurals.metrics_count, n, n));
                showDashboard(stats);
            });
        }).start();
    }

    /**
     * One block per step (transcription, Auto Fix, voice edit): uses, average
     * length, success and average time, and a line of details.
     */
    private void showDashboard(Metrics.Stats stats) {
        android.widget.LinearLayout box = findViewById(R.id.metrics_dashboard);
        box.removeAllViews();
        if (stats.events == 0) {
            TextView empty = new TextView(this);
            empty.setText(R.string.metrics_no_data);
            empty.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            empty.setTextColor(com.google.android.material.color.MaterialColors.getColor(box,
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            empty.setPadding(0, dp(8), 0, 0);
            box.addView(empty);
            return;
        }
        Metrics.Step d = stats.dictation;
        addStepBlock(box, getString(R.string.metrics_step_transcription), d,
                getString(R.string.metrics_dictation_extra, d.empty, d.cancelled, d.error));
        addStepBlock(box, getString(R.string.metrics_step_auto_fix), stats.autoFix,
                llmExtra(stats.autoFix));
        addStepBlock(box, getString(R.string.metrics_step_voice_edit), stats.voiceEdit,
                llmExtra(stats.voiceEdit));
        if (stats.switchesByKeyTotal() + stats.switchesAutoTotal() > 0) {
            addSwitchBlock(box, stats);
        }
        if (stats.ab.runs > 0) addAbBlock(box, stats.ab);
    }

    /** Auto Fix A/B (debug): how often each side was picked, and its average model time. */
    private void addAbBlock(android.widget.LinearLayout box, Metrics.Ab ab) {
        int onVariant = com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        android.widget.LinearLayout block = new android.widget.LinearLayout(this);
        block.setOrientation(android.widget.LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(10), dp(12), dp(10));
        block.setBackground(rounded(com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorSurfaceContainerHighest), 12));
        TextView name = new TextView(this);
        name.setText(R.string.ab_dashboard_title);
        name.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        block.addView(name);
        block.addView(smallText(getString(R.string.ab_dashboard_line, "A", ab.pickedA, ab.runs,
                abSecs(ab.avgSecsA)), onVariant));
        block.addView(smallText(getString(R.string.ab_dashboard_line, "B", ab.pickedB, ab.runs,
                abSecs(ab.avgSecsB)), onVariant));
        block.addView(smallText(getString(R.string.ab_dashboard_same, ab.same, ab.runs), onVariant));
        block.addView(smallText(getString(R.string.ab_dashboard_no_edit, ab.noEdit, ab.runs), onVariant));
        block.addView(smallText(getString(R.string.ab_dashboard_neither, ab.neither, ab.runs), onVariant));
        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        box.addView(block, params);
    }

    private static String abSecs(double secs) {
        return Double.isNaN(secs) ? "–" : String.format(java.util.Locale.ROOT, "%.1f s", secs);
    }

    /**
     * The layout switches: the total, a bar splitting it into switches made
     * with a key and those the keyboard made by itself, then a row per layout
     * switched to (none for layouts without switches) with both counts.
     */
    private void addSwitchBlock(android.widget.LinearLayout box, Metrics.Stats stats) {
        int keyColor = com.google.android.material.color.MaterialColors.getColor(box,
                androidx.appcompat.R.attr.colorPrimary);
        int autoColor = com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorTertiary);
        int onVariant = com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        int byKey = stats.switchesByKeyTotal();
        int auto = stats.switchesAutoTotal();
        int total = byKey + auto;

        android.widget.LinearLayout block = new android.widget.LinearLayout(this);
        block.setOrientation(android.widget.LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(10), dp(12), dp(10));
        block.setBackground(rounded(com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorSurfaceContainerHighest), 12));

        // Title, with the total on the right.
        android.widget.LinearLayout header = new android.widget.LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText(R.string.metrics_step_switches);
        name.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        header.addView(name, new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView totalView = smallText(String.valueOf(total), onVariant);
        header.addView(totalView);
        block.addView(header);

        // The split: by key, then automatic.
        android.widget.LinearLayout split = new android.widget.LinearLayout(this);
        split.setWeightSum(total);
        addBarPart(split, byKey, keyColor, 5, auto > 0);
        addBarPart(split, auto, autoColor, 5, false);
        android.widget.LinearLayout.LayoutParams splitParams = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        splitParams.topMargin = dp(8);
        splitParams.bottomMargin = dp(6);
        block.addView(split, splitParams);

        // Legend.
        String keyText = getString(R.string.metrics_switch_by_key, byKey, percent((double) byKey / total));
        String autoText = getString(R.string.metrics_switch_auto, auto, percent((double) auto / total));
        android.widget.LinearLayout legendRow = new android.widget.LinearLayout(this);
        legendRow.setOrientation(android.widget.LinearLayout.VERTICAL);
        legendRow.addView(legendItem(keyText, keyColor, onVariant));
        legendRow.addView(legendItem(autoText, autoColor, onVariant));
        block.addView(legendRow);

        // A row per layout: name, bar (both parts on one scale), counts.
        android.widget.TableLayout table = new android.widget.TableLayout(this);
        table.setColumnStretchable(1, true);
        table.setColumnShrinkable(0, true);
        String colKey = getString(R.string.metrics_switch_col_key);
        String colAuto = getString(R.string.metrics_switch_col_auto);
        table.addView(tableRow(smallText(getString(R.string.metrics_switch_col_to), onVariant),
                new View(this), numberText(colKey, onVariant), numberText(colAuto, onVariant)));
        String[] layouts = getResources().getStringArray(R.array.metrics_layouts);
        int max = 0;
        for (Metrics.Layout l : Metrics.Layout.values()) {
            max = Math.max(max, stats.switchesByKey[l.ordinal()] + stats.switchesAuto[l.ordinal()]);
        }
        StringBuilder spoken = new StringBuilder(getString(R.string.metrics_step_switches))
                .append(": ").append(total).append(". ").append(keyText).append(". ").append(autoText);
        for (Metrics.Layout l : Metrics.Layout.values()) {
            int k = stats.switchesByKey[l.ordinal()];
            int a = stats.switchesAuto[l.ordinal()];
            if (k + a == 0) continue;
            String layout = l.ordinal() < layouts.length ? layouts[l.ordinal()] : l.name();
            android.widget.LinearLayout bar = new android.widget.LinearLayout(this);
            bar.setWeightSum(max);
            addBarPart(bar, k, keyColor, 4, a > 0);
            addBarPart(bar, a, autoColor, 4, false);
            TextView label = smallText(layout, 0);
            label.setPadding(0, 0, dp(8), 0);
            TextView keyCount = numberText(k == 0 ? "–" : String.valueOf(k), keyColor);
            TextView autoCount = numberText(a == 0 ? "–" : String.valueOf(a), autoColor);
            table.addView(tableRow(label, bar, keyCount, autoCount));
            spoken.append(". ").append(layout).append(": ").append(colKey).append(' ').append(k)
                    .append(", ").append(colAuto).append(' ').append(a);
        }
        android.widget.LinearLayout.LayoutParams tableParams = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        tableParams.topMargin = dp(6);
        block.addView(table, tableParams);

        // Read as one item by screen readers.
        block.setContentDescription(spoken);
        block.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int i = 0; i < block.getChildCount(); i++) {
            block.getChildAt(i).setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        box.addView(block, params);
    }

    /** One part of a bar, as wide as its share of the bar's weight sum. */
    private void addBarPart(android.widget.LinearLayout bar, int weight, int color, int radiusDp,
                            boolean gapAfter) {
        if (weight <= 0) return;
        View part = new View(this);
        part.setBackground(rounded(color, radiusDp));
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                0, android.widget.LinearLayout.LayoutParams.MATCH_PARENT, weight);
        if (gapAfter) lp.setMarginEnd(dp(2));
        bar.addView(part, lp);
    }

    private android.graphics.drawable.GradientDrawable rounded(int color, int radiusDp) {
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(radiusDp));
        bg.setColor(color);
        return bg;
    }

    /** "■ By key 88 · 56%": a colour square, then the text. */
    private TextView legendItem(String text, int color, int textColor) {
        TextView item = smallText(text, textColor);
        android.graphics.drawable.GradientDrawable square = rounded(color, 3);
        square.setSize(dp(10), dp(10));
        item.setCompoundDrawablesRelativeWithIntrinsicBounds(square, null, null, null);
        item.setCompoundDrawablePadding(dp(6));
        return item;
    }

    /** Body-small text; {@code color} 0 keeps the theme's text colour. */
    private TextView smallText(String text, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        if (color != 0) view.setTextColor(color);
        return view;
    }

    private TextView numberText(String text, int color) {
        TextView view = smallText(text, color);
        view.setGravity(android.view.Gravity.END);
        view.setFontFeatureSettings("tnum");
        view.setPadding(dp(10), 0, 0, 0);
        return view;
    }

    private android.widget.TableRow tableRow(View label, View bar, View key, View auto) {
        android.widget.TableRow row = new android.widget.TableRow(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(2));
        row.addView(label);
        android.widget.TableRow.LayoutParams barParams = new android.widget.TableRow.LayoutParams(0, dp(8));
        barParams.gravity = android.view.Gravity.CENTER_VERTICAL;
        row.addView(bar, barParams);
        row.addView(key);
        row.addView(auto);
        return row;
    }

    /** "Applied 90% · 18.2 tokens/s" for the language model's steps. */
    private String llmExtra(Metrics.Step s) {
        String applied = getString(R.string.metrics_applied,
                percent(s.runs == 0 ? Double.NaN : (double) s.applied / s.runs));
        if (Double.isNaN(s.avgTokPerSec)) return applied;
        return applied + " · " + getString(R.string.metrics_tok_s,
                String.format(java.util.Locale.getDefault(), "%.1f", s.avgTokPerSec));
    }

    private void addStepBlock(android.widget.LinearLayout box, String title, Metrics.Step s,
                              String extra) {
        int onVariant = com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        android.widget.LinearLayout block = new android.widget.LinearLayout(this);
        block.setOrientation(android.widget.LinearLayout.VERTICAL);
        block.setPadding(dp(12), dp(10), dp(12), dp(10));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(com.google.android.material.color.MaterialColors.getColor(box,
                com.google.android.material.R.attr.colorSurfaceContainerHighest));
        block.setBackground(bg);

        TextView name = new TextView(this);
        name.setText(title);
        name.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall);
        block.addView(name);

        String[] labels = {
                getString(R.string.metrics_col_uses), getString(R.string.metrics_col_words),
                getString(R.string.metrics_col_success), getString(R.string.metrics_col_time),
        };
        String[] values = {
                String.valueOf(s.runs),
                Double.isNaN(s.avgWords) ? "—"
                        : String.format(java.util.Locale.getDefault(), "%.0f", s.avgWords),
                percent(s.successRate()),
                Double.isNaN(s.avgSecs) ? "—"
                        : String.format(java.util.Locale.getDefault(), "%.1f s", s.avgSecs),
        };
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        StringBuilder spoken = new StringBuilder(title);
        for (int i = 0; i < labels.length; i++) {
            android.widget.LinearLayout cell = new android.widget.LinearLayout(this);
            cell.setOrientation(android.widget.LinearLayout.VERTICAL);
            TextView value = new TextView(this);
            value.setText(values[i]);
            value.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleLarge);
            TextView label = new TextView(this);
            label.setText(labels[i]);
            label.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelSmall);
            label.setTextColor(onVariant);
            cell.addView(value);
            cell.addView(label);
            row.addView(cell, new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            spoken.append(". ").append(labels[i]).append(": ").append(values[i]);
        }
        android.widget.LinearLayout.LayoutParams rowParams = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(4);
        block.addView(row, rowParams);

        TextView more = new TextView(this);
        more.setText(extra);
        more.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
        more.setTextColor(onVariant);
        block.addView(more);
        spoken.append(". ").append(extra);

        // Read as one item by screen readers.
        block.setContentDescription(spoken);
        block.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int i = 0; i < block.getChildCount(); i++) {
            block.getChildAt(i).setImportantForAccessibility(
                    View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }

        android.widget.LinearLayout.LayoutParams params = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        box.addView(block, params);
    }

    /** A share as a percentage in the user's locale, or "—" when there is none. */
    private static String percent(double share) {
        if (Double.isNaN(share)) return "—";
        java.text.NumberFormat f = java.text.NumberFormat.getPercentInstance();
        f.setMaximumFractionDigits(0);
        return f.format(share);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /**
     * Copies the summary (per version, per step; small enough for the
     * clipboard). Marked sensitive, so it isn't shown in the copy preview
     * nor added to the keyboard's clipboard list.
     */
    private void copyMetricsSummary() {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            String summary = Metrics.summary(app);
            runOnUiThread(() -> {
                try {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    android.content.ClipData clip =
                            android.content.ClipData.newPlainText("metrics", summary);
                    android.os.PersistableBundle extras = new android.os.PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                    cm.setPrimaryClip(clip);
                    snackbar(getString(R.string.metrics_copied));
                } catch (RuntimeException e) {
                    Log.w(TAG, "Copying the metrics failed", e);
                    snackbar(getString(R.string.metrics_export_failed));
                }
            });
        }).start();
    }

    /** Export CSV: every stored event, written to the file the user picked. */
    private final ActivityResultLauncher<String> exportMetrics = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("text/csv"), uri -> {
                if (uri == null) return;
                android.content.Context app = getApplicationContext();
                new Thread(() -> {
                    boolean ok;
                    try (OutputStream out = app.getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new IOException("no output stream");
                        Metrics.writeCsv(app, out);
                        ok = true;
                    } catch (IOException | RuntimeException e) {
                        Log.w(TAG, "Exporting the metrics failed", e);
                        ok = false;
                    }
                    boolean done = ok;
                    runOnUiThread(() -> snackbar(getString(done
                            ? R.string.metrics_exported : R.string.metrics_export_failed)));
                }).start();
            });

    /**
     * Developer mode ({@link DeveloperMode}): its switch, shown while it's on,
     * and the instructions sent to the language model for the clean-up and
     * for the keyboard's voice edit key. Saving a built-in text unchanged
     * keeps following future updates of it. Switched off, the switch goes
     * too, and the app behaves like for everyone else.
     */
    private void setupDebugPrompts() {
        boolean developer = DeveloperMode.isOn(this);
        findViewById(R.id.row_debug_mode).setVisibility(developer ? View.VISIBLE : View.GONE);
        View prompts = findViewById(R.id.advanced_debug_prompts);
        prompts.setVisibility(developer ? View.VISIBLE : View.GONE);
        setupTranscriptionAb();
        CompoundButton fieldInfo = findViewById(R.id.switch_field_info);
        fieldInfo.setOnCheckedChangeListener(null);
        fieldInfo.setChecked(DeveloperMode.fieldInfo(this));
        fieldInfo.setOnCheckedChangeListener((b, show) -> DeveloperMode.setFieldInfo(this, show));
        CompoundButton debugSwitch = findViewById(R.id.switch_debug_mode);
        debugSwitch.setOnCheckedChangeListener(null);
        debugSwitch.setChecked(developer);
        debugSwitch.setOnCheckedChangeListener((button, checked) -> {
            DeveloperMode.set(this, checked);
            if (!checked) {
                findViewById(R.id.row_debug_mode).setVisibility(View.GONE);
                snackbar(getString(R.string.developer_mode_off));
            }
            prompts.setVisibility(checked ? View.VISIBLE : View.GONE);
            // The instructions in use change with the mode.
            ((TextView) findViewById(R.id.edit_llm_prompt)).setText(LlmEngine.prompt(this));
            ((TextView) findViewById(R.id.edit_llm_edit_prompt)).setText(LlmEngine.editPrompt(this));
            LlmEngine.warmUp(this);
        });
        bindDebugPrompt(R.id.edit_llm_prompt, R.id.btn_llm_prompt_save, R.id.btn_llm_prompt_reset,
                LlmEngine.prompt(this), LlmEngine.DEFAULT_PROMPT,
                value -> LlmStore.setCustomPrompt(this, value));
        bindDebugPrompt(R.id.edit_llm_prompt_b, R.id.btn_llm_prompt_b_save,
                R.id.btn_llm_prompt_b_reset,
                LlmEngine.promptB(this), LlmEngine.DEFAULT_PROMPT_B,
                value -> LlmStore.setCustomPromptB(this, value));
        CompoundButton abSwitch = findViewById(R.id.switch_llm_ab);
        abSwitch.setChecked(LlmStore.isAbOn(this));
        abSwitch.setOnCheckedChangeListener((button, on) -> {
            LlmStore.setAbOn(this, on);
            LlmEngine.warmUp(this); // read B's instructions ahead, or voice edit's again
        });
        bindDebugPrompt(R.id.edit_llm_edit_prompt, R.id.btn_llm_edit_prompt_save,
                R.id.btn_llm_edit_prompt_reset,
                LlmEngine.editPrompt(this), LlmEngine.EDIT_PROMPT,
                value -> LlmStore.setCustomEditPrompt(this, value));
    }

    private void bindDebugPrompt(int editId, int saveId, int resetId, String current,
                                 String builtIn, java.util.function.Consumer<String> store) {
        TextView edit = findViewById(editId);
        edit.setText(current);
        findViewById(saveId).setOnClickListener(v -> {
            CharSequence text = edit.getText();
            String value = text == null ? "" : text.toString().trim();
            store.accept(value.equals(builtIn) ? "" : value);
            LlmEngine.warmUp(this); // read the new instructions ahead
            snackbar(getString(R.string.llm_prompt_saved));
        });
        findViewById(resetId).setOnClickListener(v -> {
            store.accept("");
            LlmEngine.warmUp(this);
            edit.setText(builtIn);
            snackbar(getString(R.string.llm_prompt_saved));
        });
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
            updateKeyboardStatus();
        }
    }

    /**
     * Developer mode's transcription A/B: its switch, model B (another
     * installed model, or the same model without the phrase or the language
     * hint), and the results per model, read off the main thread.
     */
    private void setupTranscriptionAb() {
        CompoundButton tab = findViewById(R.id.switch_tab);
        TextView bRow = findViewById(R.id.text_tab_b);
        tab.setOnCheckedChangeListener(null);
        tab.setChecked(TranscriptionAb.isOn(this));
        tab.setOnCheckedChangeListener((button, on) -> {
            TranscriptionAb.set(this, on ? tabChoice() : null);
            showTabB();
        });
        bRow.setOnClickListener(v -> chooseTabB());
        showTabB();
        TextView results = findViewById(R.id.text_tab_results);
        new Thread(() -> {
            String text = ModelMatrix.of(Metrics.events(this)).text();
            runOnUiThread(() -> results.setText(text.isEmpty() ? getString(R.string.tab_results_empty)
                    : text.replace("builtin", "Parakeet Ultra (built in)").replace(".gguf", "")));
        }, "ab-results").start();
    }

    /** B as last chosen, or the first model that isn't the key language's own. */
    private String tabChoice() {
        String saved = getSharedPreferences("developer", MODE_PRIVATE).getString("tab_b", null);
        if (saved != null) return saved;
        String a = Languages.model(this, Languages.current(this));
        for (String m : tabModels()) if (!m.equals(a)) return m;
        return TranscriptionAb.NO_PHRASE;
    }

    /** The installed models, the bundled one first. */
    private java.util.List<String> tabModels() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (ModelStore.hasBuiltinModel(this)) out.add(Languages.BUILTIN);
        out.addAll(ModelStore.importedModels(this));
        return out;
    }

    private String tabLabel(String b) {
        if (TranscriptionAb.NO_PHRASE.equals(b)) return getString(R.string.tab_b_no_phrase);
        if (TranscriptionAb.NO_HINT.equals(b)) return getString(R.string.tab_b_no_hint);
        return TranscriptionAb.display(Languages.BUILTIN.equals(b) ? "builtin" : b);
    }

    private void showTabB() {
        TextView bRow = findViewById(R.id.text_tab_b);
        String b = TranscriptionAb.isOn(this) ? TranscriptionAb.b(this) : tabChoice();
        bRow.setText(getString(R.string.tab_b_row, tabLabel(b)));
    }

    private void chooseTabB() {
        java.util.List<String> choices = tabModels();
        choices.add(TranscriptionAb.NO_PHRASE);
        choices.add(TranscriptionAb.NO_HINT);
        String[] names = new String[choices.size()];
        String current = TranscriptionAb.isOn(this) ? TranscriptionAb.b(this) : tabChoice();
        int checked = 0;
        for (int i = 0; i < names.length; i++) {
            String c = choices.get(i);
            names[i] = TranscriptionAb.NO_PHRASE.equals(c) || TranscriptionAb.NO_HINT.equals(c) ? tabLabel(c)
                    : TranscriptionAb.display(Languages.BUILTIN.equals(c) ? "builtin" : c);
            if (c.equals(current)) checked = i;
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tab_b_title)
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    String b = choices.get(which);
                    getSharedPreferences("developer", MODE_PRIVATE).edit().putString("tab_b", b).apply();
                    if (TranscriptionAb.isOn(this)) TranscriptionAb.set(this, b);
                    showTabB();
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Taps on the version so far, toward developer mode, and when the last one was. */
    private int versionTaps;
    private long lastVersionTap;
    private android.widget.Toast versionToast;

    /**
     * Shows which build this is (versionName, see app/build.gradle.kts).
     * Seven taps on it turn developer mode on, as in Android's settings:
     * from the third, it says how many are left.
     */
    private void showVersion() {
        TextView view = findViewById(R.id.text_version);
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            view.setText(getString(R.string.app_version, name));
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            view.setVisibility(View.GONE);
        }
        view.setOnClickListener(v -> tapVersion());
    }

    private void tapVersion() {
        long now = android.os.SystemClock.elapsedRealtime();
        // A pause of more than 3 s starts the count again.
        if (now - lastVersionTap > 3000) versionTaps = 0;
        lastVersionTap = now;
        if (DeveloperMode.isOn(this)) {
            versionToast(getString(R.string.developer_mode_already));
            return;
        }
        versionTaps++;
        int left = DeveloperMode.TAPS - versionTaps;
        if (left <= 0) {
            versionTaps = 0;
            DeveloperMode.set(this, true);
            setupDebugPrompts();
            versionToast(getString(R.string.developer_mode_on));
        } else if (versionTaps >= 3) {
            versionToast(getResources().getQuantityString(R.plurals.developer_mode_steps, left, left));
        }
    }

    /** One toast at a time: each tap replaces the last. */
    private void versionToast(String text) {
        if (versionToast != null) versionToast.cancel();
        versionToast = android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT);
        versionToast.show();
    }

    // --- Advanced -----------------------------------------------------------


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

    // Called from Rust
    public void onStatusUpdate(String status) {
        runOnUiThread(() -> {
            // No model at all is explained by its own text in the card.
            statusError = status.startsWith("Error") && !ModelStore.NO_MODEL_STATUS.equals(status);
            statusText.setText(ModelStore.displayStatus(this, status));
            statusText.setVisibility(statusError ? View.VISIBLE : View.GONE);
        });
    }

    private native void initNative(MainActivity activity);

    private native void reloadModelNative(MainActivity activity);


    /** The words held on a suggestion ("Don't suggest"): tick some to bring them back. */
    private void showHiddenWords() {
        LearnedWords learned = LearnedWords.get(this);
        java.util.List<String> hidden = learned.hiddenWords();
        if (hidden.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.big_keys_hidden_words)
                    .setMessage(R.string.big_keys_hidden_none)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        String[] items = hidden.toArray(new String[0]);
        boolean[] ticked = new boolean[items.length];
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.big_keys_hidden_words)
                .setMultiChoiceItems(items, ticked, (d, which, on) -> ticked[which] = on)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.big_keys_hidden_bring_back, (d, w) -> {
                    java.util.List<String> back = new java.util.ArrayList<>();
                    for (int k = 0; k < items.length; k++) if (ticked[k]) back.add(items[k]);
                    learned.bringBack(back);
                    learned.saveSoon(this);
                })
                .show();
    }
}
