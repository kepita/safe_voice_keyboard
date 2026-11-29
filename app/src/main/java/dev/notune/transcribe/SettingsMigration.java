package dev.notune.transcribe;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/**
 * One-time changes to the marker-file settings in filesDir, run at app start.
 *
 * <p>Version 1: "Pause audio" became default-on. Its marker used to mean ON
 * ({@code pause_audio}); now its absence means ON and {@code pause_audio_off}
 * means OFF. A fresh install gets the new default; an existing install keeps
 * whatever the user had chosen.
 */
final class SettingsMigration {
    private static final String TAG = "SettingsMigration";
    /** Present once the migration has run. */
    private static final String DONE_MARKER = "settings_v1";
    /** Opt-out marker for "Pause audio" (default on). */
    static final String PAUSE_AUDIO_OFF = "pause_audio_off";
    private static final String OLD_PAUSE_AUDIO_ON = "pause_audio";

    private SettingsMigration() {}

    static void run(Context context) {
        File dir = context.getFilesDir();
        File done = new File(dir, DONE_MARKER);
        if (done.exists()) return;

        File oldOn = new File(dir, OLD_PAUSE_AUDIO_ON);
        if (oldOn.exists()) {
            // Was on: on is now the default, nothing to keep.
            oldOn.delete();
        } else if (!isFreshInstall(context)) {
            // Was off on an older version: keep it off.
            create(new File(dir, PAUSE_AUDIO_OFF));
        }
        create(done);
    }

    /** True until the app is updated for the first time. */
    private static boolean isFreshInstall(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.firstInstallTime == info.lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void create(File file) {
        try {
            file.createNewFile();
        } catch (IOException e) {
            Log.e(TAG, "Failed to create " + file.getName(), e);
        }
    }
}
