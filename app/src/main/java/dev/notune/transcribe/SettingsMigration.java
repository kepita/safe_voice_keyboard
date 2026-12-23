package dev.notune.transcribe;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

/**
 * One-time changes to the settings' files ({@link AppSettings}), run at app start.
 *
 * <p>Version 1: "Pause audio" became default-on. Its marker used to mean ON
 * ({@code pause_audio}); now its absence means ON and {@code pause_audio_off}
 * means OFF. A fresh install gets the new default; an existing install keeps
 * whatever the user had chosen.
 */
final class SettingsMigration {
    private SettingsMigration() {}

    static void run(Context context) {
        if (AppSettings.isOn(context, AppSettings.Switch.MIGRATED_V1)) return;

        if (AppSettings.isOn(context, AppSettings.Switch.OLD_PAUSE_AUDIO)) {
            // Was on: on is now the default, nothing to keep.
            AppSettings.set(context, AppSettings.Switch.OLD_PAUSE_AUDIO, false);
        } else if (!isFreshInstall(context)) {
            // Was off on an older version: keep it off.
            AppSettings.set(context, AppSettings.Switch.PAUSE_AUDIO, false);
        }
        AppSettings.set(context, AppSettings.Switch.MIGRATED_V1, true);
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
}
