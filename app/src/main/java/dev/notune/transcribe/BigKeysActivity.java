package dev.notune.transcribe;

import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Arrays;
import java.util.Locale;

/**
 * The Speak screen page, opened from Settings: the keyboard's quick replies
 * (each voice model its own), favourite emoji, and its language with the
 * MULTI voice model. Set up once, for whoever uses the phone; the keyboard
 * picks the changes up the next time it opens.
 */
public class BigKeysActivity extends AppCompatActivity {

    /** Intent extra: open at the E-mail addresses card. */
    static final String EXTRA_EMAIL = "dev.notune.transcribe.email";

    /** Longest quick reply: it has to fit a key. */
    private static final int REPLY_MAX = 24;

    private LinearLayout repliesBox;
    /** Whose replies the fields show: the EN voice model's, or MULTI's. */
    private boolean repliesEnglish;
    private TextView multiLanguageText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_big_keys);

        // The keys' language with MULTI, French unless chosen otherwise.
        multiLanguageText = findViewById(R.id.text_big_multi_language);
        showMultiLanguage();
        findViewById(R.id.row_big_multi_language).setOnClickListener(v -> chooseMultiLanguage());

        // Each voice model has its own replies, in its language; the EN set
        // only matters with the English model.
        repliesBox = findViewById(R.id.big_replies);
        MaterialButtonToggleGroup model = findViewById(R.id.toggle_big_replies_model);
        boolean englishOffered = ModelStore.hasEnglishModel(this);
        model.setVisibility(englishOffered ? View.VISIBLE : View.GONE);
        repliesEnglish = englishOffered && ModelStore.startWithEnglish(this);
        model.check(repliesEnglish ? R.id.btn_big_replies_en : R.id.btn_big_replies_multi);
        model.addOnButtonCheckedListener((g, id, checked) -> {
            if (!checked) return;
            repliesEnglish = id == R.id.btn_big_replies_en;
            buildReplies();
        });
        buildReplies();
        buildEmoji(findViewById(R.id.big_emoji));
        setUpEmailAddresses();
        if (getIntent().getBooleanExtra(EXTRA_EMAIL, false)) showEmailCard();
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_EMAIL, false)) showEmailCard();
    }

    /**
     * Opened from the keyboard's "Set your e-mail" key: straight to the
     * E-mail addresses card, with the cursor in its field.
     */
    private void showEmailCard() {
        android.widget.ScrollView scroll = findViewById(R.id.big_keys_scroll);
        View card = findViewById(R.id.card_email);
        scroll.post(() -> {
            scroll.smoothScrollTo(0, card.getTop());
            findViewById(R.id.email_add_field).requestFocus();
        });
    }

    // --- E-mail addresses ------------------------------------------------------

    /** The user's own addresses, remembering typed ones, and forgetting them. */
    private void setUpEmailAddresses() {
        TextInputEditText field = findViewById(R.id.email_add_field);
        TextInputLayout fieldLayout = findViewById(R.id.email_add_layout);
        Runnable add = () -> {
            CharSequence t = field.getText();
            String a = t == null ? "" : t.toString().trim().toLowerCase(Locale.ROOT);
            if (!EmailAddresses.isComplete(a)) {
                fieldLayout.setError(getString(R.string.email_not_complete));
                return;
            }
            fieldLayout.setError(null);
            EmailAddresses.Data d = EmailAddresses.load(this);
            if (!d.mine.contains(a)) d.mine.add(a);
            d.recent.remove(a);
            EmailAddresses.save(this, d);
            field.setText("");
            showEmailAddresses();
        };
        findViewById(R.id.email_add_button).setOnClickListener(v -> add.run());
        field.setOnEditorActionListener((v, actionId, event) -> {
            add.run();
            return true;
        });
        MaterialSwitch remember = findViewById(R.id.switch_email_remember);
        remember.setChecked(EmailAddresses.load(this).remember);
        remember.setOnCheckedChangeListener((b, on) -> {
            EmailAddresses.Data d = EmailAddresses.load(this);
            d.remember = on;
            EmailAddresses.save(this, d);
            showEmailAddresses();
        });
        findViewById(R.id.email_forget_button).setOnClickListener(v -> {
            EmailAddresses.Data d = EmailAddresses.load(this);
            d.recent.clear();
            EmailAddresses.save(this, d);
            showEmailAddresses();
        });
        showEmailAddresses();
    }

    private void showEmailAddresses() {
        EmailAddresses.Data d = EmailAddresses.load(this);
        LinearLayout mine = findViewById(R.id.email_mine_list);
        mine.removeAllViews();
        for (String a : d.mine) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(a);
            name.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge);
            row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            MaterialButton remove = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialIconButtonStyle);
            remove.setIconResource(R.drawable.ic_close);
            remove.setContentDescription(getString(R.string.email_remove_desc, a));
            remove.setOnClickListener(v -> {
                EmailAddresses.Data now = EmailAddresses.load(this);
                now.mine.remove(a);
                EmailAddresses.save(this, now);
                showEmailAddresses();
            });
            row.addView(remove);
            mine.addView(row);
        }
        LinearLayout recent = findViewById(R.id.email_recent_list);
        recent.removeAllViews();
        if (d.remember) {
            for (int i = 0; i < Math.min(4, d.recent.size()); i++) {
                TextView line = new TextView(this);
                line.setText(d.recent.get(i));
                line.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
                line.setTextColor(com.google.android.material.color.MaterialColors.getColor(line,
                        com.google.android.material.R.attr.colorOnSurfaceVariant));
                int p = Math.round(4 * getResources().getDisplayMetrics().density);
                line.setPadding(0, p, 0, p);
                recent.addView(line);
            }
        }
        MaterialButton forget = findViewById(R.id.email_forget_button);
        forget.setEnabled(!d.recent.isEmpty());
        forget.setText(d.recent.isEmpty() ? getString(R.string.email_forget_none)
                : getString(R.string.email_forget, d.recent.size()));
    }

    /** "Français": a language's name, written in that language. */
    private static String languageName(String tag) {
        Locale l = Locale.forLanguageTag(tag);
        String name = l.getDisplayLanguage(l);
        return name.isEmpty() ? tag : name.substring(0, 1).toUpperCase(l) + name.substring(1);
    }

    private void showMultiLanguage() {
        multiLanguageText.setText(languageName(BigKeysPrefs.multiLanguage(this)));
    }

    private void chooseMultiLanguage() {
        String[] tags = BigKeysPrefs.LANGUAGES;
        String[] names = new String[tags.length];
        int current = 0;
        String chosen = BigKeysPrefs.multiLanguage(this);
        for (int i = 0; i < tags.length; i++) {
            names[i] = languageName(tags[i]);
            if (tags[i].equals(chosen)) current = i;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.big_keys_multi_language)
                .setSingleChoiceItems(names, current, (dialog, which) -> {
                    BigKeysPrefs.setMultiLanguage(this, tags[which]);
                    showMultiLanguage();
                    // MULTI's suggested replies are now in that language.
                    if (!repliesEnglish) buildReplies();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Five fields for the chosen voice model's replies; emptied, a field
     * gives the suggested reply back, in that model's language.
     */
    private void buildReplies() {
        LinearLayout box = repliesBox;
        box.removeAllViews();
        final boolean english = repliesEnglish;
        android.content.Context language = BigKeysPrefs.localized(this, BigKeysPrefs.locale(this, english));
        String[] replies = BigKeysPrefs.replies(language, english);
        String[] defaults = language.getResources().getStringArray(R.array.big_keys_default_replies);
        for (int i = 0; i < BigKeysPrefs.REPLY_COUNT; i++) {
            final int index = i;
            TextInputLayout field = new TextInputLayout(this, null,
                    com.google.android.material.R.attr.textInputOutlinedDenseStyle);
            field.setHint(getString(R.string.big_keys_reply_n, i + 1));
            if (i < defaults.length) field.setPlaceholderText(defaults[i]);
            TextInputEditText edit = new TextInputEditText(field.getContext());
            edit.setSingleLine(true);
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            edit.setFilters(new InputFilter[] {new InputFilter.LengthFilter(REPLY_MAX)});
            edit.setText(replies[i]);
            edit.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) { }

                @Override
                public void afterTextChanged(Editable s) {
                    BigKeysPrefs.setReply(BigKeysActivity.this, english, index, s.toString());
                }
            });
            field.addView(edit);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 6,
                    getResources().getDisplayMetrics()));
            box.addView(field, params);
        }
    }

    /** Four buttons; a tap moves one to the next emoji the others don't show. */
    private void buildEmoji(LinearLayout box) {
        String[] emoji = BigKeysPrefs.emoji(this);
        for (int i = 0; i < emoji.length; i++) {
            final int index = i;
            MaterialButton button = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            button.setText(emoji[i]);
            button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
            button.setContentDescription(getString(R.string.big_keys_emoji_n, i + 1) + ": " + emoji[i]);
            button.setOnClickListener(v -> {
                String[] now = BigKeysPrefs.emoji(this);
                java.util.List<String> choices = Arrays.asList(BigKeysPrefs.EMOJI_CHOICES);
                int n = choices.indexOf(now[index]);
                String next;
                do {
                    n = (n + 1) % choices.size();
                    next = choices.get(n);
                } while (isTaken(now, index, next));
                BigKeysPrefs.setEmoji(this, index, next);
                button.setText(next);
                button.setContentDescription(getString(R.string.big_keys_emoji_n, index + 1) + ": " + next);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) params.setMarginStart(Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 8, getResources().getDisplayMetrics())));
            box.addView(button, params);
        }
    }

    private static boolean isTaken(String[] emoji, int except, String candidate) {
        for (int i = 0; i < emoji.length; i++) {
            if (i != except && emoji[i].equals(candidate)) return true;
        }
        return false;
    }
}
