package dev.notune.transcribe;

import android.Manifest;
import android.content.Intent;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

/**
 * Whether the keyboard is ready: switched on in the phone's settings, with
 * the microphone for dictation. Once both are done, the card shrinks to its
 * header with a green tick.
 */
final class SetupCard extends HomeCard {
    static final int MIC_REQUEST = 101;

    SetupCard(AppCompatActivity home) {
        super(home);
        onTap(R.id.btn_ime_settings, () -> home.startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        onTap(R.id.btn_mic_grant, () -> {
            if (KeyboardSetup.hasMicrophone(home)) return;
            home.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_REQUEST);
        });
    }

    @Override
    void refresh() {
        boolean on = KeyboardSetup.isOn(home);
        boolean mic = KeyboardSetup.hasMicrophone(home);
        boolean ready = on && mic;
        setStatusIcon(R.id.img_ime_status, ready, R.string.section_ime_enable);
        TextView desc = find(R.id.text_ime_desc);
        desc.setText(on && !mic ? R.string.voice_status_need_mic : R.string.desc_ime);
        desc.setVisibility(ready ? View.GONE : View.VISIBLE);
        find(R.id.btn_ime_settings).setVisibility(on ? View.GONE : View.VISIBLE);
        find(R.id.btn_mic_grant).setVisibility(mic ? View.GONE : View.VISIBLE);
        // Only its header is left: without the gap under it.
        View header = find(R.id.ime_header);
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) header.getLayoutParams();
        lp.bottomMargin = ready ? 0 : Math.round(8 * home.getResources().getDisplayMetrics().density);
        header.setLayoutParams(lp);
    }
}
