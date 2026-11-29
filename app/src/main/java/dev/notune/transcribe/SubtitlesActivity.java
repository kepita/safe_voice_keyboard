package dev.notune.transcribe;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

/**
 * Live subtitles page, opened from the main screen's Settings card: starts
 * live subtitles (through {@link LiveSubtitleActivity}, which asks for the
 * screen-capture consent) and holds the settings that only apply to them.
 * The speech engine isn't loaded here: {@link LiveSubtitleService} loads it
 * when subtitles start.
 */
public class SubtitlesActivity extends AppCompatActivity {

    private Button startButton;
    private Button addModelButton;
    private TextView noModelText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_subtitles);

        startButton = findViewById(R.id.btn_subs_start);
        addModelButton = findViewById(R.id.btn_add_model);
        noModelText = findViewById(R.id.text_no_model);

        startButton.setOnClickListener(v ->
                startActivity(new Intent(this, LiveSubtitleActivity.class)));
        addModelButton.setOnClickListener(v ->
                startActivity(new Intent(this, ModelsActivity.class)));

        View advancedButton = findViewById(R.id.btn_subs_advanced);
        advancedButton.setOnClickListener(v -> showAdvancedDialog());
        if (!LiveSubtitleService.isSupported()) {
            // Capturing other apps' audio needs Android 10.
            advancedButton.setVisibility(View.GONE);
            ((TextView) findViewById(R.id.text_subs_desc)).setText(R.string.subs_unsupported);
        }

        // Live subtitle line limit: 2 (default), 4, or 0 = unlimited.
        RadioGroup linesGroup = findViewById(R.id.rg_subtitle_lines);
        int lines = SubtitlePrefs.getMaxLines(this);
        if (lines == 4) {
            linesGroup.check(R.id.rb_subs_4);
        } else if (lines == 0) {
            linesGroup.check(R.id.rb_subs_all);
        } else {
            linesGroup.check(R.id.rb_subs_2);
        }
        linesGroup.setOnCheckedChangeListener((group, checkedId) -> {
            int value = checkedId == R.id.rb_subs_4 ? 4
                    : checkedId == R.id.rb_subs_all ? 0 : 2;
            SubtitlePrefs.setMaxLines(this, value);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Re-check on return from the models screen.
        boolean supported = LiveSubtitleService.isSupported();
        boolean hasModel = ModelStore.hasAnyModel(this);
        boolean showNoModel = supported && !hasModel;
        noModelText.setVisibility(showNoModel ? View.VISIBLE : View.GONE);
        addModelButton.setVisibility(showNoModel ? View.VISIBLE : View.GONE);
        startButton.setEnabled(supported && hasModel);
    }

    /**
     * Explains the adb escape hatch for the MediaProjection consent dialog:
     * once the PROJECT_MEDIA app-op is set to allow, the system permission
     * activity returns RESULT_OK immediately, so subtitles start without the
     * "Start recording or casting?" sheet. No app code depends on this — the
     * normal dialog flow is the untouched fallback.
     */
    private void showAdvancedDialog() {
        String allowCmd = "adb shell appops set --user 0 " + getPackageName()
                + " PROJECT_MEDIA allow";
        String resetCmd = "adb shell appops set --user 0 " + getPackageName()
                + " PROJECT_MEDIA default";
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.subs_advanced_title)
                .setMessage(getString(R.string.subs_advanced_body, allowCmd, resetCmd))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.subs_advanced_copy, (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("adb", allowCmd));
                    Snackbar.make(findViewById(android.R.id.content),
                            R.string.subs_advanced_copied, Snackbar.LENGTH_LONG).show();
                })
                .show();
    }
}
