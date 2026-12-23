package dev.notune.transcribe;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The first start: what the app is, your languages, the speech model (on a
 * build without one: the download starts early and the file is picked after
 * the microphone and keyboard steps), the microphone, switching the keyboard
 * on and choosing it, a first dictation, and a few tips. The steps and the
 * model recommendation are in {@link Onboarding}.
 */
public class OnboardingActivity extends AppCompatActivity {

    private enum Download { NONE, DOWNLOADING, HAVE_FILE }

    /** The restore step: the choice, a backup's contents, restoring, done. */
    private enum Restore { CHOOSE, PREVIEW, RESTORING, RESTORED }

    /** Set when the app starts again after a restore: carry on from the restore step. */
    static final String EXTRA_RESTORED = "restored";

    private List<Onboarding.Step> steps;
    private int index;
    /** Your languages as ticked on the languages step, in your order. */
    private final List<String> selected = new ArrayList<>();
    private List<Onboarding.Choice> choices = new ArrayList<>();
    private int choice;
    private boolean othersOpen;
    private Download download = Download.NONE;
    private boolean micAsked;
    /** The picked file is being copied: its name and how far it is, -1 = size unknown. */
    private String importing;
    private int importPercent = -1;
    private boolean importWrong, importFailed, importChecked;
    private String imported;
    private boolean typedSomething;
    /** Gone to the full languages page: your languages are read back on return. */
    private boolean atLanguagesPage;
    private Restore restore = Restore.CHOOSE;
    /** The backup picked, and what it holds; null before. */
    private Uri backup;
    private Backup.Preview preview;
    private boolean backupWrong;
    /** Your languages and words came from a backup. */
    private boolean restored;

    /** The optional language model (Auto Fix and voice edit): not decided, downloading, file at hand, not now. */
    private enum Llm { NONE, DOWNLOADING, HAVE_FILE, SKIPPED }
    private boolean hasSpeechAtStart, offerLlm;
    private Llm llm = Llm.NONE;
    /** This phone's memory as sold (0: unknown), and the model recommended for it. */
    private int phoneGb;
    private LlmChoice.Model llmRecommended, llmModel;
    private String llmImporting;
    private int llmPercent = -1;
    private boolean llmWrong, llmFailed, llmChecked;
    private String llmImported;

    private LinearLayout content;
    private MaterialButton next, skip;

    private final ActivityResultLauncher<String[]> pickBackup = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) readBackup(uri);
            });

    private final ActivityResultLauncher<Intent> pickLlm = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    importLlm(result.getData().getData());
                }
            });

    private final ActivityResultLauncher<Intent> pickModel = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null && result.getData().getData() != null) {
                    importModel(result.getData().getData());
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_onboarding);
        content = findViewById(R.id.onboarding_content);
        next = findViewById(R.id.onboarding_next);
        skip = findViewById(R.id.onboarding_skip);
        hasSpeechAtStart = ModelStore.hasAnyModel(this);
        offerLlm = !LlmStore.hasModel(this);
        phoneGb = LlmChoice.phoneGb(this);
        llmRecommended = LlmChoice.recommend(phoneGb);
        llmModel = llmRecommended;
        steps = Onboarding.steps(hasSpeechAtStart, offerLlm, false);
        selected.addAll(Languages.chosen(this));
        if (savedInstanceState != null) {
            index = Math.min(savedInstanceState.getInt("index"), steps.size() - 1);
            List<String> saved = savedInstanceState.getStringArrayList("languages");
            if (saved != null && !saved.isEmpty()) {
                selected.clear();
                selected.addAll(saved);
            }
            download = Download.values()[savedInstanceState.getInt("download")];
            choice = savedInstanceState.getInt("choice");
            micAsked = savedInstanceState.getBoolean("micAsked");
            llm = Llm.values()[savedInstanceState.getInt("llm")];
            llmModel = LlmChoice.Model.values()[savedInstanceState.getInt("llmModel", llmRecommended.ordinal())];
            List<Onboarding.Step> before = steps;
            steps = Onboarding.steps(hasSpeechAtStart, offerLlm, llmFile());
            int at = steps.indexOf(before.get(Math.min(savedInstanceState.getInt("index"), before.size() - 1)));
            if (at >= 0) index = at;
            restored = savedInstanceState.getBoolean("restored");
            restore = Restore.values()[savedInstanceState.getInt("restore")];
            if (restore == Restore.PREVIEW || restore == Restore.RESTORING) restore = Restore.CHOOSE;
        } else if (getIntent().getBooleanExtra(EXTRA_RESTORED, false)) {
            // Back after a restore (the app started again, to read everything afresh).
            index = steps.indexOf(Onboarding.Step.RESTORE);
            restore = Restore.RESTORED;
            restored = true;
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
        next.setOnClickListener(v -> onNext());
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("index", index);
        out.putStringArrayList("languages", new ArrayList<>(selected));
        out.putInt("download", download.ordinal());
        out.putInt("choice", choice);
        out.putBoolean("micAsked", micAsked);
        out.putBoolean("restored", restored);
        out.putInt("llm", llm.ordinal());
        out.putInt("llmModel", llmModel.ordinal());
        out.putInt("restore", restore.ordinal());
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Back from the phone's settings, the languages page or the browser.
        if (atLanguagesPage) {
            atLanguagesPage = false;
            selected.clear();
            selected.addAll(Languages.chosen(this));
        }
        if (step() != Onboarding.Step.TRY) show();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // The keyboard picker is a dialog over this screen: its choice shows when it closes.
        if (hasFocus && step() == Onboarding.Step.KEYBOARD) show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        show();
    }

    private Onboarding.Step step() {
        return steps.get(index);
    }

    private void back() {
        // Not while a backup is being written in.
        if (step() == Onboarding.Step.RESTORE && restore == Restore.RESTORING) return;
        // From a backup's contents back to the choice.
        if (step() == Onboarding.Step.RESTORE && restore == Restore.PREVIEW) {
            restore = Restore.CHOOSE;
            show();
            return;
        }
        if (index > 0) {
            index--;
            show();
        }
    }

    private void go(int to) {
        index = Math.max(0, Math.min(steps.size() - 1, to));
        show();
        ((android.widget.ScrollView) findViewById(R.id.onboarding_scroll)).scrollTo(0, 0);
    }

    private void onNext() {
        switch (step()) {
            case RESTORE:
                if (restore == Restore.PREVIEW) {
                    restoreBackup();
                    return;
                }
                break;
            case LANGUAGES:
                saveLanguages();
                break;
            case DONE:
                finishOnboarding();
                return;
            default:
                break;
        }
        go(index + 1);
    }

    /** Done or put off: not shown again; the home screen takes over. */
    private void finishOnboarding() {
        // After a restore this screen started the app on its own: open the home screen.
        if (isTaskRoot()) startActivity(new Intent(this, MainActivity.class));
        try {
            File done = new File(getFilesDir(), Onboarding.DONE_FILE);
            if (!done.exists() && !done.createNewFile()) android.util.Log.w("Onboarding", "Could not mark it done");
        } catch (IOException e) {
            android.util.Log.w("Onboarding", "Could not mark it done", e);
        }
        finish();
    }

    // --- Showing a step ---------------------------------------------------------------

    private void show() {
        content.removeAllViews();
        Onboarding.Step at = step();
        boolean middle = index > 0 && index < steps.size() - 1;
        findViewById(R.id.onboarding_header).setVisibility(middle ? View.VISIBLE : View.INVISIBLE);
        int total = steps.size() - 2;
        ((LinearProgressIndicator) findViewById(R.id.onboarding_progress)).setProgressCompat(index * 100 / total, false);
        ((TextView) findViewById(R.id.onboarding_step)).setText(getString(R.string.onboarding_step, index, total));
        TextView banner = findViewById(R.id.onboarding_banner);
        boolean waiting = at == Onboarding.Step.MIC || at == Onboarding.Step.KEYBOARD;
        boolean speechDl = waiting && download == Download.DOWNLOADING;
        boolean llmDl = waiting && llm == Llm.DOWNLOADING;
        banner.setVisibility(speechDl || llmDl ? View.VISIBLE : View.GONE);
        if (speechDl && llmDl) {
            banner.setText(getString(R.string.onboarding_downloading_banner_two, current().name, llmModel.displayName));
        } else if (speechDl) {
            banner.setText(getString(R.string.onboarding_downloading_banner, current().name, size(current())));
        } else if (llmDl) {
            banner.setText(getString(R.string.onboarding_downloading_banner, llmModel.displayName, size(llmModel.size())));
        }
        skip.setVisibility(View.GONE);
        skip.setOnClickListener(v -> go(index + 1));
        next.setVisibility(View.VISIBLE);
        next.setText(R.string.onboarding_continue);
        switch (at) {
            case WELCOME: showWelcome(); break;
            case RESTORE: showRestore(); break;
            case LANGUAGES: showLanguages(); break;
            case LLM: showLlm(); break;
            case MODEL: showModel(); break;
            case MIC: showMic(); break;
            case KEYBOARD: showKeyboard(); break;
            case IMPORT: showImport(); break;
            case TRY: showTry(); break;
            case DONE: showDone(); break;
        }
    }

    private void showWelcome() {
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_mic);
        icon.setColorFilter(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnPrimary));
        icon.setBackgroundResource(R.drawable.bg_round_tonal);
        icon.setBackgroundTintList(ColorStateList.valueOf(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary)));
        int pad = dp(22);
        icon.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(96), dp(96));
        lp.topMargin = dp(32);
        content.addView(icon, lp);
        add(title(getString(R.string.app_name), 34));
        add(body(getString(R.string.onboarding_welcome_sub), 20));
        int[] points = {R.string.onboarding_point_1, R.string.onboarding_point_2, R.string.onboarding_point_3};
        for (int i = 0; i < points.length; i++) {
            LinearLayout row = new LinearLayout(this);
            TextView n = text(String.valueOf(i + 1), 18);
            n.setTypeface(Typeface.DEFAULT_BOLD);
            n.setTextColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
            n.setMinWidth(dp(24));
            row.addView(n);
            TextView t = text(getString(points[i]), 18);
            row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            add(row, 12);
        }
        boolean builtin = ModelStore.hasBuiltinModel(this);
        boolean any = ModelStore.hasAnyModel(this);
        add(callout(getString(builtin ? R.string.onboarding_model_included
                : any ? R.string.onboarding_model_installed : R.string.onboarding_model_missing), any), 24);
        next.setText(R.string.onboarding_start);
        next.setEnabled(true);
        skip.setText(R.string.onboarding_later);
        skip.setVisibility(View.VISIBLE);
        skip.setOnClickListener(v -> finishOnboarding());
    }

    // --- Restoring a backup -----------------------------------------------------------

    private void showRestore() {
        switch (restore) {
            case CHOOSE:
                add(title(getString(R.string.onboarding_restore_title), 28));
                add(body(getString(R.string.onboarding_restore_body), 18));
                add(choice(R.string.onboarding_restore_new, R.string.onboarding_restore_new_body, v -> {
                    restored = false;
                    go(index + 1);
                }), 20);
                add(choice(R.string.onboarding_restore_yes, R.string.onboarding_restore_yes_body, v -> openBackupPicker()), 12);
                add(note(getString(R.string.onboarding_restore_where)), 16);
                if (backupWrong) add(warning(getString(R.string.onboarding_restore_wrong)), 12);
                // The two choices are the buttons.
                next.setVisibility(View.GONE);
                break;
            case PREVIEW:
                showPreview();
                break;
            case RESTORING:
                add(title(getString(R.string.onboarding_restoring), 28));
                LinearProgressIndicator bar = new LinearProgressIndicator(this);
                bar.setIndeterminate(true);
                add(bar, 20);
                next.setEnabled(false);
                break;
            case RESTORED:
                add(roundIcon(R.drawable.ic_check_circle), 8);
                add(title(getString(R.string.onboarding_restored_title), 28));
                add(body(getString(R.string.onboarding_restored_body), 18));
                add(note(getString(R.string.onboarding_restored_file)), 12);
                next.setEnabled(true);
                break;
        }
    }

    private void openBackupPicker() {
        backupWrong = false;
        try {
            pickBackup.launch(new String[]{"application/zip", "application/octet-stream"});
        } catch (android.content.ActivityNotFoundException e) {
            com.google.android.material.snackbar.Snackbar.make(content, R.string.backup_import_failed,
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
        }
    }

    /** Reads what the picked file holds, changing nothing; a file that isn't a backup says so. */
    private void readBackup(Uri uri) {
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Backup.Preview p;
            try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                p = Backup.preview(app.getPackageName(), app.getFilesDir(), in);
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("Onboarding", "Not a backup", e);
                p = null;
            }
            Backup.Preview read = p;
            runOnUiThread(() -> {
                if (read == null) {
                    backupWrong = true;
                    restore = Restore.CHOOSE;
                } else {
                    backup = uri;
                    preview = read;
                    restore = Restore.PREVIEW;
                }
                show();
            });
        }, "onboarding-backup").start();
    }

    private void showPreview() {
        add(title(getString(R.string.onboarding_preview_title), 28));
        add(body(preview.madeAt > 0 && !preview.version.isEmpty()
                ? getString(R.string.onboarding_preview_made,
                        java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(new java.util.Date(preview.madeAt)),
                        preview.version)
                : getString(R.string.onboarding_preview_made_unknown), 18));
        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        List<String> names = new ArrayList<>();
        for (String code : preview.languages) names.add(Languages.name(code));
        if (!names.isEmpty()) {
            box.addView(okRow(getString(R.string.onboarding_preview_languages,
                    Onboarding.list(names, getString(R.string.onboarding_and)))));
        }
        if (preview.words > 0) {
            box.addView(okRow(getResources().getQuantityString(R.plurals.onboarding_preview_words, preview.words, preview.words)), marginTop(match(), 12));
        }
        if (preview.never > 0) {
            box.addView(okRow(getResources().getQuantityString(R.plurals.onboarding_preview_never, preview.never, preview.never)), marginTop(match(), 12));
        }
        if (preview.learned > 0) {
            box.addView(okRow(getResources().getQuantityString(R.plurals.onboarding_preview_learned, preview.learned, preview.learned)), marginTop(match(), 12));
        }
        if (preview.settings) box.addView(okRow(getString(R.string.onboarding_preview_settings)), marginTop(match(), 12));
        card.addView(box);
        add(card, 16);
        add(callout(getString(R.string.onboarding_preview_not), false), 16);
        next.setText(R.string.onboarding_preview_restore);
        next.setEnabled(true);
        skip.setText(R.string.onboarding_preview_other);
        skip.setVisibility(View.VISIBLE);
        skip.setOnClickListener(v -> {
            restore = Restore.CHOOSE;
            openBackupPicker();
            show();
        });
    }

    /**
     * Replaces this phone's settings and data with the backup's (a fresh
     * install has nothing to lose, so no question first), then starts the
     * app again from the files, on the restore step's "done".
     */
    private void restoreBackup() {
        Uri uri = backup;
        if (uri == null) return;
        restore = Restore.RESTORING;
        show();
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try (java.io.InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                Backup.restore(app.getPackageName(), app.getFilesDir(), in);
                ok = true;
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("Onboarding", "Restore failed", e);
                ok = false;
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (!done) {
                    restore = Restore.CHOOSE;
                    show();
                    com.google.android.material.snackbar.Snackbar.make(content, R.string.backup_import_failed,
                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
                    return;
                }
                // Everything read before is from before the restore: start again from the files.
                startActivity(new Intent(app, OnboardingActivity.class)
                        .putExtra(EXTRA_RESTORED, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                Runtime.getRuntime().exit(0);
            });
        }, "onboarding-restore").start();
    }

    /** One of the restore step's two big choices. */
    private View choice(int titleRes, int bodyRes, View.OnClickListener click) {
        MaterialCardView card = card(false);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(96));
        row.setPadding(dp(16), dp(14), dp(12), dp(14));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(getString(titleRes), 20);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labels.addView(t);
        labels.addView(body(getString(bodyRes), 16), marginTop(match(), 4));
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(row);
        card.setOnClickListener(click);
        return card;
    }

    private void showLanguages() {
        boolean needModel = steps.contains(Onboarding.Step.MODEL);
        add(title(getString(R.string.onboarding_languages_title), 28));
        if (restored) {
            add(callout(getString(R.string.onboarding_languages_from_backup), true));
        } else {
            add(body(getString(needModel ? R.string.onboarding_languages_body_no_model : R.string.onboarding_languages_body), 18));
        }
        for (String code : Onboarding.offered(Languages.fromPhone(Languages.phoneTags()), selected)) {
            add(languageRow(code), 10);
        }
        MaterialButton more = textButton(getString(R.string.onboarding_languages_more));
        more.setOnClickListener(v -> {
            saveLanguages();
            atLanguagesPage = true;
            startActivity(new Intent(this, LanguagesActivity.class));
        });
        add(more, 4);
        next.setEnabled(!selected.isEmpty());
    }

    private View languageRow(String code) {
        MaterialCardView card = card(selected.contains(code));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(64));
        row.setPadding(dp(16), dp(8), dp(8), dp(8));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(Languages.name(code), 19);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        labels.addView(name);
        TextView letters = text(KeyLayout.forLanguage(code).label(), 15);
        letters.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurfaceVariant));
        labels.addView(letters);
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        MaterialCheckBox box = new MaterialCheckBox(this);
        box.setChecked(selected.contains(code));
        box.setClickable(false);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(box);
        card.addView(row);
        boolean on = selected.contains(code);
        // Read out as a checkbox with the language's name and letters.
        androidx.core.view.ViewCompat.setAccessibilityDelegate(card, new androidx.core.view.AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(android.widget.CheckBox.class.getName());
                info.setCheckable(true);
                info.setChecked(on);
            }
        });
        card.setOnClickListener(v -> {
            if (selected.contains(code)) selected.remove(code);
            else selected.add(code);
            // Another model may fit the new languages.
            choice = 0;
            show();
        });
        return card;
    }

    /** Your ticked languages become your languages, in the order ticked; a new one on its usual letters. */
    private void saveLanguages() {
        if (selected.isEmpty()) return;
        Languages.State s = Languages.get(this);
        s.languages.retainAll(selected);
        for (String code : selected) Languages.add(s, code);
        Languages.save(this, s);
    }

    private Onboarding.Choice current() {
        if (choices.isEmpty()) choices = Onboarding.choices(selected);
        return choices.get(Math.min(choice, choices.size() - 1));
    }

    private String size(Onboarding.Choice c) {
        return size(c.size());
    }

    private String size(long bytes) {
        return bytes > 0 ? Formatter.formatShortFileSize(this, bytes) : "";
    }

    private String tag(Onboarding.Choice c, boolean recommended) {
        List<String> parts = new ArrayList<>();
        if (c.tagRes != 0) parts.add(getString(c.tagRes));
        if (recommended) parts.add(getString(R.string.onboarding_recommended));
        return String.join(" · ", parts);
    }

    private void showModel() {
        choices = Onboarding.choices(selected);
        Onboarding.Choice c = current();
        List<String> names = new ArrayList<>();
        for (String code : selected) names.add(Languages.name(code));
        add(title(getString(R.string.onboarding_model_title), 28));
        add(body(getString(R.string.onboarding_model_body, Onboarding.list(names, getString(R.string.onboarding_and))), 18));

        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        TextView name = text(c.name, 20);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(name);
        String tag = tag(c, choice == 0);
        if (!tag.isEmpty()) {
            TextView t = text(tag, 15);
            t.setTextColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
            box.addView(t);
        }
        TextView desc = body(size(c) + " · " + getString(c.descRes), 16);
        box.addView(desc);
        if (download == Download.NONE) {
            MaterialButton get = filledButton(getString(R.string.onboarding_model_download));
            get.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(current().url())));
                    download = Download.DOWNLOADING;
                    othersOpen = false;
                } catch (android.content.ActivityNotFoundException e) {
                    com.google.android.material.snackbar.Snackbar.make(content, R.string.models_no_browser,
                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
                }
                show();
            });
            box.addView(get, marginTop(match(), 12));
        } else {
            box.addView(okRow(getString(download == Download.DOWNLOADING
                    ? R.string.onboarding_model_downloading : R.string.onboarding_model_pick_later)), marginTop(match(), 12));
        }
        card.addView(box);
        add(card, 16);
        if (!size(c).isEmpty()) add(note(getString(R.string.onboarding_model_wifi, size(c))), 12);

        if (download == Download.NONE) {
            if (choices.size() > 1) {
                MaterialButton others = textButton(getString(othersOpen
                        ? R.string.onboarding_model_others_hide : R.string.onboarding_model_others));
                others.setOnClickListener(v -> {
                    othersOpen = !othersOpen;
                    show();
                });
                add(others, 4);
                if (othersOpen) {
                    for (int i = 0; i < choices.size(); i++) {
                        if (i == choice) continue;
                        add(otherRow(i), 8);
                    }
                }
            }
            MaterialButton have = textButton(getString(R.string.onboarding_model_have_file));
            have.setOnClickListener(v -> {
                download = Download.HAVE_FILE;
                show();
            });
            add(have, 0);
        }
        next.setText(download == Download.DOWNLOADING ? R.string.onboarding_continue_downloading : R.string.onboarding_continue);
        next.setEnabled(download != Download.NONE);
    }

    private View otherRow(int i) {
        Onboarding.Choice c = choices.get(i);
        MaterialCardView card = card(false);
        LinearLayout box = column(dp(14));
        TextView name = text(c.name + (c.tagRes != 0 ? " · " + getString(c.tagRes) : ""), 17);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        box.addView(name);
        box.addView(body(size(c) + " · " + getString(c.descRes), 15));
        card.addView(box);
        card.setOnClickListener(v -> {
            choice = i;
            othersOpen = false;
            show();
        });
        return card;
    }

    private boolean micGranted() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void showMic() {
        add(roundIcon(R.drawable.ic_mic), 8);
        add(title(getString(R.string.onboarding_mic_title), 28));
        add(body(getString(R.string.onboarding_mic_body), 18));
        if (micGranted()) {
            add(okRow(getString(R.string.onboarding_mic_allowed)), 16);
        } else {
            // Asked and refused for good: only the app's settings can allow it now.
            boolean blocked = micAsked && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
            MaterialButton allow = outlinedButton(getString(blocked ? R.string.onboarding_mic_settings : R.string.onboarding_mic_allow));
            allow.setOnClickListener(v -> {
                if (blocked) {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null)));
                } else {
                    micAsked = true;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
                }
            });
            add(allow, 16);
            if (micAsked) add(warning(getString(R.string.onboarding_mic_denied)), 12);
        }
        next.setEnabled(micGranted());
        skip.setText(R.string.onboarding_skip);
        skip.setVisibility(micGranted() ? View.GONE : View.VISIBLE);
    }

    private boolean keyboardEnabled() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (getPackageName().equals(info.getPackageName())) return true;
        }
        return false;
    }

    private boolean keyboardChosen() {
        String id = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return id != null && id.startsWith(getPackageName() + "/");
    }

    private void showKeyboard() {
        boolean on = keyboardEnabled(), chosen = on && keyboardChosen();
        add(title(getString(R.string.onboarding_keyboard_title), 28));
        add(body(getString(R.string.onboarding_keyboard_body), 18));
        MaterialButton open = outlinedButton(getString(R.string.onboarding_keyboard_on_button));
        open.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        add(keyboardCard(1, on, !on, R.string.onboarding_keyboard_on_title, R.string.onboarding_keyboard_on_body, on ? null : open), 16);
        MaterialButton pick = outlinedButton(getString(R.string.onboarding_keyboard_choose_button));
        pick.setEnabled(on);
        pick.setOnClickListener(v -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        });
        add(keyboardCard(2, chosen, on && !chosen, R.string.onboarding_keyboard_choose_title,
                R.string.onboarding_keyboard_choose_body, chosen ? null : pick), 12);
        next.setEnabled(on && chosen);
    }

    private View keyboardCard(int n, boolean done, boolean active, int titleRes, int bodyRes, View button) {
        MaterialCardView card = card(false);
        LinearLayout box = column(dp(16));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = text(done ? "✓" : String.valueOf(n), 17);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackgroundResource(R.drawable.bg_round_tonal);
        int bg = done ? ContextCompat.getColor(this, R.color.status_ok)
                : active ? MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary)
                : MaterialColors.getColor(content, com.google.android.material.R.attr.colorSurfaceContainerHighest);
        badge.setBackgroundTintList(ColorStateList.valueOf(bg));
        badge.setTextColor(done || active ? 0xFFFFFFFF
                : MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurfaceVariant));
        head.addView(badge, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView t = text(getString(titleRes), 19);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.setMarginStart(dp(12));
        head.addView(t, tl);
        box.addView(head);
        box.addView(body(getString(bodyRes), 16), marginTop(match(), 10));
        if (button != null) box.addView(button, marginTop(wrap(), 12));
        card.addView(box);
        return card;
    }

    private boolean llmFile() {
        return llm == Llm.DOWNLOADING || llm == Llm.HAVE_FILE;
    }

    /** The steps again after the language model choice changed, staying on the step shown. */
    private void refreshSteps() {
        Onboarding.Step at = step();
        steps = Onboarding.steps(hasSpeechAtStart, offerLlm, llmFile());
        int i = steps.indexOf(at);
        index = i >= 0 ? i : Math.min(index, steps.size() - 1);
    }

    // --- The language model: Auto Fix and voice edit (optional) -----------------------

    private void showLlm() {
        add(title(getString(R.string.onboarding_llm_title), 28));
        TextView optional = text(getString(R.string.onboarding_llm_optional), 14);
        optional.setTypeface(Typeface.DEFAULT_BOLD);
        optional.setBackgroundResource(R.drawable.bg_callout);
        optional.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSecondaryContainer));
        optional.setPadding(dp(10), dp(4), dp(10), dp(4));
        optional.setLayoutParams(wrap());
        add(optional, 10);
        add(body(getString(R.string.onboarding_llm_body), 18), 12);

        MaterialCardView fix = card(false);
        LinearLayout fixBox = column(dp(16));
        TextView fixTitle = text(getString(R.string.onboarding_llm_fix_title), 18);
        fixTitle.setTypeface(Typeface.DEFAULT_BOLD);
        fixBox.addView(fixTitle);
        TextView before = body(getString(R.string.onboarding_llm_fix_before), 15);
        before.setPaintFlags(before.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        fixBox.addView(before, marginTop(match(), 8));
        fixBox.addView(text(getString(R.string.onboarding_llm_fix_after), 16), marginTop(match(), 4));
        fixBox.addView(note(getString(R.string.onboarding_llm_fix_body)), marginTop(match(), 8));
        fix.addView(fixBox);
        add(fix, 16);

        MaterialCardView edit = card(false);
        LinearLayout editBox = column(dp(16));
        TextView editTitle = text(getString(R.string.onboarding_llm_edit_title), 18);
        editTitle.setTypeface(Typeface.DEFAULT_BOLD);
        editBox.addView(editTitle);
        editBox.addView(text(getString(R.string.onboarding_llm_edit_body), 16), marginTop(match(), 8));
        edit.addView(editBox);
        add(edit, 12);

        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        TextView name = text(llmModel.displayName, 20);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(name);
        if (llmModel == llmRecommended) {
            TextView tag = text(phoneGb > 0 ? getString(R.string.llm_recommended_for_phone, phoneGb)
                    : getString(R.string.onboarding_recommended), 15);
            tag.setTextColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
            box.addView(tag);
        }
        box.addView(body(size(llmModel.size()) + " · " + getString(llmModel == LlmChoice.Model.GEMMA
                ? R.string.llm_desc_gemma4_e2b : R.string.llm_desc_qwen35_2b), 16));
        if (llm == Llm.NONE || llm == Llm.SKIPPED) {
            MaterialButton get = filledButton(getString(R.string.onboarding_model_download));
            get.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(llmModel.url)));
                    llm = Llm.DOWNLOADING;
                    refreshSteps();
                    go(index + 1);
                } catch (android.content.ActivityNotFoundException e) {
                    com.google.android.material.snackbar.Snackbar.make(content, R.string.models_no_browser,
                            com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
                }
            });
            box.addView(get, marginTop(match(), 12));
        } else {
            box.addView(okRow(getString(llm == Llm.DOWNLOADING
                    ? R.string.onboarding_model_downloading : R.string.onboarding_model_pick_later)), marginTop(match(), 12));
        }
        card.addView(box);
        add(card, 16);

        if (llm == Llm.NONE || llm == Llm.SKIPPED) {
            LlmChoice.Model other = llmModel.other();
            MaterialButton instead = textButton(getString(R.string.onboarding_llm_instead, other.displayName, size(other.size())));
            instead.setOnClickListener(v -> {
                llmModel = other;
                show();
            });
            add(instead, 4);
            MaterialButton have = textButton(getString(R.string.onboarding_model_have_file));
            have.setOnClickListener(v -> {
                llm = Llm.HAVE_FILE;
                refreshSteps();
                go(index + 1);
            });
            add(have, 0);
            add(note(getString(R.string.onboarding_llm_wifi, size(llmModel.size()))), 8);
            // Download, I have the file, or Not now: the step's own buttons.
            next.setVisibility(View.GONE);
            skip.setText(R.string.onboarding_llm_not_now);
            skip.setVisibility(View.VISIBLE);
            skip.setOnClickListener(v -> {
                llm = Llm.SKIPPED;
                refreshSteps();
                go(index + 1);
            });
        } else {
            next.setText(llm == Llm.DOWNLOADING ? R.string.onboarding_continue_downloading : R.string.onboarding_continue);
            next.setEnabled(true);
        }
    }

    private void showImport() {
        boolean needSpeech = !hasSpeechAtStart;
        boolean wantLlm = offerLlm && llmFile();
        add(title(getString(needSpeech && wantLlm ? R.string.onboarding_import_files_title
                : needSpeech ? R.string.onboarding_import_title : R.string.onboarding_import_llm_title), 28));
        boolean speechReady = ModelStore.hasAnyModel(this) && importing == null;
        if (needSpeech) {
            if (wantLlm) add(sectionLabel(getString(R.string.onboarding_import_speech)), 20);
            showSpeechImport(speechReady);
        }
        if (wantLlm) {
            if (needSpeech) add(sectionLabel(getString(R.string.onboarding_import_llm)), 28);
            showLlmImport();
        }
        next.setEnabled((!needSpeech || speechReady) && importing == null && llmImporting == null);
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurfaceVariant));
        return t;
    }

    private void showLlmImport() {
        if (llmImporting != null) {
            LinearProgressIndicator bar = new LinearProgressIndicator(this);
            bar.setIndeterminate(llmPercent < 0);
            if (llmPercent >= 0) bar.setProgressCompat(llmPercent, false);
            add(bar, 16);
            add(body(getString(R.string.onboarding_import_copying, llmImporting, Math.max(0, llmPercent)), 17), 8);
        } else if (LlmStore.hasModel(this)) {
            add(okRow(getString(R.string.onboarding_import_llm_ready, llmImported != null ? llmImported : llmModel.displayName)), 16);
        } else {
            add(body(getString(R.string.onboarding_import_llm_body, llmModel.displayName), 17), 8);
            MaterialButton pick = filledButton(getString(R.string.onboarding_import_pick));
            pick.setOnClickListener(v -> {
                llmWrong = false;
                llmFailed = false;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                pickLlm.launch(intent);
            });
            add(pick, 16);
            if (llmWrong) add(warning(getString(R.string.onboarding_import_llm_wrong)), 12);
            if (llmFailed) add(warning(getString(R.string.models_import_failed)), 12);
            MaterialButton later = textButton(getString(R.string.onboarding_import_later));
            later.setOnClickListener(v -> {
                llm = Llm.SKIPPED;
                refreshSteps();
                show();
            });
            add(later, 4);
        }
    }

    /** Copies the picked language model in, checks it against the published one, then selects it. */
    private void importLlm(Uri uri) {
        String name = ModelImporter.name(this, uri);
        long size = ModelImporter.size(this, uri);
        if (name == null || !ModelStore.isGguf(name) || Onboarding.looksLikeSpeechModel(name)) {
            llmWrong = true;
            show();
            return;
        }
        if (!ModelImporter.hasRoom(this, size)) {
            com.google.android.material.snackbar.Snackbar.make(content, R.string.models_import_no_space,
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
            return;
        }
        File dest = ModelImporter.destination(LlmStore.dir(this), name);
        if (dest == null) {
            llmFailed = true;
            show();
            return;
        }
        File tmp = new File(dest.getParentFile(), name + ".part");
        llmImporting = name;
        llmPercent = size > 0 ? 0 : -1;
        show();
        new Thread(() -> {
            String sha256 = ModelImporter.copy(this, uri, tmp, size, pct -> runOnUiThread(() -> {
                llmPercent = pct;
                if (step() == Onboarding.Step.IMPORT) show();
            }));
            runOnUiThread(() -> {
                llmImporting = null;
                if (sha256 == null) {
                    tmp.delete();
                    llmFailed = true;
                    show();
                    return;
                }
                KnownModels.Known known = KnownModels.find(name);
                if (known != null && !known.matches(tmp.length(), sha256)) {
                    ModelsActivity.confirmChecksumMismatch(this, name,
                            () -> installLlm(tmp, dest, name, false),
                            () -> {
                                tmp.delete();
                                show();
                            });
                } else {
                    installLlm(tmp, dest, name, known != null);
                }
            });
        }, "onboarding-llm-import").start();
    }

    private void installLlm(File tmp, File dest, String name, boolean checked) {
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            llmFailed = true;
        } else {
            llmImported = name.substring(0, name.length() - 5);
            llmChecked = checked;
            // The keyboard's ✨ and voice edit keys use it from now on.
            LlmStore.setSelected(this, name);
            LlmEngine.warmUp(this);
        }
        show();
    }

    private void showSpeechImport(boolean ready) {
        if (!ready) {
            add(body(getString(download == Download.DOWNLOADING
                    ? R.string.onboarding_import_body_downloading : R.string.onboarding_import_body), 18));
        }
        if (importing != null) {
            LinearProgressIndicator bar = new LinearProgressIndicator(this);
            bar.setIndeterminate(importPercent < 0);
            if (importPercent >= 0) bar.setProgressCompat(importPercent, false);
            add(bar, 20);
            add(body(getString(R.string.onboarding_import_copying, importing, Math.max(0, importPercent)), 17), 8);
        } else if (ready) {
            String name = imported != null ? imported : current().name;
            add(okRow(getString(importChecked ? R.string.onboarding_import_ready_checked
                    : R.string.onboarding_import_ready, name)), 20);
        } else {
            MaterialButton pick = filledButton(getString(R.string.onboarding_import_pick));
            pick.setOnClickListener(v -> {
                importWrong = false;
                importFailed = false;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                pickModel.launch(intent);
            });
            add(pick, 20);
            if (importWrong) add(warning(getString(R.string.onboarding_import_wrong)), 12);
            if (importFailed) add(warning(getString(R.string.models_import_failed)), 12);
        }
    }

    /** Copies the picked model in, checks it against the published one, then hands it to your languages. */
    private void importModel(Uri uri) {
        String name = ModelImporter.name(this, uri);
        long size = ModelImporter.size(this, uri);
        if (name == null || !ModelStore.isGguf(name)) {
            importWrong = true;
            show();
            return;
        }
        if (!ModelImporter.hasRoom(this, size)) {
            com.google.android.material.snackbar.Snackbar.make(content, R.string.models_import_no_space,
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG).show();
            return;
        }
        File dest = ModelImporter.destination(this, name);
        if (dest == null) {
            importFailed = true;
            show();
            return;
        }
        File tmp = new File(dest.getParentFile(), name + ".part");
        importing = name;
        importPercent = size > 0 ? 0 : -1;
        show();
        new Thread(() -> {
            String sha256 = ModelImporter.copy(this, uri, tmp, size, pct -> runOnUiThread(() -> {
                importPercent = pct;
                if (step() == Onboarding.Step.IMPORT) show();
            }));
            runOnUiThread(() -> {
                importing = null;
                if (sha256 == null) {
                    tmp.delete();
                    importFailed = true;
                    show();
                    return;
                }
                KnownModels.Known known = KnownModels.find(name);
                if (known != null && !known.matches(tmp.length(), sha256)) {
                    ModelsActivity.confirmChecksumMismatch(this, name,
                            () -> install(tmp, dest, name, false),
                            () -> {
                                tmp.delete();
                                show();
                            });
                } else {
                    install(tmp, dest, name, known != null);
                }
            });
        }, "onboarding-import").start();
    }

    private void install(File tmp, File dest, String name, boolean checked) {
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            importFailed = true;
        } else {
            imported = ModelStore.isGguf(name) ? name.substring(0, name.length() - 5) : name;
            importChecked = checked;
            // Your languages take it if it is the best for them.
            Languages.apply(this);
        }
        show();
    }

    private void showTry() {
        add(title(getString(R.string.onboarding_try_title), 28));
        add(body(getString(R.string.onboarding_try_body), 18));
        EditText field = new EditText(this);
        field.setHint(R.string.onboarding_try_hint);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        field.setMinLines(3);
        field.setGravity(Gravity.TOP | Gravity.START);
        field.setPadding(dp(16), dp(14), dp(16), dp(14));
        field.setBackgroundResource(R.drawable.bg_callout);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override
            public void afterTextChanged(Editable s) {
                // Only the buttons change: rebuilding the step would close the keyboard.
                typedSomething = s.toString().trim().length() > 0;
                next.setEnabled(typedSomething);
                skip.setVisibility(typedSomething ? View.GONE : View.VISIBLE);
            }
        });
        add(field, 20);
        add(note(getString(R.string.onboarding_try_other)), 12);
        if (LlmStore.hasModel(this)) add(callout(getString(R.string.onboarding_try_llm), false), 12);
        next.setEnabled(typedSomething);
        skip.setText(R.string.onboarding_skip);
        skip.setVisibility(typedSomething ? View.GONE : View.VISIBLE);
    }

    private void showDone() {
        add(roundIcon(R.drawable.ic_check_circle), 24);
        add(title(getString(R.string.onboarding_done_title), 30));
        String key = Languages.label(selected.isEmpty() ? Languages.current(this) : selected.get(0));
        add(tip(getString(R.string.onboarding_tip_language, key)), 16);
        add(tip(getString(R.string.onboarding_tip_word)), 12);
        add(tip(getString(R.string.onboarding_tip_words)), 12);
        if (LlmStore.hasModel(this)) {
            add(tip(getString(R.string.onboarding_tip_fix)), 12);
            add(tip(getString(R.string.onboarding_tip_edit)), 12);
        } else if (offerLlm) {
            add(tip(getString(R.string.onboarding_tip_llm_later)), 12);
        }
        next.setText(R.string.onboarding_done_button);
        next.setEnabled(true);
    }

    // --- Building blocks --------------------------------------------------------------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void add(View v) {
        add(v, 16);
    }

    private void add(View v, int topDp) {
        LinearLayout.LayoutParams lp = v.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) v.getLayoutParams() : match();
        lp.topMargin = content.getChildCount() == 0 ? 0 : dp(topDp);
        content.addView(v, lp);
    }

    private LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams marginTop(LinearLayout.LayoutParams lp, int dp) {
        lp.topMargin = dp(dp);
        return lp;
    }

    private TextView text(CharSequence s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurface));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private TextView title(String s, int sp) {
        TextView t = text(s, sp);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        androidx.core.view.ViewCompat.setAccessibilityHeading(t, true);
        return t;
    }

    private TextView body(String s, int sp) {
        TextView t = text(s, sp);
        t.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSurfaceVariant));
        return t;
    }

    private TextView note(String s) {
        return body(s, 15);
    }

    private TextView warning(String s) {
        TextView t = text(s, 16);
        t.setTextColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorError));
        return t;
    }

    private TextView callout(String s, boolean ok) {
        TextView t = text(s, 16);
        t.setBackgroundResource(R.drawable.bg_callout);
        t.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSecondaryContainer));
        t.setPadding(dp(16), dp(14), dp(16), dp(14));
        if (ok) {
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check_circle, 0, 0, 0);
            t.setCompoundDrawablePadding(dp(12));
            androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(t,
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok)));
        }
        return t;
    }

    private TextView okRow(String s) {
        TextView t = text(s, 17);
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check_circle, 0, 0, 0);
        t.setCompoundDrawablePadding(dp(12));
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(t,
                    ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok)));
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    private TextView tip(String s) {
        TextView t = text(s, 17);
        t.setBackgroundResource(R.drawable.bg_callout);
        t.setTextColor(MaterialColors.getColor(content, com.google.android.material.R.attr.colorOnSecondaryContainer));
        t.setPadding(dp(16), dp(14), dp(16), dp(14));
        return t;
    }

    private ImageView roundIcon(int res) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(res);
        icon.setColorFilter(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
        icon.setBackgroundResource(R.drawable.bg_round_tonal);
        int pad = dp(20);
        icon.setPadding(pad, pad, pad, pad);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(88), dp(88)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private LinearLayout column(int pad) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    private MaterialCardView card(boolean strong) {
        MaterialCardView card = new MaterialCardView(this, null, com.google.android.material.R.attr.materialCardViewOutlinedStyle);
        card.setRadius(dp(18));
        card.setStrokeWidth(dp(strong ? 2 : 1));
        if (strong) card.setStrokeColor(MaterialColors.getColor(content, androidx.appcompat.R.attr.colorPrimary));
        card.setLayoutParams(match());
        return card;
    }

    private MaterialButton filledButton(String s) {
        MaterialButton b = new MaterialButton(this);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(56));
        return b;
    }

    private MaterialButton outlinedButton(String s) {
        MaterialButton b = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(56));
        b.setLayoutParams(wrap());
        return b;
    }

    private MaterialButton textButton(String s) {
        MaterialButton b = new MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(52));
        b.setLayoutParams(wrap());
        return b;
    }
}
