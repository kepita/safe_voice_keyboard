package dev.notune.transcribe;

import android.content.Context;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The cards that open a page of their own and show what is set there: your
 * languages, the dictionary, the language model and the Speak screen.
 */
final class PageCards extends HomeCard {

    PageCards(AppCompatActivity home) {
        super(home);
        opens(R.id.btn_languages, LanguagesActivity.class);
        opens(R.id.btn_dictionary, DictionaryActivity.class);
        opens(R.id.btn_llm, LlmActivity.class);
        opens(R.id.btn_speak_screen, BigKeysActivity.class);
    }

    @Override
    void refresh() {
        showLanguages();
        showDictionary();
        find(R.id.img_llm_status).setVisibility(LlmStore.hasModel(home) ? View.VISIBLE : View.GONE);
        showSpeakScreen();
    }

    /**
     * Your languages ("French · English"), and until you saved them once, a
     * request to check them (they start as the phone's).
     */
    private void showLanguages() {
        List<String> names = new ArrayList<>();
        for (String code : Languages.chosen(home)) names.add(Languages.name(code));
        ((TextView) find(R.id.text_languages)).setText(TextUtils.join(" · ", names));
        boolean confirmed = Languages.confirmed(home);
        TextView desc = find(R.id.text_languages_desc);
        desc.setText(confirmed ? R.string.languages_card_desc : R.string.languages_card_check);
        desc.setTextColor(MaterialColors.getColor(home, confirmed
                ? com.google.android.material.R.attr.colorOnSurfaceVariant : androidx.appcompat.R.attr.colorPrimary, 0));
    }

    /** The dictionary's counts, once it has any entry. */
    private void showDictionary() {
        Dictionary.Data dict = Dictionary.load(home);
        TextView summary = find(R.id.text_dictionary_summary);
        boolean any = !dict.words.isEmpty() || !dict.never.isEmpty();
        summary.setVisibility(any ? View.VISIBLE : View.GONE);
        if (any) {
            summary.setText(home.getString(R.string.dictionary_card_summary, dict.words.size(), dict.never.size()));
        }
    }

    /**
     * The Speak screen's chips: the quick replies and favourite emoji the
     * keyboard shows now, for the language on the key.
     */
    private void showSpeakScreen() {
        ChipGroup group = find(R.id.speak_chips);
        group.removeAllViews();
        String code = Languages.current(home);
        Context language = BigKeysPrefs.localized(home, BigKeysPrefs.locale(code));
        List<String> items = new ArrayList<>(Arrays.asList(BigKeysPrefs.replies(language, code)));
        items.addAll(Arrays.asList(BigKeysPrefs.emoji(home)));
        for (String item : items) {
            if (item == null || item.trim().isEmpty()) continue;
            Chip chip = new Chip(home);
            chip.setText(item);
            chip.setClickable(false);
            chip.setFocusable(false);
            chip.setEnsureMinTouchTargetSize(false);
            group.addView(chip);
        }
    }
}
