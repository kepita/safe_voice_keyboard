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
    /** Marker file in filesDir: show what each field asks of keyboards (off by default). */
    static final String FIELD_INFO = "developer_field_info";

    private DeveloperMode() {}

    static boolean isOn(Context c) {
        if (new File(c.getFilesDir(), ON).exists()) return true;
        return LlmEngine.isDebugBuild(c) && !new File(c.getFilesDir(), OFF).exists();
    }

    /** Developer mode is on with "Show field info" switched on. */
    static boolean fieldInfo(Context c) {
        return isOn(c) && new File(c.getFilesDir(), FIELD_INFO).exists();
    }

    static void setFieldInfo(Context c, boolean on) {
        File f = new File(c.getFilesDir(), FIELD_INFO);
        try {
            if (!on) f.delete();
            else if (!f.exists() && !f.createNewFile()) Log.w(TAG, "Could not create " + FIELD_INFO);
        } catch (IOException e) {
            Log.e(TAG, "Could not switch the field info", e);
        }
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
                // Its tests stop with it: transcription A/B's B leaves memory.
                new File(c.getFilesDir(), TranscriptionAb.FILE).delete();
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not switch developer mode", e);
        }
    }
}
