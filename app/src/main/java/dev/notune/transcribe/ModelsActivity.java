package dev.notune.transcribe;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.speech.RecognizerIntent;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Lets the user pick the speech model: the built-in Parakeet model (not in
 * F-Droid builds), or any transcribe.cpp GGUF model imported from a locally
 * downloaded file. Import goes through the system file picker (SAF), so the
 * app itself needs no internet or storage permission — download links are
 * only *shown* here and open in the browser. Without any model, the screen
 * leads through downloading the recommended one and importing it.
 *
 * The selection is stored as marker files in filesDir (same pattern as the
 * other settings), read by the Rust engine loader:
 *   - {@code active_model}: see {@link ModelStore}.
 *   - {@code model_language}: optional language hint for GGUF models.
 *   - {@code english_model}: optional second, English model that voice input
 *     can switch to while recording (see {@link ModelStore}).
 * Both roles are set right in the model list (International / English chips
 * on each row), and an import asks which role the new model takes.
 */
public class ModelsActivity extends AppCompatActivity {
    private static final String TAG = "ModelsActivity";
    /** Keep this much free space beyond the model file itself. */
    private static final long FREE_SPACE_MARGIN = 64L * 1024 * 1024;

    static {
        try {
            System.loadLibrary("c++_shared");
        } catch (UnsatisfiedLinkError e) {
            Log.w(TAG, "Failed to load c++_shared", e);
        }
        System.loadLibrary("android_transcribe_app");
    }

    /** One entry in the curated download list. Names are proper nouns and stay
     *  untranslated; tags and descriptions are string resources so they localize. */
    private static final class ModelLink {
        final String name;
        /** Best / Light / Extra light, or 0 for none. */
        final int tagRes;
        final int descRes;
        final String size;
        final String url;

        ModelLink(String name, int tagRes, int descRes, String size, String url) {
            this.name = name;
            this.tagRes = tagRes;
            this.descRes = descRes;
            this.size = size;
            this.url = url;
        }
    }

    private static final String HF = "https://huggingface.co/handy-computer/";

    /** The English-only models, best first (the English role in the list). */
    private static final ModelLink[] ENGLISH_LINKS = {
            new ModelLink("Parakeet Unified EN 0.6B", R.string.model_tag_best, R.string.model_desc_unified_best,
                    "731 MB", HF + "parakeet-unified-en-0.6b-gguf/resolve/main/parakeet-unified-en-0.6b-Q8_0.gguf"),
            new ModelLink("Parakeet Unified EN 0.6B", R.string.model_tag_light, R.string.model_desc_unified_light,
                    "477 MB", HF + "parakeet-unified-en-0.6b-gguf/resolve/main/parakeet-unified-en-0.6b-Q4_K_M.gguf"),
            new ModelLink("Parakeet TDT 110M", R.string.model_tag_extra_light, R.string.model_desc_parakeet110m,
                    "135 MB", HF + "parakeet-tdt_ctc-110m-gguf/resolve/main/parakeet-tdt_ctc-110m-Q8_0.gguf"),
    };

    /** Models that detect the language by themselves, best first. */
    private static final ModelLink[] INTERNATIONAL_LINKS = {
            new ModelLink("Parakeet Ultra", R.string.model_tag_best, R.string.model_desc_ultra_best,
                    "740 MB", HF + "parakeet-ultra-gguf/resolve/main/parakeet-ultra-Q8_0.gguf"),
            new ModelLink("Parakeet Ultra", R.string.model_tag_light, R.string.model_desc_ultra_light,
                    "486 MB", HF + "parakeet-ultra-gguf/resolve/main/parakeet-ultra-Q4_K_M.gguf"),
            new ModelLink("Nemotron 3.5 Streaming 0.6B", 0, R.string.model_desc_nemotron,
                    "473 MB", HF + "nemotron-3.5-asr-streaming-0.6b-gguf/resolve/main/nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf"),
            new ModelLink("Whisper Large-v3-Turbo", 0, R.string.model_desc_whisper_turbo,
                    "845 MB", HF + "whisper-large-v3-turbo-gguf/resolve/main/whisper-large-v3-turbo-Q8_0.gguf"),
            new ModelLink("Whisper Small", 0, R.string.model_desc_whisper_small,
                    "257 MB", HF + "whisper-small-gguf/resolve/main/whisper-small-Q8_0.gguf"),
            new ModelLink("SenseVoice Small", 0, R.string.model_desc_sensevoice,
                    "241 MB", HF + "SenseVoiceSmall-gguf/resolve/main/SenseVoiceSmall-Q8_0.gguf"),
    };

    /** The whole catalog, below either list. */
    private static final String OTHER_MODELS_URL = "https://huggingface.co/handy-computer";

    private LinearLayout modelList;
    private TextView statusText;
    private View importArea;
    private ProgressBar importBar;
    private TextView importText;
    private Button importButton;
    private Spinner languageSpinner;
    private Button benchButton;
    private Button testButton;
    private ModelChoiceToggle modelChoice;
    private TextView benchResultText;
    private boolean benchRunning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_models);

        modelList = findViewById(R.id.model_list);
        statusText = findViewById(R.id.txt_model_status);
        importArea = findViewById(R.id.import_area);
        importBar = findViewById(R.id.import_progress);
        importText = findViewById(R.id.txt_import);
        importButton = findViewById(R.id.btn_import);
        languageSpinner = findViewById(R.id.spinner_language);

        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            pickModel.launch(intent);
        });

        findViewById(R.id.btn_model_links).setOnClickListener(v -> showLinksDialog());
        findViewById(R.id.btn_download_recommended).setOnClickListener(v ->
                openInBrowser(ModelStore.RECOMMENDED_URL));
        if (!ModelStore.hasBuiltinModel(this)) {
            ((TextView) findViewById(R.id.txt_models_desc)).setText(R.string.models_desc_no_builtin);
        }

        setupLanguageSpinner();

        com.google.android.material.materialswitch.MaterialSwitch translateSwitch =
                findViewById(R.id.switch_translate);
        translateSwitch.setChecked(!readConfig("model_translate").isEmpty());
        translateSwitch.setOnCheckedChangeListener((btn, checked) -> {
            writeConfig("model_translate", checked ? "1" : "");
            setStatus(getString(R.string.models_loading));
            reloadModelNative(this);
        });

        benchButton = findViewById(R.id.btn_benchmark);
        benchResultText = findViewById(R.id.text_bench_result);
        benchButton.setOnClickListener(v -> runBenchmark());
        testButton = findViewById(R.id.btn_voice_try);
        testButton.setOnClickListener(v -> launchVoiceTest());
        // Which model the test and benchmark use. It's voice input's own
        // choice, so the test popup opens with it.
        modelChoice = ModelChoiceToggle.bind(this, findViewById(android.R.id.content),
                english -> benchResultText.setVisibility(View.GONE));

        refreshList();
    }

    // --- Language selection -------------------------------------------------

    /**
     * Locales offered in the language dropdown. The empty tag is the model's
     * automatic mode; display names come from {@link Locale#getDisplayName()},
     * so they follow the device language without needing translations. Tags a
     * model doesn't support are degraded by the engine at run time.
     */
    private static final String[] LANGUAGE_TAGS = {
            "", "bg-BG", "hr-HR", "cs-CZ", "da-DK", "nl-NL", "en-US", "en-GB",
            "et-EE", "fi-FI", "fr-FR", "de-DE", "el-GR", "hu-HU", "it-IT",
            "lv-LV", "lt-LT", "mt-MT", "pl-PL", "pt-PT", "pt-BR", "ro-RO",
            "ru-RU", "sk-SK", "sl-SI", "es-ES", "sv-SE", "uk-UA",
            "ar-SA", "zh-CN", "hi-IN", "ja-JP", "ko-KR", "tr-TR",
    };

    private void setupLanguageSpinner() {
        String stored = readConfig("model_language");

        List<String> tags = new ArrayList<>(Arrays.asList(LANGUAGE_TAGS));
        // A value from an older version (free-text field) stays selectable.
        if (!stored.isEmpty() && !tags.contains(stored)) {
            tags.add(stored);
        }

        List<String> labels = new ArrayList<>(tags.size());
        for (String tag : tags) {
            labels.add(tag.isEmpty()
                    ? getString(R.string.models_language_auto)
                    : Locale.forLanguageTag(tag).getDisplayName() + " (" + tag + ")");
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languageSpinner.setAdapter(adapter);
        languageSpinner.setSelection(Math.max(0, tags.indexOf(stored)), false);
        languageSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String tag = tags.get(position);
                if (tag.equals(readConfig("model_language"))) return;
                writeConfig("model_language", tag);
                snackbar(getString(R.string.models_language_saved));
                setStatus(getString(R.string.models_loading));
                reloadModelNative(ModelsActivity.this);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    // --- Model list -------------------------------------------------------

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

    private void refreshList() {
        modelList.removeAllViews();
        String active = ModelStore.ensureValidSelection(this);
        String english = ModelStore.ensureValidEnglishSelection(this);
        List<String> names = ModelStore.importedModels(this);
        boolean builtin = ModelStore.hasBuiltinModel(this);

        findViewById(R.id.no_model_area).setVisibility(
                builtin || !names.isEmpty() ? View.GONE : View.VISIBLE);
        // The roles explanation; without any model the no-model hint explains instead.
        findViewById(R.id.txt_models_roles).setVisibility(
                (builtin ? 1 : 0) + names.size() > 0 ? View.VISIBLE : View.GONE);

        if (builtin) {
            addModelRow(getString(R.string.models_builtin),
                    getString(R.string.models_builtin_sub), null,
                    active.isEmpty(), ModelStore.ENGLISH_BUILTIN.equals(english));
        }
        for (String name : names) {
            String size = Formatter.formatShortFileSize(
                    this, new File(ModelStore.modelsDir(this), name).length());
            addModelRow(name, size, name, name.equals(active), name.equals(english));
        }
        boolean hasModel = builtin || !names.isEmpty();
        benchButton.setEnabled(hasModel && !benchRunning);
        testButton.setEnabled(hasModel && checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED);
        // The English role may have changed: re-check whether to offer the switch.
        if (modelChoice != null) modelChoice.refresh();
    }

    /**
     * Adds one model row with its role chips; {@code fileName} is null for the
     * built-in model. International is the main model (always exactly one, so
     * its chip can't be turned off, only moved to another model); English is
     * optional and toggles. No reload is needed for English: voice input
     * loads it when it is first used and drops an outdated one by itself.
     */
    private void addModelRow(String title, String subtitle, String fileName,
                             boolean isInternational, boolean isEnglish) {
        View row = getLayoutInflater().inflate(R.layout.item_model, modelList, false);
        ((TextView) row.findViewById(R.id.txt_model_name)).setText(title);
        ((TextView) row.findViewById(R.id.txt_model_sub)).setText(subtitle);

        Chip international = row.findViewById(R.id.chip_international);
        international.setChecked(isInternational);
        international.setOnClickListener(v -> {
            if (isInternational) {
                international.setChecked(true); // stays: pick another model instead
            } else {
                selectModel(fileName);
            }
        });

        Chip englishChip = row.findViewById(R.id.chip_english);
        englishChip.setChecked(isEnglish);
        englishChip.setOnClickListener(v -> setEnglish(isEnglish ? null
                : fileName != null ? fileName : ModelStore.ENGLISH_BUILTIN));

        ImageButton delete = row.findViewById(R.id.btn_model_delete);
        if (fileName != null) {
            delete.setOnClickListener(v -> confirmDelete(fileName));
        } else {
            delete.setVisibility(View.GONE);
        }

        modelList.addView(row);
    }

    private void selectModel(String fileNameOrNull) {
        ModelStore.setActiveModel(this, fileNameOrNull);
        refreshList();
        setStatus(getString(R.string.models_loading));
        reloadModelNative(this);
    }

    /** Makes {@code value} the English model, or turns English off for null. */
    private void setEnglish(String value) {
        ModelStore.setEnglishModel(this, value);
        refreshList();
        snackbar(getString(value == null
                ? R.string.models_english_removed : R.string.models_english_saved));
    }

    /**
     * Right after an import: ask what the new model is for, so it's set up
     * where it was added. Skipped when it is the only model (it is then the
     * international one already).
     */
    private void askRoleForImport(String name) {
        int models = (ModelStore.hasBuiltinModel(this) ? 1 : 0)
                + ModelStore.importedModels(this).size();
        if (models < 2) return;
        CharSequence[] choices = {
                getString(R.string.models_use_as_international),
                getString(R.string.models_use_as_english),
                getString(R.string.models_use_as_none),
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.models_use_as_title, name))
                .setItems(choices, (d, which) -> {
                    if (which == 0) selectModel(name);
                    else if (which == 1) setEnglish(name);
                })
                .show();
    }

    private void confirmDelete(String fileName) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.models_delete)
                .setMessage(getString(R.string.models_delete_confirm, fileName))
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    new File(ModelStore.modelsDir(this), fileName).delete();
                    if (fileName.equals(ModelStore.activeModel(this))) {
                        selectModel(null);
                    } else {
                        refreshList();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // --- Download links ----------------------------------------------------

    /**
     * The download list: English only or International first, then that
     * kind's models (best first), and the whole catalog at the bottom. A tap
     * opens the file in the browser.
     */
    private void showLinksDialog() {
        View content = getLayoutInflater().inflate(R.layout.dialog_model_downloads, null);
        LinearLayout list = content.findViewById(R.id.dl_list);
        MaterialButtonToggleGroup kind = content.findViewById(R.id.dl_kind);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(content)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        kind.addOnButtonCheckedListener((group, id, checked) -> {
            if (!checked) return;
            boolean english = id == R.id.dl_english;
            fillDownloadList(dialog, list, english ? ENGLISH_LINKS : INTERNATIONAL_LINKS,
                    english ? R.string.models_callout_english : R.string.models_callout_international);
        });
        fillDownloadList(dialog, list, null, 0);
        // The big buttons pick the first kind; the compact switch then shows
        // so the other kind is one tap away.
        View.OnClickListener pick = v -> {
            kind.setVisibility(View.VISIBLE);
            kind.check(v.getId() == R.id.pick_english ? R.id.dl_english : R.id.dl_international);
        };
        list.findViewById(R.id.pick_english).setOnClickListener(pick);
        list.findViewById(R.id.pick_international).setOnClickListener(pick);
        dialog.show();
    }

    /** One kind's models under its callout, or the two big buttons while none is chosen. */
    private void fillDownloadList(AlertDialog dialog, LinearLayout list, ModelLink[] links, int calloutRes) {
        list.removeAllViews();
        if (links == null) {
            getLayoutInflater().inflate(R.layout.item_model_pick, list, true);
        } else {
            View callout = getLayoutInflater().inflate(R.layout.item_model_callout, list, false);
            ((TextView) callout.findViewById(R.id.txt_callout)).setText(calloutRes);
            list.addView(callout);
            for (ModelLink link : links) {
                addDownloadRow(dialog, list, link.name, link.tagRes, link.size,
                        getString(link.descRes), link.url, R.drawable.ic_download);
            }
        }
        addDownloadRow(dialog, list, getString(R.string.models_other_name), 0, "",
                getString(R.string.models_other_desc), OTHER_MODELS_URL, R.drawable.ic_open_in_new);
    }

    private void addDownloadRow(AlertDialog dialog, LinearLayout list, String name, int tagRes,
                                String size, String desc, String url, int iconRes) {
        View row = getLayoutInflater().inflate(R.layout.item_model_download, list, false);
        ((TextView) row.findViewById(R.id.txt_dl_name)).setText(name);
        ((TextView) row.findViewById(R.id.txt_dl_size)).setText(size);
        ((TextView) row.findViewById(R.id.txt_dl_desc)).setText(desc);
        ((TextView) row.findViewById(R.id.txt_dl_host)).setText(Uri.parse(url).getHost());
        ((android.widget.ImageView) row.findViewById(R.id.img_dl_icon)).setImageResource(iconRes);
        TextView tag = row.findViewById(R.id.txt_dl_tag);
        String tagText = tagRes == 0 ? "" : getString(tagRes);
        if (tagRes == 0) {
            tag.setVisibility(View.GONE);
        } else {
            tag.setText(tagText);
            styleTag(tag, tagRes);
        }
        row.setContentDescription(String.join(", ", name, tagText, size, desc).replaceAll("(, )+", ", "));
        row.setOnClickListener(v -> {
            dialog.dismiss();
            openInBrowser(url);
        });
        list.addView(row);
    }

    /** Best: filled in the theme colour; Light: grey; Extra light: outlined. */
    private static void styleTag(TextView tag, int tagRes) {
        float dp = tag.getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(8 * dp);
        int fill, ink;
        if (tagRes == R.string.model_tag_best) {
            fill = MaterialColors.getColor(tag, com.google.android.material.R.attr.colorPrimaryContainer);
            ink = MaterialColors.getColor(tag, com.google.android.material.R.attr.colorOnPrimaryContainer);
        } else if (tagRes == R.string.model_tag_light) {
            fill = MaterialColors.getColor(tag, com.google.android.material.R.attr.colorSurfaceVariant);
            ink = MaterialColors.getColor(tag, com.google.android.material.R.attr.colorOnSurfaceVariant);
        } else {
            fill = android.graphics.Color.TRANSPARENT;
            ink = MaterialColors.getColor(tag, com.google.android.material.R.attr.colorOnSurfaceVariant);
            bg.setStroke(Math.round(dp), MaterialColors.getColor(tag, com.google.android.material.R.attr.colorOutline));
        }
        bg.setColor(fill);
        tag.setBackground(bg);
        tag.setTextColor(ink);
    }

    private void openInBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            snackbar(getString(R.string.models_no_browser));
        }
    }

    // --- Import ------------------------------------------------------------

    /** The system file picker for a .gguf model (see the import button). */
    private final ActivityResultLauncher<Intent> pickModel = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> onModelPicked(result.getResultCode(), result.getData()));

    private void onModelPicked(int resultCode, Intent data) {
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;

        // The display name comes from whichever app provides the file: keep
        // only its last path component so a name like "../x.gguf" can't
        // place the copy outside the models folder.
        String name = safeFileName(queryDisplayName(uri));
        long size = querySize(uri);

        if (name == null || !ModelStore.isGguf(name)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.models_import_bad_title)
                    .setMessage(R.string.models_import_bad_body)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        if (size > 0 && allocatableBytes() < size + FREE_SPACE_MARGIN) {
            snackbar(getString(R.string.models_import_no_space));
            return;
        }

        importModel(uri, name, size);
    }

    private void importModel(Uri uri, String name, long size) {
        importButton.setEnabled(false);
        importArea.setVisibility(View.VISIBLE);
        importBar.setIndeterminate(size <= 0);
        importBar.setMax(100);
        importBar.setProgress(0);
        importText.setText(getString(R.string.models_importing, name));

        File dir = ModelStore.modelsDir(this);
        File dest = new File(dir, name);
        File tmp = new File(dir, name + ".part");
        // Defense in depth on top of safeFileName: the copy must land
        // directly inside the models folder.
        try {
            if (!dir.getCanonicalFile().equals(dest.getCanonicalFile().getParentFile())) {
                throw new IOException("outside the models folder");
            }
        } catch (IOException e) {
            Log.e(TAG, "Refusing model file name", e);
            importButton.setEnabled(true);
            importArea.setVisibility(View.GONE);
            snackbar(getString(R.string.models_import_failed));
            return;
        }

        new Thread(() -> {
            boolean ok = false;
            String hash = null;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                // SHA-256 while copying, to check the file against the published one.
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[1024 * 1024];
                long copied = 0;
                int read;
                while (in != null && (read = in.read(buf)) != -1) {
                    out.write(buf, 0, read);
                    digest.update(buf, 0, read);
                    copied += read;
                    if (size > 0) {
                        int pct = (int) (copied * 100 / size);
                        runOnUiThread(() -> importBar.setProgress(pct));
                    }
                }
                ok = in != null;
                hash = KnownModels.hex(digest.digest());
            } catch (IOException | NoSuchAlgorithmException e) {
                Log.e(TAG, "Model import failed", e);
            }

            boolean copied = ok;
            String sha256 = hash;
            runOnUiThread(() -> {
                importButton.setEnabled(true);
                importArea.setVisibility(View.GONE);
                if (!copied) {
                    tmp.delete();
                    snackbar(getString(R.string.models_import_failed));
                    return;
                }
                KnownModels.Known known = KnownModels.find(name);
                if (known != null && !known.matches(tmp.length(), sha256)) {
                    confirmChecksumMismatch(this, name,
                            () -> installImport(tmp, dest, name, false),
                            tmp::delete);
                } else {
                    installImport(tmp, dest, name, known != null);
                }
            });
        }, "model-import").start();
    }

    /** Moves a finished import into place, then asks for its role. */
    private void installImport(File tmp, File dest, String name, boolean verified) {
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            snackbar(getString(R.string.models_import_failed));
            return;
        }
        snackbar(getString(verified ? R.string.models_import_verified
                : R.string.models_import_done, name));
        String before = ModelStore.activeModel(this);
        refreshList();
        // Without a bundled model, the first import becomes active.
        if (!before.equals(ModelStore.activeModel(this))) {
            setStatus(getString(R.string.models_loading));
            reloadModelNative(this);
        }
        askRoleForImport(name);
    }

    /**
     * An imported file named like a listed model isn't identical to the
     * published one: most likely a download that broke off or got damaged.
     * Deleting it is the default; it can be kept anyway.
     */
    static void confirmChecksumMismatch(android.app.Activity activity, String name,
                                        Runnable keep, Runnable delete) {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.models_checksum_bad_title)
                .setMessage(activity.getString(R.string.models_checksum_bad_body, name))
                .setPositiveButton(R.string.clipboard_delete, (d, w) -> delete.run())
                .setNegativeButton(R.string.models_checksum_keep, (d, w) -> keep.run())
                .setOnCancelListener(d -> delete.run())
                .show();
    }

    /**
     * Bytes the app can still write to its private storage, including cache
     * that Android would clear to make room. If that can't be determined, the
     * check is skipped (a copy that runs out of space still fails cleanly).
     */
    private long allocatableBytes() {
        try {
            StorageManager sm = getSystemService(StorageManager.class);
            return sm.getAllocatableBytes(sm.getUuidForPath(getFilesDir()));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Failed to query free space", e);
            return Long.MAX_VALUE;
        }
    }

    /** The bare file name, or null if it is empty or a hidden/dot name. */
    static String safeFileName(String name) {
        if (name == null) return null;
        String base = new File(name.replace('\\', '/')).getName().trim();
        if (base.isEmpty() || base.startsWith(".")) return null;
        return base;
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query display name", e);
        }
        return uri.getLastPathSegment();
    }

    private long querySize(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query size", e);
        }
        return -1;
    }

    // --- Test & benchmark ---------------------------------------------------

    /**
     * Opens this app's voice input popup directly (not through the system
     * chooser), with the model picked in the switch, and shows what was heard.
     */
    private void launchVoiceTest() {
        Intent intent = new Intent(this, RecognizeActivity.class)
                .setAction(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        voiceTest.launch(intent);
    }

    private final ActivityResultLauncher<Intent> voiceTest = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                ArrayList<String> results = result.getData()
                        .getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                String heard = (results != null && !results.isEmpty()) ? results.get(0) : null;
                snackbar(heard != null && !heard.trim().isEmpty()
                        ? getString(R.string.voice_test_ok, heard)
                        : getString(R.string.voice_test_empty));
            });

    /** Prefixes the result with the model ("English: …") while both models are offered. */
    private String withBenchModel(String result) {
        if (!ModelStore.hasEnglishModel(this)) return result;
        return getString(R.string.bench_result_model, getString(ModelStore.startWithEnglish(this)
                ? R.string.model_choice_english : R.string.model_choice_international), result);
    }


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
            benchmarkNative(this, samples, samples.length, ModelStore.startWithEnglish(this));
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
                benchResultText.setText(withBenchModel(getString(R.string.bench_result,
                        String.format(java.util.Locale.getDefault(), "%.1f", audioSecs),
                        String.format(java.util.Locale.getDefault(), "%.1f", computeSecs),
                        String.format(java.util.Locale.getDefault(), "%.1f",
                                computeSecs > 0 ? audioSecs / computeSecs : 0))));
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

    private void snackbar(String message) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show();
    }

    /** Shows engine status below the list; empty hides it. */
    private void setStatus(String status) {
        statusText.setText(status);
        statusText.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // Called from Rust with load progress ("Loading model...", "Ready", "Error: ...").
    // Having no model at all is explained by the no-model hint instead.
    public void onStatusUpdate(String status) {
        runOnUiThread(() -> setStatus(ModelStore.NO_MODEL_STATUS.equals(status) ? "" : status));
    }

    private native void reloadModelNative(ModelsActivity activity);

    private native void benchmarkNative(ModelsActivity activity, float[] samples, int length,
                                        boolean useEnglish);
}
