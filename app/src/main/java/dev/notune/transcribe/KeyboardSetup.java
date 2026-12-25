package dev.notune.transcribe;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

/** What the phone must allow before the keyboard works: switched on, chosen, and the microphone. */
final class KeyboardSetup {
    private KeyboardSetup() {}

    /** The keyboard is switched on in the phone's settings. */
    static boolean isOn(Context c) {
        InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm == null) return false;
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (c.getPackageName().equals(info.getPackageName())) return true;
        }
        return false;
    }

    /** It is the keyboard that opens now. */
    static boolean isChosen(Context c) {
        String id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return id != null && id.startsWith(c.getPackageName() + "/");
    }

    static boolean hasMicrophone(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }
}
