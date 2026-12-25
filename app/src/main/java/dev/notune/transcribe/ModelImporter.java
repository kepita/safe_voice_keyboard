package dev.notune.transcribe;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Predicate;

/**
 * The phone's side of importing a model ({@link ModelImport}): the system's
 * file picker, the file picked there, the free space and the threads. Used by
 * both models screens ({@link ImportArea}) and the first start
 * ({@link OnboardingImport}).
 */
final class ModelImporter {
    private static final String TAG = "ModelImporter";

    enum Kind {
        /** For transcribe.cpp. */
        SPEECH(64),
        /** For llama.cpp: Auto Fix and voice edit. */
        LANGUAGE(256);

        /** Room kept free besides the model itself. */
        private final long margin;

        Kind(int marginMb) {
            margin = marginMb * 1024L * 1024;
        }

        File folder(Context c) {
            return this == SPEECH ? ModelStore.modelsDir(c) : LlmStore.dir(c);
        }
    }

    private final AppCompatActivity activity;
    private final ModelImport.Screen screen;
    private final ModelImport models;
    private final ActivityResultLauncher<Intent> picker;

    /**
     * Made while the activity is created (it registers for the picker's answer).
     *
     * @param isModel whether a file of this name can be such a model
     */
    ModelImporter(AppCompatActivity activity, Kind kind, Predicate<String> isModel, ModelImport.Screen screen) {
        this.activity = activity;
        this.screen = screen;
        Context app = activity.getApplicationContext();
        File folder = kind.folder(app);
        models = new ModelImport(folder, isModel, size -> hasRoom(app, size, kind.margin), KnownModels::find,
                task -> new Thread(task, "model-import").start(), activity::runOnUiThread, screen);
        picker = activity.registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            if (result.getResultCode() == Activity.RESULT_OK && data != null && data.getData() != null) {
                models.start(picked(app, data.getData()));
            }
        });
        new Thread(() -> ModelImport.deleteLeftovers(folder), "leftovers-of-import").start();
    }

    /** Opens the system's file picker; the import starts once a file is picked. */
    void pick() {
        try {
            // Not only .gguf: most providers don't know that type.
            picker.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"));
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "No file picker", e);
            screen.onFailed();
        }
    }

    /**
     * Asks whether to keep a file that isn't identical to the published one.
     * Deleting it is the default. False if the activity is gone: nothing can
     * be asked there any more (Android would close the app for trying).
     */
    boolean askToKeep(String name, Runnable keep, Runnable delete) {
        if (isGone(activity)) return false;
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.models_checksum_bad_title)
                .setMessage(activity.getString(R.string.models_checksum_bad_body, name))
                .setPositiveButton(R.string.clipboard_delete, (d, w) -> delete.run())
                .setNegativeButton(R.string.models_checksum_keep, (d, w) -> keep.run())
                .setOnCancelListener(d -> delete.run())
                .show();
        return true;
    }

    /** The screen was left (a big file takes a while to copy). */
    static boolean isGone(Activity activity) {
        return activity.isFinishing() || activity.isDestroyed();
    }

    // --- The file picked --------------------------------------------------------------

    private static ModelImport.Picked picked(Context app, Uri uri) {
        return new ModelImport.Picked() {
            @Override
            public String name() {
                String name = null;
                try (Cursor c = app.getContentResolver().query(uri, null, null, null, null)) {
                    int column = c != null && c.moveToFirst() ? c.getColumnIndex(OpenableColumns.DISPLAY_NAME) : -1;
                    if (column >= 0) name = c.getString(column);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Failed to query display name", e);
                }
                return safeFileName(name != null ? name : uri.getLastPathSegment());
            }

            @Override
            public long size() {
                try (Cursor c = app.getContentResolver().query(uri, null, null, null, null)) {
                    int column = c != null && c.moveToFirst() ? c.getColumnIndex(OpenableColumns.SIZE) : -1;
                    if (column >= 0 && !c.isNull(column)) return c.getLong(column);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Failed to query size", e);
                }
                return -1;
            }

            @Override
            public InputStream open() throws IOException {
                return app.getContentResolver().openInputStream(uri);
            }
        };
    }

    /**
     * The name comes from whichever app provides the file: only its last part
     * counts, so that "../x.gguf" can't land outside the models' folder. Null
     * if nothing is left, or a hidden file's name.
     */
    static String safeFileName(String name) {
        if (name == null) return null;
        String base = new File(name.replace('\\', '/')).getName().trim();
        return base.isEmpty() || base.startsWith(".") ? null : base;
    }

    /**
     * True if there is room for {@code size} bytes and {@code margin} more,
     * counting cache Android would clear. Unknown size or free space: true
     * (a copy that runs out of space still fails cleanly).
     */
    private static boolean hasRoom(Context app, long size, long margin) {
        if (size <= 0) return true;
        try {
            StorageManager sm = app.getSystemService(StorageManager.class);
            return sm.getAllocatableBytes(sm.getUuidForPath(app.getFilesDir())) >= size + margin;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Failed to query free space", e);
            return true;
        }
    }
}
