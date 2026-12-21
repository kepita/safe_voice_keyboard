package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;

/**
 * Developer mode: the features for trying things out (the language model's
 * instructions and guessing setting, Auto Fix A/B…). Turned on by tapping the
 * version at the bottom of the home screen seven times, as in Android's own
 * settings; turned off by its switch in Settings › Advanced. Debug builds
 * start with it on.
 */
final class DeveloperMode {
    private static final String TAG = "DeveloperMode";
    /** Marker file in filesDir: developer mode was turned on (any build). */
    static final String ON = "developer_mode";
    /** Marker file in filesDir: turned off, also in a debug build (before 0.25: "Debug mode" off). */
    static final String OFF = "debug_mode_off";
    /** Taps on the version that turn it on. */
    static final int TAPS = 7;

    private DeveloperMode() {}

    static boolean isOn(Context c) {
        if (new File(c.getFilesDir(), ON).exists()) return true;
        return LlmEngine.isDebugBuild(c) && !new File(c.getFilesDir(), OFF).exists();
    }

    static void set(Context c, boolean on) {
        File marker = new File(c.getFilesDir(), ON);
        File off = new File(c.getFilesDir(), OFF);
        try {
            if (on) {
                off.delete();
                if (!marker.exists() && !marker.createNewFile()) Log.w(TAG, "Could not create " + ON);
            } else {
                marker.delete();
                if (!off.exists() && !off.createNewFile()) Log.w(TAG, "Could not create " + OFF);
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not switch developer mode", e);
        }
    }
}
