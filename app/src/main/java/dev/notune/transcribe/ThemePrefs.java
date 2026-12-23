package dev.notune.transcribe;

import android.content.Context;
import android.content.res.Configuration;
import android.util.Log;

import androidx.appcompat.app.AppCompatDelegate;

/**
 * Persists the user's dark-mode choice ({@link AppSettings.Text#THEME}) and
 * applies it.
 *
 * Values are AppCompatDelegate night-mode constants:
 *   MODE_NIGHT_FOLLOW_SYSTEM (-1) | MODE_NIGHT_NO (1) | MODE_NIGHT_YES (2)
 */
public final class ThemePrefs {
    private static final String TAG = "ThemePrefs";

    private ThemePrefs() {}

    public static int getMode(Context context) {
        String stored = AppSettings.read(context, AppSettings.Text.THEME);
        if (stored.isEmpty()) return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        try {
            int mode = Integer.parseInt(stored);
            if (mode == AppCompatDelegate.MODE_NIGHT_NO
                    || mode == AppCompatDelegate.MODE_NIGHT_YES
                    || mode == AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) {
                return mode;
            }
            return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        } catch (NumberFormatException e) {
            Log.w(TAG, "Failed to read theme mode", e);
            return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        }
    }

    /** Persists the choice and applies it (AppCompat recreates running activities). */
    public static void setMode(Context context, int mode) {
        AppSettings.write(context, AppSettings.Text.THEME, Integer.toString(mode));
        AppCompatDelegate.setDefaultNightMode(mode);
    }

    /** Applies the persisted choice to AppCompat. Call from Application.onCreate(). */
    public static void apply(Context context) {
        AppCompatDelegate.setDefaultNightMode(getMode(context));
    }

    /**
     * Returns a context whose resources reflect the chosen night mode, for the IME
     * (a non-AppCompat Service, so AppCompat's delegate can't theme it).
     * FOLLOW_SYSTEM returns the base unchanged so it follows the system.
     */
    public static Context wrapForNight(Context base, int mode) {
        int night;
        if (mode == AppCompatDelegate.MODE_NIGHT_YES) {
            night = Configuration.UI_MODE_NIGHT_YES;
        } else if (mode == AppCompatDelegate.MODE_NIGHT_NO) {
            night = Configuration.UI_MODE_NIGHT_NO;
        } else {
            return base; // follow system
        }
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
        return base.createConfigurationContext(config);
    }

    /** True if the given context currently resolves to night (dark) resources. */
    public static boolean isNight(Context context) {
        int flags = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return flags == Configuration.UI_MODE_NIGHT_YES;
    }
}
