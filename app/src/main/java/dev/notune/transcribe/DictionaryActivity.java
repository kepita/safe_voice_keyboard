package dev.notune.transcribe;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The user's dictionary ({@link Dictionary}): two tabs, My words and Never
 * write. Each list can be filtered to what applies with the EN or the MULTI
 * switch position, and searched. Tap a row to edit it, ✕ to delete it (with
 * Undo); the button at the bottom adds one.
 */
public class DictionaryActivity extends AppCompatActivity {

    private static final int FILTER_ALL = 0;
    private static final int FILTER_ENGLISH = 1;
    private static final int FILTER_INTERNATIONAL = 2;

    private Dictionary.Data data;
    private boolean neverTab;
    private int filter = FILTER_ALL;
    private String search = "";

    private TabLayout tabs;
    private TextView introText;
    private TextView emptyText;
    private LinearLayout list;
    private ExtendedFloatingActionButton addButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dictionary);
        data = Dictionary.load(this);

        tabs = findViewById(R.id.tabs_dict);
        introText = findViewById(R.id.text_dict_intro);
        emptyText = findViewById(R.id.text_dict_empty);
        list = findViewById(R.id.list_dict);
        addButton = findViewById(R.id.fab_dict_add);

        tabs.addTab(tabs.newTab());
        tabs.addTab(tabs.newTab());
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                neverTab = tab.getPosition() == 1;
                refresh();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });

        ChipGroup chips = findViewById(R.id.chips_dict_filter);
        chips.setOnCheckedStateChangeListener((group, ids) -> {
            int id = ids.isEmpty() ? R.id.chip_dict_all : ids.get(0);
            filter = id == R.id.chip_dict_english ? FILTER_ENGLISH
                    : id == R.id.chip_dict_international ? FILTER_INTERNATIONAL : FILTER_ALL;
            refresh();
        });

        TextInputEditText searchEdit = findViewById(R.id.edit_dict_search);
        searchEdit.setPrivateImeOptions(RustInputMethodService.OPEN_ON_LETTERS);
        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                search = s.toString().trim().toLowerCase(Locale.getDefault());
                refresh();
            }
        });

        addButton.setOnClickListener(v -> {
            if (neverTab) editNever(null);
            else editWord(null);
        });
        refresh();
    }

    // --- List ------------------------------------------------------------------------

    private void refresh() {
        tabs.getTabAt(0).setText(getString(R.string.dictionary_tab_words, data.words.size()));
        tabs.getTabAt(1).setText(getString(R.string.dictionary_tab_never, data.never.size()));
        introText.setText(neverTab ? R.string.dictionary_never_intro : R.string.dictionary_words_intro);
        addButton.setText(neverTab ? R.string.dictionary_add_never : R.string.dictionary_add_word);
        list.removeAllViews();

        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.PRIMARY);
        int shown = 0;
        if (neverTab) {
            List<Dictionary.Never> items = new ArrayList<>(data.never);
            items.sort((a, b) -> collator.compare(a.phrase, b.phrase));
            for (Dictionary.Never n : items) {
                if (!passes(n.languages, n.phrase, n.replacement)) continue;
                String detail = n.replacement.isEmpty()
                        ? getString(R.string.dictionary_removed_line)
                        : getString(R.string.dictionary_replaced_line, n.replacement);
                addRow(n.phrase, detail, n.languages, () -> editNever(n), () -> delete(n));
                shown++;
            }
        } else {
            List<Dictionary.Word> items = new ArrayList<>(data.words);
            items.sort((a, b) -> collator.compare(a.word, b.word));
            for (Dictionary.Word w : items) {
                if (!passes(w.languages, w.word, TextUtils.join(" ", w.heardAs))) continue;
                String detail = w.heardAs.isEmpty() ? null
                        : getString(R.string.dictionary_heard_as_line, TextUtils.join(", ", w.heardAs));
                addRow(w.word, detail, w.languages, () -> editWord(w), () -> delete(w));
                shown++;
            }
        }
        boolean none = neverTab ? data.never.isEmpty() : data.words.isEmpty();
        emptyText.setVisibility(shown == 0 ? View.VISIBLE : View.GONE);
        emptyText.setText(!none ? R.string.dictionary_no_match
                : neverTab ? R.string.dictionary_empty_never : R.string.dictionary_empty_words);
    }

    private boolean passes(List<String> languages, String main, String other) {
        if (filter == FILTER_ENGLISH && !Dictionary.appliesTo(languages, true)) return false;
        if (filter == FILTER_INTERNATIONAL && !Dictionary.appliesTo(languages, false)) return false;
        if (search.isEmpty()) return true;
        Locale l = Locale.getDefault();
        return main.toLowerCase(l).contains(search) || other.toLowerCase(l).contains(search);
    }

    private void addRow(String title, String detail, List<String> languages,
                        Runnable onEdit, Runnable onDelete) {
        if (list.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(MaterialColors.getColor(list,
                    com.google.android.material.R.attr.colorOutlineVariant));
            list.addView(divider, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(10), 0, dp(10));
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setBackgroundResource(ripple.resourceId);
        row.setOnClickListener(v -> onEdit.run());

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(this);
        titleView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
        titleView.setTextColor(MaterialColors.getColor(list, com.google.android.material.R.attr.colorOnSurface));
        titleView.setText(title);
        texts.addView(titleView);
        if (detail != null) {
            TextView detailView = new TextView(this);
            detailView.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
            detailView.setTextColor(MaterialColors.getColor(list,
                    com.google.android.material.R.attr.colorOnSurfaceVariant));
            detailView.setText(detail);
            texts.addView(detailView);
        }
        TextView tags = new TextView(this);
        tags.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
        tags.setTextColor(MaterialColors.getColor(list, androidx.appcompat.R.attr.colorPrimary));
        tags.setText(languagesText(languages));
        tags.setPadding(0, dp(2), 0, 0);
        texts.addView(tags);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        ImageButton delete = new ImageButton(this);
        delete.setImageResource(R.drawable.ic_close);
        delete.setImageTintList(ColorStateList.valueOf(MaterialColors.getColor(list,
                com.google.android.material.R.attr.colorOnSurfaceVariant)));
        TypedValue round = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, round, true);
        delete.setBackgroundResource(round.resourceId);
        delete.setContentDescription(getString(R.string.dictionary_delete_named, title));
        delete.setOnClickListener(v -> onDelete.run());
        row.addView(delete, new LinearLayout.LayoutParams(dp(48), dp(48)));
        list.addView(row);
    }

    /** "All languages", or the languages' names: "English · Dutch". */
    private String languagesText(List<String> languages) {
        if (languages.isEmpty()) return getString(R.string.dictionary_all_languages);
        List<String> names = new ArrayList<>();
        for (String code : orderedLanguages()) {
            if (languages.contains(code)) names.add(Dictionary.languageName(code));
        }
        for (String code : languages) {
            if (!names.contains(Dictionary.languageName(code))) names.add(Dictionary.languageName(code));
        }
        return TextUtils.join(" · ", names);
    }

    private void delete(Dictionary.Word w) {
        int at = data.words.indexOf(w);
        data.words.remove(w);
        saveAndRefresh();
        undoSnackbar(w.word, () -> data.words.add(Math.min(at, data.words.size()), w));
    }

    private void delete(Dictionary.Never n) {
        int at = data.never.indexOf(n);
        data.never.remove(n);
        saveAndRefresh();
        undoSnackbar(n.phrase, () -> data.never.add(Math.min(at, data.never.size()), n));
    }

    private void undoSnackbar(String name, Runnable restore) {
        Snackbar.make(list, getString(R.string.dictionary_deleted, name), Snackbar.LENGTH_LONG)
                .setAnchorView(addButton)
                .setAction(R.string.ime_undo, v -> {
                    restore.run();
                    saveAndRefresh();
                })
                .show();
    }

    private void saveAndRefresh() {
        if (!Dictionary.save(this, data)) {
            Snackbar.make(list, R.string.dictionary_save_failed, Snackbar.LENGTH_LONG)
                    .setAnchorView(addButton).show();
        }
        refresh();
    }

    // --- Editing ---------------------------------------------------------------------

    /** Adds (word == null) or edits a word of My words. */
    private void editWord(Dictionary.Word word) {
        LinearLayout form = form();
        TextInputLayout wordLayout = field(form, R.string.dictionary_word, R.string.dictionary_word_helper);
        TextInputLayout heardLayout = field(form, R.string.dictionary_heard_as, R.string.dictionary_heard_as_helper);
        // Dictate here to catch how the speech model writes the word: voice
        // first, and kept as transcribed (the dictionary doesn't fix it).
        heardLayout.getEditText().setPrivateImeOptions(RustInputMethodService.RAW_DICTATION);
        List<String> languages = new ArrayList<>(word == null ? new ArrayList<>() : word.languages);
        languagesButton(form, languages);
        if (word != null) {
            wordLayout.getEditText().setText(word.word);
            heardLayout.getEditText().setText(TextUtils.join(", ", word.heardAs));
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(word == null ? R.string.dictionary_add_word : R.string.dictionary_edit_word)
                .setView(form)
                .setPositiveButton(R.string.dictionary_save, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (word != null) builder.setNeutralButton(R.string.clipboard_delete, (d, w) -> delete(word));
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = wordLayout.getEditText().getText().toString().trim().replaceAll("\\s+", " ");
            String key = Dictionary.key(text);
            if (key.isEmpty()) {
                wordLayout.setError(getString(R.string.dictionary_required));
                return;
            }
            for (Dictionary.Word other : data.words) {
                if (other != word && Dictionary.key(other.word).equals(key)) {
                    wordLayout.setError(getString(R.string.dictionary_duplicate));
                    return;
                }
            }
            Dictionary.Word w = word != null ? word : new Dictionary.Word();
            w.word = text;
            w.heardAs = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            seen.add(text.toLowerCase(Locale.ROOT));
            for (String heard : Dictionary.splitList(heardLayout.getEditText().getText().toString())) {
                // A spelling that only differs in spaces ("cool blue" for
                // "Coolblue") is kept too: the word already matches it, but
                // it shows in the list and in the language model's hint.
                // The word itself, or the same spelling twice, is not.
                if (Dictionary.key(heard).isEmpty() || !seen.add(heard.toLowerCase(Locale.ROOT))) continue;
                w.heardAs.add(heard);
            }
            w.languages = languages;
            if (word == null) data.words.add(w);
            saveAndRefresh();
            dialog.dismiss();
        });
    }

    /** Adds (never == null) or edits a phrase of Never write. */
    private void editNever(Dictionary.Never never) {
        LinearLayout form = form();
        TextInputLayout phraseLayout = field(form, R.string.dictionary_phrase, 0);

        MaterialButtonToggleGroup mode = new MaterialButtonToggleGroup(this);
        mode.setSingleSelection(true);
        mode.setSelectionRequired(true);
        MaterialButton remove = toggleButton(R.string.dictionary_remove);
        MaterialButton replace = toggleButton(R.string.dictionary_replace);
        mode.addView(remove, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mode.addView(replace, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeParams.topMargin = dp(12);
        form.addView(mode, modeParams);

        TextInputLayout replacementLayout = field(form, R.string.dictionary_replacement, 0);
        List<String> languages = new ArrayList<>(never == null ? new ArrayList<>() : never.languages);
        languagesButton(form, languages);

        boolean replacing = never != null && !never.replacement.isEmpty();
        mode.check(replacing ? replace.getId() : remove.getId());
        replacementLayout.setVisibility(replacing ? View.VISIBLE : View.GONE);
        mode.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) replacementLayout.setVisibility(id == replace.getId() ? View.VISIBLE : View.GONE);
        });
        if (never != null) {
            phraseLayout.getEditText().setText(never.phrase);
            replacementLayout.getEditText().setText(never.replacement);
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(never == null ? R.string.dictionary_add_never : R.string.dictionary_edit_never)
                .setView(form)
                .setPositiveButton(R.string.dictionary_save, null)
                .setNegativeButton(android.R.string.cancel, null);
        if (never != null) builder.setNeutralButton(R.string.clipboard_delete, (d, w) -> delete(never));
        AlertDialog dialog = builder.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = phraseLayout.getEditText().getText().toString().trim().replaceAll("\\s+", " ");
            String key = Dictionary.key(text);
            if (key.isEmpty()) {
                phraseLayout.setError(getString(R.string.dictionary_required));
                return;
            }
            for (Dictionary.Never other : data.never) {
                if (other != never && Dictionary.key(other.phrase).equals(key)) {
                    phraseLayout.setError(getString(R.string.dictionary_duplicate));
                    return;
                }
            }
            String replacement = mode.getCheckedButtonId() == replace.getId()
                    ? replacementLayout.getEditText().getText().toString().trim().replaceAll("\\s+", " ")
                    : "";
            if (mode.getCheckedButtonId() == replace.getId() && replacement.isEmpty()) {
                replacementLayout.setError(getString(R.string.dictionary_required));
                return;
            }
            Dictionary.Never n = never != null ? never : new Dictionary.Never();
            n.phrase = text;
            n.replacement = replacement;
            n.languages = languages;
            if (never == null) data.never.add(n);
            saveAndRefresh();
            dialog.dismiss();
        });
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        return form;
    }

    private TextInputLayout field(LinearLayout form, int hintRes, int helperRes) {
        TextInputLayout layout = new TextInputLayout(this, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setHint(getString(hintRes));
        if (helperRes != 0) layout.setHelperText(getString(helperRes));
        TextInputEditText edit = new TextInputEditText(layout.getContext());
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setMaxLines(1);
        // Exact spellings are typed: this app's keyboard opens on letters here.
        edit.setPrivateImeOptions(RustInputMethodService.OPEN_ON_LETTERS);
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                layout.setError(null);
            }
        });
        layout.addView(edit);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        form.addView(layout, params);
        return layout;
    }

    private MaterialButton toggleButton(int textRes) {
        MaterialButton b = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setId(View.generateViewId());
        b.setText(textRes);
        return b;
    }

    /** A "Languages: …" button that opens the language choice and updates {@code languages}. */
    private void languagesButton(LinearLayout form, List<String> languages) {
        TextView label = new TextView(this);
        label.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
        label.setText(R.string.dictionary_languages);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(16);
        form.addView(label, labelParams);

        MaterialButton button = new MaterialButton(this, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        button.setText(languagesText(languages));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setOnClickListener(v -> chooseLanguages(languages, () -> button.setText(languagesText(languages))));
        form.addView(button, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** English first, then the others by name in the phone's language. */
    private static List<String> orderedLanguages() {
        List<String> codes = new ArrayList<>();
        for (String c : Dictionary.LANGUAGES) {
            if (!Dictionary.ENGLISH.equals(c)) codes.add(c);
        }
        Collator collator = Collator.getInstance();
        codes.sort((a, b) -> collator.compare(Dictionary.languageName(a), Dictionary.languageName(b)));
        codes.add(0, Dictionary.ENGLISH);
        return codes;
    }

    /** "All languages" or any of the speech model's languages; none checked = all. */
    private void chooseLanguages(List<String> languages, Runnable onChanged) {
        List<String> codes = orderedLanguages();
        String[] names = new String[codes.size() + 1];
        boolean[] checked = new boolean[names.length];
        names[0] = getString(R.string.dictionary_all_languages);
        checked[0] = languages.isEmpty();
        for (int i = 0; i < codes.size(); i++) {
            names[i + 1] = Dictionary.languageName(codes.get(i));
            checked[i + 1] = languages.contains(codes.get(i));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dictionary_languages)
                .setMultiChoiceItems(names, checked, (d, which, isChecked) -> {
                    checked[which] = isChecked;
                    ListView lv = ((AlertDialog) d).getListView();
                    if (which == 0 && isChecked) {
                        for (int i = 1; i < checked.length; i++) {
                            checked[i] = false;
                            lv.setItemChecked(i, false);
                        }
                    } else if (which > 0 && isChecked && checked[0]) {
                        checked[0] = false;
                        lv.setItemChecked(0, false);
                    }
                })
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    languages.clear();
                    for (int i = 1; i < checked.length; i++) {
                        if (checked[i]) languages.add(codes.get(i - 1));
                    }
                    onChanged.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
