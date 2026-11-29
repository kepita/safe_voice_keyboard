package dev.notune.transcribe;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.util.Log;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;

/**
 * The on-device language model: pick or import a GGUF model (while one is
 * selected, every dictation is cleaned up), test it and time it.
 * Like the speech models, files are downloaded in the browser and imported
 * through the system file picker, so the app needs no internet permission.
 */
public class LlmActivity extends AppCompatActivity {
    private static final String TAG = "LlmActivity";
    /** Keep this much free space beyond the model file itself. */
    private static final long FREE_SPACE_MARGIN = 256L * 1024 * 1024;

    /** Curated downloads; names are proper nouns, descriptions localize. */
    private static final class Link {
        final String name;
        final int descRes;
        final String size;
        final String url;

        Link(String name, int descRes, String size, String url) {
            this.name = name;
            this.descRes = descRes;
            this.size = size;
            this.url = url;
        }
    }

    // Q4_0: the 4-bit format llama.cpp runs fastest on Arm phone CPUs.
    // (Qwen3.5 0.8B was tried and left out: it answered questions in the
    // dictation instead of cleaning it up.)
    private static final Link[] LINKS = {
            new Link("Gemma 4 E4B", R.string.llm_desc_gemma4_e4b, "4.6 GB",
                    "https://huggingface.co/ggml-org/gemma-4-E4B-it-GGUF/resolve/main/gemma-4-E4B-it-Q4_0.gguf"),
            new Link("Gemma 4 E2B", R.string.llm_desc_gemma4_e2b, "2.8 GB",
                    "https://huggingface.co/ggml-org/gemma-4-E2B-it-GGUF/resolve/main/gemma-4-E2B-it-Q4_0.gguf"),
            new Link("Qwen3.5 2B", R.string.llm_desc_qwen35_2b, "1.2 GB",
                    "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_0.gguf"),
    };

    private LinearLayout list;
    private TextView noneText;
    private View importArea;
    private ProgressBar importBar;
    private TextView importText;
    private Button importButton;
    private Button testButton;
    private TextView resultText;
    private TextView statsText;
    private Button benchButton;
    private TextView benchText;
    private boolean testRunning;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_llm);

        list = findViewById(R.id.llm_list);
        noneText = findViewById(R.id.text_llm_none);
        importArea = findViewById(R.id.llm_import_area);
        importBar = findViewById(R.id.llm_import_progress);
        importText = findViewById(R.id.text_llm_import);
        importButton = findViewById(R.id.btn_llm_import);
        testButton = findViewById(R.id.btn_llm_test);
        resultText = findViewById(R.id.text_llm_result);
        statsText = findViewById(R.id.text_llm_stats);

        findViewById(R.id.btn_llm_links).setOnClickListener(v -> showLinksDialog());
        importButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            pickModel.launch(intent);
        });
        testButton.setOnClickListener(v -> runTest());
        benchButton = findViewById(R.id.btn_llm_bench);
        benchText = findViewById(R.id.text_llm_bench);
        benchButton.setOnClickListener(v -> runBenchmark());
        setupDebugPrompt();

        refresh();
    }

    private void refresh() {
        list.removeAllViews();
        List<String> names = LlmStore.models(this);
        String selected = LlmStore.selected(this);
        boolean hasModel = !names.isEmpty();
        noneText.setVisibility(hasModel ? View.GONE : View.VISIBLE);
        for (String name : names) {
            View row = getLayoutInflater().inflate(R.layout.item_llm, list, false);
            ((TextView) row.findViewById(R.id.llm_name)).setText(name);
            ((TextView) row.findViewById(R.id.llm_size)).setText(Formatter.formatShortFileSize(
                    this, new File(LlmStore.dir(this), name).length()));
            ((RadioButton) row.findViewById(R.id.llm_radio)).setChecked(name.equals(selected));
            row.setOnClickListener(v -> {
                LlmStore.setSelected(this, name);
                refresh();
            });
            row.findViewById(R.id.llm_delete).setOnClickListener(v -> confirmDelete(name));
            list.addView(row);
        }
        TextView autoNote = findViewById(R.id.text_llm_auto);
        autoNote.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        autoNote.setText(LlmEngine.isDebugBuild(this)
                ? R.string.llm_auto_note_debug : R.string.llm_auto_note);
        testButton.setEnabled(hasModel && !testRunning);
        benchButton.setEnabled(hasModel && !testRunning);
    }

    private void confirmDelete(String name) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.models_delete)
                .setMessage(getString(R.string.models_delete_confirm, name))
                .setPositiveButton(R.string.clipboard_delete, (d, w) -> {
                    LlmEngine.unload();
                    LlmStore.delete(this, name);
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // --- Test ----------------------------------------------------------------

    private void runTest() {
        CharSequence input = ((TextView) findViewById(R.id.edit_llm_test)).getText();
        String text = input == null ? "" : input.toString().trim();
        if (text.isEmpty()) return;
        testRunning = true;
        testButton.setEnabled(false);
        benchButton.setEnabled(false);
        resultText.setVisibility(View.GONE);
        statsText.setVisibility(View.VISIBLE);
        statsText.setText(R.string.llm_test_running);
        LlmEngine.cleanUp(this, text, (result, error) -> {
            testRunning = false;
            if (isFinishing() || isDestroyed()) return;
            testButton.setEnabled(LlmStore.hasModel(this));
            benchButton.setEnabled(LlmStore.hasModel(this));
            if (error != null) {
                statsText.setText(getString(R.string.llm_error_details,
                        getString(R.string.llm_test_error, error.getMessage()), modelFileInfo()));
                return;
            }
            resultText.setVisibility(View.VISIBLE);
            resultText.setText(result.text);
            double tps = result.answerSecs > 0 ? result.answerTokens / result.answerSecs : 0;
            statsText.setText(getString(R.string.llm_test_stats,
                    fmt(result.loadSecs), result.promptTokens, fmt(result.promptSecs),
                    result.answerTokens, fmt(result.answerSecs), fmt(tps)));
        });
    }

    /** Times the main use case from a cold start; see {@link LlmEngine#benchmark}. */
    private void runBenchmark() {
        testRunning = true;
        testButton.setEnabled(false);
        benchButton.setEnabled(false);
        benchText.setVisibility(View.VISIBLE);
        benchText.setText(R.string.llm_bench_running);
        LlmEngine.benchmark(this, (result, error) -> {
            testRunning = false;
            if (isFinishing() || isDestroyed()) return;
            testButton.setEnabled(LlmStore.hasModel(this));
            benchButton.setEnabled(LlmStore.hasModel(this));
            if (error != null) {
                benchText.setText(getString(R.string.llm_error_details,
                        getString(R.string.llm_test_error, error.getMessage()), modelFileInfo()));
                return;
            }
            double readTps = result.promptSecs > 0 ? result.promptTokens / result.promptSecs : 0;
            double writeTps = result.answerSecs > 0 ? result.answerTokens / result.answerSecs : 0;
            benchText.setText(getString(R.string.llm_bench_result,
                    fmt(result.loadSecs),
                    result.promptTokens, fmt(result.promptSecs), fmt(readTps),
                    result.answerTokens, fmt(result.answerSecs), fmt(writeTps),
                    fmt(result.promptSecs + result.answerSecs), result.text));
        });
    }

    // --- Debug: clean-up instructions -------------------------------------------

    /** Debug builds only: edit the instructions the clean-up sends to the model. */
    private void setupDebugPrompt() {
        if (!LlmEngine.isDebugBuild(this)) return;
        findViewById(R.id.card_llm_debug).setVisibility(View.VISIBLE);
        TextView edit = findViewById(R.id.edit_llm_prompt);
        edit.setText(LlmEngine.prompt(this));
        findViewById(R.id.btn_llm_prompt_save).setOnClickListener(v -> {
            CharSequence text = edit.getText();
            String value = text == null ? "" : text.toString().trim();
            // Saving the built-in text unchanged keeps following future updates of it.
            LlmStore.setCustomPrompt(this,
                    value.equals(LlmEngine.DEFAULT_PROMPT) ? "" : value);
            snackbar(getString(R.string.llm_prompt_saved));
        });
        findViewById(R.id.btn_llm_prompt_reset).setOnClickListener(v -> {
            LlmStore.setCustomPrompt(this, "");
            edit.setText(LlmEngine.DEFAULT_PROMPT);
            snackbar(getString(R.string.llm_prompt_saved));
        });
    }

    /**
     * For error reports: the selected file's exact size, to tell a file that
     * didn't download or import completely from a problem in the engine.
     */
    private String modelFileInfo() {
        File f = LlmStore.selectedFile(this);
        if (f == null) return "";
        return String.format(Locale.ROOT, "%s: %,d bytes", f.getName(), f.length());
    }

    private static String fmt(double value) {
        return String.format(Locale.getDefault(), "%.1f", value);
    }

    // --- Download links --------------------------------------------------------

    private void showLinksDialog() {
        ArrayAdapter<Link> adapter = new ArrayAdapter<Link>(this, R.layout.item_model_link, LINKS) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View row = convertView != null ? convertView
                        : getLayoutInflater().inflate(R.layout.item_model_link, parent, false);
                Link link = LINKS[position];
                ((TextView) row.findViewById(R.id.txt_link_name)).setText(link.name);
                ((TextView) row.findViewById(R.id.txt_link_size)).setText(link.size);
                ((TextView) row.findViewById(R.id.txt_link_desc)).setText(link.descRes);
                ((TextView) row.findViewById(R.id.txt_link_host)).setText(Uri.parse(link.url).getHost());
                return row;
            }
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.llm_links_title)
                .setAdapter(adapter, (d, which) -> openInBrowser(LINKS[which].url))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void openInBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            snackbar(getString(R.string.models_no_browser));
        }
    }

    // --- Import ----------------------------------------------------------------

    private final ActivityResultLauncher<Intent> pickModel = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                Uri uri = result.getData().getData();
                if (uri != null) onModelPicked(uri);
            });

    private void onModelPicked(Uri uri) {
        // Only the last path component: a name like "../x.gguf" must not
        // place the copy outside the folder.
        String name = ModelsActivity.safeFileName(queryString(uri, OpenableColumns.DISPLAY_NAME));
        long size = querySize(uri);
        if (name == null || !ModelStore.isGguf(name)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.models_import_bad_title)
                    .setMessage(R.string.llm_import_bad_body)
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
        // A file of the same name may be loaded right now: free it first.
        LlmEngine.unload();
        File dir = LlmStore.dir(this);
        File dest = new File(dir, name);
        File tmp = new File(dir, name + ".part");
        try {
            if (!dir.getCanonicalFile().equals(dest.getCanonicalFile().getParentFile())) {
                throw new IOException("outside the folder");
            }
        } catch (IOException e) {
            Log.e(TAG, "Refusing model file name", e);
            snackbar(getString(R.string.models_import_failed));
            return;
        }

        importButton.setEnabled(false);
        importArea.setVisibility(View.VISIBLE);
        importBar.setIndeterminate(size <= 0);
        importBar.setMax(100);
        importBar.setProgress(0);
        importText.setText(getString(R.string.models_importing, name));

        new Thread(() -> {
            boolean ok = false;
            String hash = null;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                // SHA-256 while copying, to check the file against the published one.
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buf = new byte[1024 * 1024];
                long copied = 0;
                int lastPct = -1;
                int read;
                while (in != null && (read = in.read(buf)) != -1) {
                    out.write(buf, 0, read);
                    digest.update(buf, 0, read);
                    copied += read;
                    if (size > 0) {
                        int pct = (int) (copied * 100 / size);
                        if (pct != lastPct) {
                            lastPct = pct;
                            runOnUiThread(() -> importBar.setProgress(pct));
                        }
                    }
                }
                ok = in != null;
                hash = KnownModels.hex(digest.digest());
            } catch (IOException | NoSuchAlgorithmException e) {
                Log.e(TAG, "Language model import failed", e);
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
                    ModelsActivity.confirmChecksumMismatch(this, name,
                            () -> installImport(tmp, dest, name, false),
                            () -> {
                                tmp.delete();
                                refresh();
                            });
                } else {
                    installImport(tmp, dest, name, known != null);
                }
            });
        }, "llm-import").start();
    }

    /** Moves a finished import into place and selects it. */
    private void installImport(File tmp, File dest, String name, boolean verified) {
        if (tmp.renameTo(dest)) {
            // A newly imported model is the one the user wants to use.
            LlmStore.setSelected(this, name);
            snackbar(getString(verified ? R.string.models_import_verified
                    : R.string.models_import_done, name));
        } else {
            tmp.delete();
            snackbar(getString(R.string.models_import_failed));
        }
        refresh();
    }

    private long allocatableBytes() {
        try {
            StorageManager sm = getSystemService(StorageManager.class);
            return sm.getAllocatableBytes(sm.getUuidForPath(getFilesDir()));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Failed to query free space", e);
            return Long.MAX_VALUE;
        }
    }

    private String queryString(Uri uri, String column) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(column);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query " + column, e);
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

    private void snackbar(String message) {
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show();
    }
}
