package dev.notune.transcribe;

import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Settings › Dictation and Appearance, and the CPU threads under Advanced. */
final class GeneralSettings extends HomeCard {
    /** Theme choices, in the order the picker lists them. */
    private static final int[] THEME_MODES = {
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
    };
    private static final int[] THEME_LABELS = {
            R.string.theme_system, R.string.theme_light, R.string.theme_dark,
    };

    /** @param reloadModel loads the speech model again, with the threads as set now */
    GeneralSettings(AppCompatActivity home, Runnable reloadModel) {
        super(home);
        bindSwitch(R.id.switch_auto_record, AppSettings.Switch.AUTO_RECORD);
        bindSwitch(R.id.switch_pause_audio, AppSettings.Switch.PAUSE_AUDIO);
        bindSwitch(R.id.switch_record_background, AppSettings.Switch.RECORD_IN_BACKGROUND);
        bindSwitch(R.id.switch_final_full_stop, AppSettings.Switch.FINAL_FULL_STOP);
        bindSwitch(R.id.switch_full_stop_space, AppSettings.Switch.SPACE_AFTER_FULL_STOP);
        // Theme: one row with the current choice; a tap opens a picker.
        onTap(R.id.row_theme, this::chooseTheme);
        showTheme();
        bindThreads(reloadModel);
    }

    /** A switch that shows and changes a setting. */
    private void bindSwitch(int id, AppSettings.Switch setting) {
        bindSwitch(id, AppSettings.isOn(home, setting), on -> AppSettings.set(home, setting, on));
    }

    private int themeIndex() {
        int mode = ThemePrefs.getMode(home);
        for (int i = 0; i < THEME_MODES.length; i++) {
            if (THEME_MODES[i] == mode) return i;
        }
        return 0;
    }

    private void showTheme() {
        ((TextView) find(R.id.text_theme_value)).setText(THEME_LABELS[themeIndex()]);
    }

    private void chooseTheme() {
        CharSequence[] labels = new CharSequence[THEME_LABELS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = home.getString(THEME_LABELS[i]);
        new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.section_appearance)
                .setSingleChoiceItems(labels, themeIndex(), (dialog, which) -> {
                    dialog.dismiss();
                    // Applies at once; AppCompat recreates the screen.
                    if (THEME_MODES[which] != ThemePrefs.getMode(home)) ThemePrefs.setMode(home, THEME_MODES[which]);
                    showTheme();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * CPU thread count for inference, stored in {@link AppSettings.Text#MODEL_THREADS}. Empty =
     * automatic (the engine derives it from the CPU topology). Offered values
     * cover the realistic range on phones; the engine treats anything invalid
     * as automatic. A change reloads the model.
     */
    private void bindThreads(Runnable reloadModel) {
        String stored = AppSettings.read(home, AppSettings.Text.MODEL_THREADS);
        List<String> values = new ArrayList<>(Arrays.asList("", "1", "2", "3", "4", "5", "6", "8"));
        if (!stored.isEmpty() && !values.contains(stored)) values.add(stored);
        List<String> labels = new ArrayList<>(values);
        labels.set(0, home.getString(R.string.models_threads_auto));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(home, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        Spinner spinner = find(R.id.spinner_threads);
        spinner.setAdapter(adapter);
        spinner.setSelection(Math.max(0, values.indexOf(stored)), false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String value = values.get(position);
                if (value.equals(AppSettings.read(home, AppSettings.Text.MODEL_THREADS))) return;
                AppSettings.write(home, AppSettings.Text.MODEL_THREADS, value);
                if (ModelStore.hasAnyModel(home)) reloadModel.run();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }
}
