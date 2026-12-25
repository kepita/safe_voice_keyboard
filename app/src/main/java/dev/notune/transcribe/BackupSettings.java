package dev.notune.transcribe;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.util.Date;

/** Settings › Advanced: export every setting and the personal data to one file, or import one. */
final class BackupSettings extends HomeCard {
    private static final String TAG = "BackupSettings";

    BackupSettings(AppCompatActivity home) {
        super(home);
        Context app = home.getApplicationContext();
        ActivityResultLauncher<String> export = home.registerForActivityResult(
                new ActivityResultContracts.CreateDocument("application/zip"),
                uri -> saveTo(uri, out -> Backup.write(app, app.getFilesDir(), out),
                        R.string.backup_exported, R.string.backup_export_failed));
        ActivityResultLauncher<String[]> restore = home.registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::askToRestore);
        onTap(R.id.btn_backup_export, () -> askWhere(export,
                "safe-voice-keyboard-" + Metrics.day(new Date()) + ".zip", R.string.backup_export_failed));
        onTap(R.id.btn_backup_import, () -> {
            try {
                restore.launch(new String[]{"application/zip", "application/octet-stream"});
            } catch (ActivityNotFoundException e) {
                say(R.string.backup_import_failed);
            }
        });
    }

    private void askToRestore(Uri uri) {
        if (uri == null) return;
        new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.backup_import_title)
                .setMessage(R.string.backup_import_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.backup_import_button, (d, w) -> restore(uri))
                .show();
    }

    /** Replaces the settings and data with the backup's, then starts the app again (fresh caches). */
    private void restore(Uri uri) {
        Context app = home.getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                Backup.restore(app.getPackageName(), app.getFilesDir(), in);
                ok = true;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Import failed", e);
                ok = false;
            }
            boolean done = ok;
            home.runOnUiThread(() -> {
                if (!done) {
                    say(R.string.backup_import_failed);
                    return;
                }
                // Everything read before (the keyboard's too) is from before the import:
                // start again from the files.
                home.startActivity(new Intent(app, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                Runtime.getRuntime().exit(0);
            });
        }).start();
    }
}
