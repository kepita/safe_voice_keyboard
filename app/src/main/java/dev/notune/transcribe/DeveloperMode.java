package dev.notune.transcribe;

import android.content.Context;

/**
 * Developer mode: the features for trying things out (the language model's
 * instructions and guessing setting, Auto Fix A/B…). Turned on by tapping the
 * version at the bottom of the home screen seven times, as in Android's own
 * settings; turned off by its switch in Settings › Advanced. Debug builds
 * start with it on.
 */
final class DeveloperMode {
    /** Taps on the version that turn it on. */
    static final int TAPS = 7;

    private DeveloperMode() {}

    static boolean isOn(Context c) {
        if (AppSettings.isOn(c, AppSettings.Switch.DEVELOPER_MODE_ON)) return true;
        return LlmEngine.isDebugBuild(c) && !AppSettings.isOn(c, AppSettings.Switch.DEVELOPER_MODE_OFF);
    }

    /** Developer mode is on with "Show field info" switched on. */
    static boolean fieldInfo(Context c) {
        return isOn(c) && AppSettings.isOn(c, AppSettings.Switch.FIELD_INFO);
    }

    static void setFieldInfo(Context c, boolean on) {
        AppSettings.set(c, AppSettings.Switch.FIELD_INFO, on);
    }

    static void set(Context c, boolean on) {
        AppSettings.set(c, AppSettings.Switch.DEVELOPER_MODE_ON, on);
        AppSettings.set(c, AppSettings.Switch.DEVELOPER_MODE_OFF, !on);
        // Its tests stop with it: transcription A/B's B leaves memory.
        if (!on) TranscriptionAb.set(c, null);
    }
}
