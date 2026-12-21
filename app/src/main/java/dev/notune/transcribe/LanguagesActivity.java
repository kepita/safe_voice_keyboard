package dev.notune.transcribe;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Your languages: the ones you speak, in the order the Speak screen's
 * language key goes round them, each with its speech model (the best
 * installed one for it unless you choose another) and its letters (AZERTY,
 * QWERTY or QWERTZ), and "Only my languages".
 * Every change is saved right away (see {@link Languages}).
 */
public class LanguagesActivity extends AppCompatActivity {

    private LinearLayout list;
    private Languages.State state;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_languages);
        list = findViewById(R.id.languages_list);
        state = Languages.get(this);

        findViewById(R.id.btn_language_add).setOnClickListener(v -> addLanguage());
        View confirm = findViewById(R.id.btn_languages_confirm);
        confirm.setVisibility(Languages.confirmed(this) ? View.GONE : View.VISIBLE);
        confirm.setOnClickListener(v -> {
            save();
            finish();
        });

        MaterialSwitch lead = findViewById(R.id.switch_lead_phrase);
        lead.setChecked(state.leadPhrase);
        lead.setOnCheckedChangeListener((b, on) -> {
            state.leadPhrase = on;
            save();
        });

        MaterialSwitch onlyMine = findViewById(R.id.switch_only_mine);
        onlyMine.setChecked(state.onlyMine);
        onlyMine.setOnCheckedChangeListener((b, on) -> {
            state.onlyMine = on;
            save();
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Models may have been added or removed meanwhile.
        state = Languages.get(this);
        refresh();
    }

    private void save() {
        Languages.save(this, state);
        findViewById(R.id.btn_languages_confirm).setVisibility(View.GONE);
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /** One row per language: its name, model and letters; up and remove. A tap changes the model or the letters. */
    private void refresh() {
        list.removeAllViews();
        List<String> imported = ModelStore.importedModels(this);
        boolean builtin = ModelStore.hasBuiltinModel(this);
        String onKey = state.current();
        for (int i = 0; i < state.languages.size(); i++) {
            final String code = state.languages.get(i);
            final int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(64));
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            row.setBackgroundResource(ripple.resourceId);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> chooseSetting(code));

            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(state.languages.size() > 1 && code.equals(onKey)
                    ? getString(R.string.languages_on_key, Languages.name(code)) : Languages.name(code));
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0));
            texts.addView(name);
            TextView model = new TextView(this);
            model.setText(modelLine(code, imported, builtin));
            model.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            model.setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0));
            texts.addView(model);
            TextView letters = new TextView(this);
            letters.setText(getString(R.string.languages_letters, layoutOf(code).label()));
            letters.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            letters.setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0));
            texts.addView(letters);
            row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (index > 0) {
                row.addView(iconButton(R.drawable.ic_arrow_up,
                        getString(R.string.languages_move_up, Languages.name(code)), v -> {
                            state.languages.remove(index);
                            state.languages.add(index - 1, code);
                            save();
                            refresh();
                        }));
            }
            if (state.languages.size() > 1) {
                row.addView(iconButton(R.drawable.ic_close,
                        getString(R.string.languages_remove, Languages.name(code)), v -> {
                            state.languages.remove(code);
                            state.models.remove(code);
                            state.layouts.remove(code);
                            save();
                            refresh();
                        }));
            }
            list.addView(row);
        }
    }

    private ImageButton iconButton(int icon, String description, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setImageTintList(ColorStateList.valueOf(MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, 0)));
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        b.setBackgroundResource(ripple.resourceId);
        b.setContentDescription(description);
        b.setOnClickListener(click);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        return b;
    }

    /** "Parakeet Ultra · automatic", or that no installed model writes it. */
    private String modelLine(String code, List<String> imported, boolean builtin) {
        if (Languages.modelsFor(code, imported, builtin).isEmpty()) {
            return getString(R.string.languages_no_model);
        }
        String model = Languages.modelOf(state, code, imported, builtin);
        boolean chosen = model.equals(state.models.get(code));
        return getString(chosen ? R.string.languages_model_chosen : R.string.languages_model_auto, display(model));
    }

    private String display(String model) {
        if (Languages.BUILTIN.equals(model)) return getString(R.string.models_builtin);
        return ModelStore.isGguf(model) ? model.substring(0, model.length() - 5) : model;
    }

    private KeyLayout layoutOf(String code) {
        return Languages.layoutOf(state, code, BigKeysPrefs.layoutBefore(this));
    }

    /** A language tapped: its speech model, or its letters. */
    private void chooseSetting(String code) {
        String[] items = {
                getString(R.string.languages_choose_model),
                getString(R.string.languages_choose_letters),
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(Languages.name(code))
                .setItems(items, (d, which) -> {
                    if (which == 0) chooseModel(code);
                    else chooseLetters(code);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** AZERTY, QWERTY or QWERTZ for a language. */
    private void chooseLetters(String code) {
        KeyLayout[] layouts = KeyLayout.values();
        String[] names = new String[layouts.length];
        int checked = 0;
        for (int i = 0; i < layouts.length; i++) {
            names[i] = layouts[i].label();
            if (layouts[i] == layoutOf(code)) checked = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.languages_letters_title, Languages.name(code)))
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    state.layouts.put(code, layouts[which]);
                    save();
                    refresh();
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The models installed for a language: automatic (the best), or one of them. */
    private void chooseModel(String code) {
        List<String> imported = ModelStore.importedModels(this);
        boolean builtin = ModelStore.hasBuiltinModel(this);
        List<String> fit = Languages.modelsFor(code, imported, builtin);
        if (fit.isEmpty()) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(Languages.name(code))
                    .setMessage(getString(R.string.languages_no_model_desc,
                            Languages.nameInSentence(code, java.util.Locale.getDefault())))
                    .setPositiveButton(R.string.btn_models, (d, w) ->
                            startActivity(new Intent(this, ModelsActivity.class)))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return;
        }
        String[] names = new String[fit.size() + 1];
        names[0] = getString(R.string.languages_model_automatic, display(fit.get(0)));
        String chosen = state.models.get(code);
        int checked = 0;
        for (int i = 0; i < fit.size(); i++) {
            names[i + 1] = display(fit.get(i));
            if (fit.get(i).equals(chosen)) checked = i + 1;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.languages_model_title, Languages.name(code)))
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    if (which == 0) state.models.remove(code);
                    else state.models.put(code, fit.get(which - 1));
                    save();
                    refresh();
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The phone's languages first, then the others by name. */
    private void addLanguage() {
        List<String> codes = new ArrayList<>();
        for (String c : Languages.fromPhone(Languages.phoneTags())) {
            if (!state.languages.contains(c)) codes.add(c);
        }
        int phone = codes.size();
        List<String> rest = new ArrayList<>();
        for (String c : Arrays.asList(Languages.OFFERED)) {
            if (!state.languages.contains(c) && !codes.contains(c)) rest.add(c);
        }
        Collator collator = Collator.getInstance();
        rest.sort((a, b) -> collator.compare(Languages.name(a), Languages.name(b)));
        codes.addAll(rest);
        List<String> imported = ModelStore.importedModels(this);
        boolean builtin = ModelStore.hasBuiltinModel(this);
        String[] names = new String[codes.size()];
        for (int i = 0; i < codes.size(); i++) {
            String n = Languages.name(codes.get(i));
            if (i < phone) n = getString(R.string.languages_phone, n);
            if (Languages.modelsFor(codes.get(i), imported, builtin).isEmpty()) {
                n = getString(R.string.languages_needs_model, n);
            }
            names[i] = n;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.languages_add)
                .setItems(names, (d, which) -> {
                    Languages.add(state, codes.get(which));
                    save();
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
