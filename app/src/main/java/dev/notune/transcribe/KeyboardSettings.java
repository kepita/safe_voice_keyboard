package dev.notune.transcribe;

import android.text.TextUtils;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.slider.Slider;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

/**
 * Settings › Keyboard: letters, how keys type, where it opens, what it
 * learned, its height and how fast held delete goes. All apply the next time
 * the keyboard opens.
 */
final class KeyboardSettings extends HomeCard {

    KeyboardSettings(AppCompatActivity home) {
        super(home);
        // Each language has its own letters, set in Your languages.
        opens(R.id.row_big_letters, LanguagesActivity.class);
        bindSwitch(R.id.switch_big_lift, BigKeysPrefs.liftToType(home), on -> BigKeysPrefs.setLiftToType(home, on));
        bindSwitch(R.id.switch_big_fix_space, BigKeysPrefs.fixOnSpace(home), on -> BigKeysPrefs.setFixOnSpace(home, on));
        bindSwitch(R.id.switch_big_learn, BigKeysPrefs.learnTyping(home), on -> BigKeysPrefs.setLearnTyping(home, on));
        bindSwitch(R.id.switch_big_start_speak, BigKeysPrefs.startOnSpeak(home),
                on -> BigKeysPrefs.setStartOnSpeak(home, on));
        onTap(R.id.btn_hidden_words, this::showHiddenWords);
        onTap(R.id.btn_forget_learned, this::askToForget);

        // In percent of the screen's height.
        bindSlider(R.id.slider_keyboard_height, R.id.text_keyboard_height, BigKeysPrefs.heightPercent(home),
                percent -> home.getString(R.string.setting_keyboard_height_value, percent),
                percent -> BigKeysPrefs.setHeightPercent(home, percent));

        // One word every so many milliseconds.
        Slider speed = find(R.id.slider_delete_speed);
        speed.setValueFrom(BigKeysPrefs.DELETE_REPEAT_MIN);
        speed.setValueTo(BigKeysPrefs.DELETE_REPEAT_MAX);
        speed.setStepSize(50);
        bindSlider(R.id.slider_delete_speed, R.id.text_delete_speed, BigKeysPrefs.deleteRepeatMs(home),
                this::deleteSpeedText, ms -> BigKeysPrefs.setDeleteRepeatMs(home, ms));
    }

    /** A slider with its value in words beside its name and over the finger. */
    private void bindSlider(int sliderId, int textId, int now, IntFunction<String> words, IntConsumer change) {
        Slider slider = find(sliderId);
        TextView text = find(textId);
        slider.setValue(now);
        text.setText(words.apply(now));
        slider.setLabelFormatter(v -> words.apply(Math.round(v)));
        slider.addOnChangeListener((s, value, fromUser) -> {
            text.setText(words.apply(Math.round(value)));
            if (fromUser) change.accept(Math.round(value));
        });
    }

    /** "One word every 0.25 s", in the phone's number format. */
    private String deleteSpeedText(int ms) {
        NumberFormat f = NumberFormat.getNumberInstance();
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return home.getString(R.string.setting_delete_speed_value, f.format(ms / 1000.0));
    }

    /** Each language's letters: "French AZERTY · English QWERTY". */
    @Override
    void refresh() {
        List<String> letters = new ArrayList<>();
        for (String code : Languages.chosen(home)) {
            letters.add(home.getString(R.string.big_keys_letters_of, Languages.name(code),
                    Languages.layout(home, code).label()));
        }
        ((TextView) find(R.id.text_big_letters)).setText(TextUtils.join(" · ", letters));
    }

    private void askToForget() {
        new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.big_keys_forget_title)
                .setMessage(R.string.big_keys_forget_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.big_keys_forget_button, (d, w) -> {
                    LearnedWords learned = LearnedWords.get(home);
                    learned.forget();
                    learned.saveSoon(home);
                })
                .show();
    }

    /** The words held on a suggestion ("Don't suggest"): tick some to bring them back. */
    private void showHiddenWords() {
        LearnedWords learned = LearnedWords.get(home);
        String[] hidden = learned.hiddenWords().toArray(new String[0]);
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.big_keys_hidden_words);
        if (hidden.length == 0) {
            dialog.setMessage(R.string.big_keys_hidden_none)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        boolean[] ticked = new boolean[hidden.length];
        dialog.setMultiChoiceItems(hidden, ticked, (d, which, on) -> ticked[which] = on)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.big_keys_hidden_bring_back, (d, w) -> {
                    List<String> back = new ArrayList<>();
                    for (int k = 0; k < hidden.length; k++) if (ticked[k]) back.add(hidden[k]);
                    learned.bringBack(back);
                    learned.saveSoon(home);
                })
                .show();
    }
}
