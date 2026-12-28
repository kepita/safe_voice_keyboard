package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;
import dev.notune.transcribe.SpeakPlaces.Key;
import dev.notune.transcribe.SpeakPlaces.Place;
import dev.notune.transcribe.SpeakPlaces.TopRight;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Speak screen: a grid of equal cells ({@link SpeakPlaces}: 6 × 6, or
 * 13 × 3 on a phone held sideways) with quick replies (or word suggestions, or
 * addresses in an e-mail field), favourite emoji, Speak, Read, paste, clipboard, undo, redo, Fix, Edit, punctuation, delete, a space bar
 * and send.
 */
@SuppressLint("ViewConstructor")
final class SpeakScreen extends FrameLayout {

    /** What the Speak key shows. */
    static final int IDLE = 0;
    static final int LISTENING = 1;
    static final int EDIT_LISTENING = 2;
    static final int WRITING = 3;
    static final int EDITING = 4;

    /** The first address key's place while no address of your own is set: it opens Settings. */
    private static final String SET_EMAIL = "{set_email}";
    /** What the favourite emoji keys type in e-mail mode. */
    private static final String[] EMAIL_KEYS = {"@", ".", ".com", ".fr"};
    private static final long EDITED_SHOWN_MS = 3200;
    private static final long FLASH_MS = 1800;

    /** The height of the replies' two rows (one, sideways), in pixels: what is asked there covers them. */
    final int topRowsHeight;

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Grid grid;

    /** Before {@link #place} says otherwise. */
    private static final Place NOWHERE = new Place(0, 0, 1, 1);
    private final Map<Key, View> keys = new EnumMap<>(Key.class);
    /** The quick reply keys and their replies; in e-mail mode, the addresses they show. */
    private final List<TextView> replyKeys = new ArrayList<>();
    private final String[] replies;
    private final List<String> addresses = new ArrayList<>();
    /** Mid-sentence, the reply keys (and a 6th without the language key) show suggestions. */
    private boolean suggesting;
    private final List<String> suggestions = new ArrayList<>();
    private final TextView sixthKey;
    /** Over the two top rows: "Don't suggest «word»?" */
    private final HideQuestion question;
    /** The favourite emoji keys and their emoji (in e-mail mode: @ . .com .fr). */
    private final List<TextView> emojiKeys = new ArrayList<>();
    private final String[] emoji;
    /** ? and ! (in e-mail mode: - and _). */
    private final KeyView questionKey;
    private final KeyView exclaimKey;

    private final KeyView sayKey;
    private final KeyView readKey;
    private final KeyView clipKey;
    private final KeyView editKey;
    private final KeyView deleteKey;
    private final KeyView nextKey;
    private final KeyView sendKey;
    /** Auto Fix, under Clipboard: shown while a language model is imported. */
    private final KeyView fixKey;
    private boolean fixOffered;
    /** The language key: the language on it ("FR"); a tap for the next one, held for another keyboard. */
    private final TextView languageKey;
    private boolean languageOffered;
    /** What is in the 6th reply's place (see {@link #placeTopRight}). */
    private TopRight topRight;
    /** The Read key's voice: the phone's text-to-speech, in the keys' language. */
    private final ReadAloud reader;
    private final Runnable resetReadKey = this::resetReadKey;

    /** In an e-mail address field: addresses, and @ . .com keys. */
    private boolean email;
    /** A freshly copied e-mail address, offered first there; null for none. */
    private String clipEmail;
    /** What the Speak key says in e-mail mode: Say the address, or the address check. */
    private CharSequence emailNote;

    private int state = IDLE;
    private CharSequence note;
    /** What is selected in the text, shortened: what is said next takes its place. Null for nothing. */
    private CharSequence replaces;
    private CharSequence editInstruction;
    private long editedUntil;
    /** True while the delete key is the Cancel key (a recording is running). */
    private boolean cancelFace;

    /** @param language the language on the language key: its own quick replies */
    SpeakScreen(Context ctx, BigKeysView.Host host, PanelHost around, KeyStyle style, String language) {
        super(ctx);
        this.host = host;
        this.around = around;
        this.style = style;
        float cell = style.cell;
        grid = new Grid(ctx, style.px(KeyStyle.GAP), SpeakPlaces.columns(style.sideways),
                SpeakPlaces.rows(style.sideways));
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // Five quick replies: the 6th's place holds the language key and Read.
        replies = BigKeysPrefs.replies(ctx, language);
        for (int i = 0; i < replies.length; i++) {
            int index = i;
            TextView key = style.textKey(replies[i], Tone.REPLY, cell * 0.34f, true);
            key.setOnClickListener(v -> tapReply(index));
            key.setOnLongClickListener(v -> suggesting && askToHide(index));
            add(key, SpeakPlaces.REPLIES[i]);
            replyKeys.add(key);
        }

        // The language key, in the 6th reply's place while you have more than one language.
        languageKey = new FitTextView(ctx, cell * 0.36f, 1);
        languageKey.setGravity(Gravity.CENTER);
        languageKey.setTypeface(Typeface.DEFAULT_BOLD);
        style.paint(languageKey, Tone.OTHER, KeyStyle.ROUND_TILE);
        languageKey.setClickable(true);
        languageKey.setFocusable(true);
        languageKey.setOnClickListener(v -> {
            around.keyUsed();
            host.switchLanguage();
        });
        languageKey.setOnLongClickListener(v -> {
            around.keyUsed();
            host.switchKeyboard();
            return true;
        });
        languageKey.setVisibility(GONE);
        add(languageKey, Key.LANGUAGE);

        fixKey = tool(R.drawable.ic_llm, R.string.big_fix, Key.FIX, () -> {
            around.stopRead();
            host.autoFix();
        });
        fixKey.setContentDescription(ctx.getString(R.string.ime_cleanup));
        fixKey.setVisibility(GONE);

        emoji = BigKeysPrefs.emoji(ctx);
        for (int i = 0; i < emoji.length; i++) {
            int index = i;
            TextView key = style.textKey(emoji[i], Tone.TYPE, cell * 0.46f, false);
            key.setOnClickListener(v -> tapEmoji(index));
            add(key, SpeakPlaces.EMOJI[i]);
            emojiKeys.add(key);
        }

        sayKey = new KeyView(ctx, style, cell * (style.sideways ? 0.36f : 0.26f));
        sayKey.setOnClickListener(v -> {
            around.keyUsed();
            around.stopRead();
            editedUntil = 0;
            host.speakKey();
        });
        add(sayKey, Key.SPEAK);

        tool(R.drawable.ic_paste, R.string.big_paste, Key.PASTE, host::paste);

        clipKey = style.toolKey(R.drawable.ic_clipboard_history, R.string.big_clipboard);
        clipKey.setOnClickListener(v -> around.openClipboard());
        add(clipKey, Key.CLIPBOARD);

        reader = new ReadAloud(ctx, locale(), host::ic, new ReadAloud.Listener() {
            @Override
            public void onReading(boolean on) {
                handler.removeCallbacks(resetReadKey);
                styleReadKey(on, on ? R.string.big_read_stop : R.string.big_read);
            }

            @Override
            public void onMessage(int text) {
                flashReadKey(text);
            }
        });
        readKey = tool(R.drawable.ic_read_aloud, R.string.big_read, Key.READ, reader::toggle);

        // Without the language key, mid-sentence: a 6th suggestion beside Read.
        sixthKey = style.textKey("", Tone.TYPE, cell * 0.30f, true);
        sixthKey.setVisibility(GONE);
        sixthKey.setOnClickListener(v -> {
            around.keyUsed();
            pickSuggestion(5);
        });
        sixthKey.setOnLongClickListener(v -> askToHide(5));
        add(sixthKey, Key.SIXTH);

        tool(R.drawable.ic_select_all, R.string.big_select_all, Key.SELECT_ALL, () -> {
            around.stopRead();
            host.selectAll();
        }).setContentDescription(ctx.getString(R.string.ime_select_all));
        tool(R.drawable.ic_undo, R.string.big_undo, Key.UNDO, () -> host.undoRedo(false));
        tool(R.drawable.ic_redo, R.string.big_redo, Key.REDO, () -> host.undoRedo(true));

        editKey = tool(R.drawable.ic_voice_edit, R.string.big_edit, Key.EDIT, () -> {
            around.stopRead();
            editedUntil = 0;
            host.voiceEditKey();
        });
        editKey.setVisibility(INVISIBLE);

        questionKey = markKey("?", Key.QUESTION);
        exclaimKey = markKey("!", Key.EXCLAIM);

        deleteKey = style.toolKey(R.drawable.ic_backspace, R.string.big_delete);
        around.bindDelete(deleteKey);
        add(deleteKey, Key.DELETE);

        nextKey = style.toolKey(R.drawable.ic_layout_cycle, 0);
        style.paint(nextKey, Tone.REPLY);
        nextKey.setOnClickListener(v -> around.nextLayout());
        // Held: every layout to pick from, and another keyboard.
        nextKey.setOnLongClickListener(v -> {
            around.openMenu();
            return true;
        });
        add(nextKey, Key.NEXT);

        TextView space = style.spaceKey();
        space.setOnLongClickListener(v -> {
            around.keyUsed();
            host.openSettings();
            return true;
        });
        space.setOnClickListener(v -> tapSpace());
        add(space, Key.SPACE);

        markKey(",", Key.COMMA);
        markKey(".", Key.DOT);

        sendKey = tool(R.drawable.ic_enter, R.string.big_send, Key.SEND, host::pressEnter);
        style.paint(sendKey, Tone.MAIN);
        placeTopRight();

        // Sideways, the replies are one row.
        topRowsHeight = Math.round(style.sideways ? cell : 2 * cell + KeyStyle.GAP * style.dp);
        question = new HideQuestion(ctx, host, style,
                style.sideways ? HideQuestion.Shape.ROW_OVER_KEYS : HideQuestion.Shape.TALL, () -> { });
        addView(question, new LayoutParams(LayoutParams.MATCH_PARENT, topRowsHeight, Gravity.TOP));
        refreshSpeak();
    }

    private Locale locale() {
        return getResources().getConfiguration().getLocales().get(0);
    }

    // --- Its keys ---------------------------------------------------------------------

    /** Adds a key; {@link #place} says where it goes. */
    private void add(View key, Key name) {
        keys.put(name, key);
        grid.addView(key, new Grid.Cell(NOWHERE));
    }

    /** Puts every key in its place, for what shows now. */
    private void place() {
        for (Map.Entry<Key, Place> p : SpeakPlaces.of(style.sideways, topRight, fixOffered).entrySet()) {
            grid.move(keys.get(p.getKey()), p.getValue());
        }
    }

    /** A key with an icon over its name. */
    private KeyView tool(int icon, int label, Key name, Runnable tap) {
        KeyView key = style.toolKey(icon, label);
        key.setOnClickListener(v -> {
            around.keyUsed();
            tap.run();
        });
        add(key, name);
        return key;
    }

    private KeyView markKey(String mark, Key name) {
        KeyView key = new KeyView(getContext(), style, style.cell * 0.5f);
        key.set(0, mark, null);
        key.label.setTypeface(Typeface.DEFAULT_BOLD);
        style.paint(key, Tone.TYPE);
        key.setOnClickListener(v -> {
            around.keyUsed();
            around.stopRead();
            if (email && "?".equals(mark)) host.type("-");
            else if (email && "!".equals(mark)) host.type("_");
            else host.punctuation(mark);
            if (email) around.refreshEmail();
        });
        if (".".equals(mark)) {
            // Held: ! ? ; : … ' " -.
            key.setContentDescription(getContext().getString(R.string.ime_dot));
            key.setCornerHint(getContext().getString(R.string.ime_dot_more));
            key.setOnLongClickListener(v -> {
                around.keyUsed();
                around.stopRead();
                host.punctuationMenu(v);
                return true;
            });
        }
        add(key, name);
        return key;
    }

    private void tapReply(int i) {
        around.keyUsed();
        around.stopRead();
        if (!email) {
            if (suggesting) pickSuggestion(i);
            else host.insertReply(replies[i]);
            return;
        }
        if (i >= addresses.size()) return;
        String address = addresses.get(i);
        if (SET_EMAIL.equals(address)) {
            host.openEmailSettings();
        } else if (address.equals(clipEmail)) {
            host.pasteClipEmail();
        } else {
            host.type(address);
            around.refreshEmail();
        }
    }

    private void tapEmoji(int i) {
        around.keyUsed();
        around.stopRead();
        if (!email) {
            host.typeEmoji(emoji[i]);
            return;
        }
        host.type(EMAIL_KEYS[i]);
        around.refreshEmail();
    }

    /** One space at most: none at the start or after a space. */
    private void tapSpace() {
        around.keyUsed();
        InputConnection ic = host.ic();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        if (before != null && before.length() > 0 && !Character.isWhitespace(before.charAt(0))) host.type(" ");
    }

    // --- The two top rows: replies, suggestions or addresses, the language, Read --------

    /** Reply key {@code i} as a quick reply again. */
    private void showReply(int i) {
        TextView key = replyKeys.get(i);
        SuggestionBar.nameHold(key, false);
        style.paint(key, Tone.REPLY, KeyStyle.ROUND_REPLY);
        key.setText(replies[i]);
        key.setContentDescription(replies[i]);
        key.setEnabled(true);
        key.setAlpha(1f);
    }

    /** See {@link BigKeysView#setSpeakSuggestions}. */
    void setSuggestions(List<String> words, List<Boolean> fixes) {
        if (email) return;
        if (question.isOpen() && !words.equals(suggestions)) question.close();
        boolean before = suggesting;
        // With a selection, no replies: a tap on one would take its place.
        suggesting = !words.isEmpty() || replaces != null;
        suggestions.clear();
        suggestions.addAll(words);
        if (!suggesting) {
            if (!before) return;
            for (int i = 0; i < replyKeys.size(); i++) showReply(i);
            placeTopRight();
            return;
        }
        List<TextView> keys = new ArrayList<>(replyKeys);
        keys.add(sixthKey);
        for (int i = 0; i < keys.size(); i++) {
            TextView key = keys.get(i);
            boolean has = i < words.size();
            SuggestionBar.put(key, words, fixes, i, style, KeyStyle.ROUND_REPLY);
            SuggestionBar.nameHold(key, has);
            key.setAlpha(has ? 1f : 0.4f);
        }
        placeTopRight();
    }

    private void pickSuggestion(int i) {
        if (i < suggestions.size()) host.pickSpeakSuggestion(suggestions.get(i));
    }

    /** A suggestion was held. */
    private boolean askToHide(int i) {
        if (i >= suggestions.size()) return false;
        question.ask(suggestions.get(i));
        return true;
    }

    /** See {@link BigKeysView#setEmailMode}; {@code clip} is a freshly copied address (null for none), shown as {@code clipLabel}. */
    void setEmailMode(boolean on, String clip, String clipLabel) {
        email = on;
        clipEmail = clip;
        suggesting = false;
        suggestions.clear();
        question.close();
        placeTopRight();
        if (on) loadAddresses();
        for (int i = 0; i < replyKeys.size(); i++) {
            if (on) showAddress(replyKeys.get(i), i < addresses.size() ? addresses.get(i) : null, clipLabel);
            else showReply(i);
        }
        for (int i = 0; i < emojiKeys.size(); i++) {
            emojiKeys.get(i).setText(on && i < EMAIL_KEYS.length ? EMAIL_KEYS[i] : emoji[i]);
        }
        questionKey.setLabel(on ? "-" : "?");
        exclaimKey.setLabel(on ? "_" : "!");
        // Nothing about an address left on the Speak key in another field.
        refreshSpeak();
    }

    private void loadAddresses() {
        addresses.clear();
        // No address of your own yet: the first key sets it (in Settings).
        if (EmailAddresses.load(getContext()).mine.isEmpty()) addresses.add(SET_EMAIL);
        for (String a : EmailAddresses.forKeys(getContext())) {
            if (addresses.size() < replyKeys.size()) addresses.add(a);
        }
        if (clipEmail == null) return;
        // A freshly copied address comes first.
        addresses.removeIf(a -> a.equalsIgnoreCase(clipEmail));
        addresses.add(0, clipEmail);
        while (addresses.size() > replyKeys.size()) addresses.remove(addresses.size() - 1);
    }

    /** One of the addresses on a reply key; null: none for it. */
    private void showAddress(TextView key, String address, String clipLabel) {
        if (SET_EMAIL.equals(address)) {
            key.setEnabled(true);
            key.setAlpha(1f);
            key.setText(getContext().getString(R.string.email_set_yours));
            key.setContentDescription(getContext().getString(R.string.email_set_yours));
            style.paint(key, Tone.OTHER, KeyStyle.ROUND_REPLY);
            return;
        }
        boolean mine = address != null && EmailAddresses.isMine(getContext(), address);
        key.setBackground(style.shape(mine ? Tone.MAIN : Tone.REPLY, KeyStyle.ROUND_REPLY));
        key.setTextColor(style.text(Tone.REPLY));
        key.setEnabled(address != null);
        key.setAlpha(address != null ? 1f : 0.35f);
        boolean copied = address != null && address.equals(clipEmail);
        key.setText(address == null ? "" : !copied ? twoSizes(address)
                : ClipOffer.MASK.equals(clipLabel) ? ClipOffer.MASK
                : TextUtils.concat("📋 ", twoSizes(address)));
        key.setContentDescription(address == null ? "" : address);
    }

    /** "jean.dupont" over a smaller "@gmail.com". */
    static CharSequence twoSizes(String address) {
        int at = address.indexOf('@');
        if (at < 0) return address;
        SpannableStringBuilder s = new SpannableStringBuilder(address.substring(0, at));
        s.append('\n');
        int start = s.length();
        s.append(address.substring(at));
        s.setSpan(new RelativeSizeSpan(0.78f), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** See {@link BigKeysView#setLanguageKey}. */
    void setLanguageKey(boolean offered, String label, String name, boolean enabled) {
        languageOffered = offered;
        placeTopRight();
        languageKey.setText(label);
        languageKey.setContentDescription(getContext().getString(R.string.big_language_key, name)
                + " " + getContext().getString(R.string.ime_model_hold_desc));
        languageKey.setEnabled(enabled);
        languageKey.setAlpha(enabled ? 1f : 0.5f);
    }

    /**
     * The 6th reply's place: the language key and Read side by side (more
     * than one language), a 6th suggestion and Read (mid-sentence), or Read
     * across both cells.
     */
    private void placeTopRight() {
        TopRight now = languageOffered ? TopRight.LANGUAGE_AND_READ
                : suggesting ? TopRight.SUGGESTION_AND_READ : TopRight.READ;
        if (now == topRight) return;
        topRight = now;
        sixthKey.setVisibility(now == TopRight.SUGGESTION_AND_READ ? VISIBLE : GONE);
        languageKey.setVisibility(now == TopRight.LANGUAGE_AND_READ ? VISIBLE : GONE);
        place();
    }

    // --- The Speak key ----------------------------------------------------------------

    boolean isIdle() {
        return state == IDLE;
    }

    /** See {@link BigKeysView#setSpeak}. */
    void setSpeak(int state, CharSequence note) {
        this.state = state;
        this.note = note;
        refreshSpeak();
    }

    void setSpeakEnabled(boolean enabled) {
        sayKey.setEnabled(enabled);
        sayKey.setAlpha(enabled || !isIdle() ? 1f : 0.6f);
    }

    /** What is selected in the text, shortened, or null: the Speak key says that it will be replaced. */
    void setReplaces(CharSequence text) {
        if (TextUtils.equals(text, replaces)) return;
        replaces = text;
        refreshSpeak();
    }

    /** The instruction being applied, shown while the voice edit runs. */
    void setEditInstruction(CharSequence instruction) {
        editInstruction = instruction;
        refreshSpeak();
    }

    /** "✔ Edited «…»" on the Speak key for a few seconds. */
    void showEdited(CharSequence instruction) {
        editInstruction = instruction;
        editedUntil = SystemClock.uptimeMillis() + EDITED_SHOWN_MS;
        refreshSpeak();
        handler.postDelayed(this::refreshSpeak, EDITED_SHOWN_MS + 50);
    }

    /** In an e-mail address field: what the Speak key says while nothing else does. */
    void setEmailNote(CharSequence text) {
        emailNote = text;
        if (getVisibility() == VISIBLE) refreshSpeak();
    }

    /** The mic level (0..1) while recording: a glow on the Speak key. */
    void setMicLevel(float level) {
        if (listening()) sayKey.setLevel(level);
    }

    private boolean listening() {
        return state == LISTENING || state == EDIT_LISTENING;
    }

    private void refreshSpeak() {
        int icon = 0;
        int label;
        CharSequence under;
        switch (state) {
            case LISTENING:
                icon = R.drawable.ic_stop;
                label = note == null ? R.string.big_listening : R.string.big_no_sound;
                under = note != null ? note : getContext().getString(R.string.big_tap_to_stop);
                break;
            case EDIT_LISTENING:
                icon = R.drawable.ic_stop;
                label = note == null ? R.string.big_edit_listening : R.string.big_no_sound;
                under = note != null ? note : getContext().getString(R.string.big_edit_then_tap);
                break;
            case WRITING:
                label = R.string.big_writing;
                under = null;
                break;
            case EDITING:
                label = R.string.big_editing;
                under = quoted(editInstruction);
                break;
            default:
                if (editedUntil > SystemClock.uptimeMillis()) {
                    label = R.string.big_edited;
                    under = quoted(editInstruction);
                } else {
                    icon = R.drawable.ic_mic;
                    label = R.string.big_speak;
                    under = note != null ? note : email ? emailNote : replaces == null ? null
                            : getContext().getString(R.string.big_speak_replaces, replaces);
                }
                break;
        }
        Tone tone = listening() ? Tone.ALERT : Tone.MAIN;
        sayKey.setBackground(style.shape(tone, KeyStyle.ROUND_SPEAK));
        sayKey.setColors(style.text(tone));
        String name = getContext().getString(label);
        sayKey.set(icon, name, under);
        sayKey.setBusy(state == WRITING || state == EDITING);
        sayKey.setContentDescription(under == null ? name : name + ". " + under);
        sayKey.setLevel(listening() ? Math.max(0f, sayKey.level()) : -1f);
    }

    private CharSequence quoted(CharSequence text) {
        if (text == null || text.length() == 0) return null;
        return getContext().getString(R.string.ime_voice_edit_quoted, text);
    }

    // --- Edit, Fix, delete, the corner key and send --------------------------------------

    /** The Edit key: shown with a language model; on while it listens. */
    void setEditKey(boolean available, boolean listening, boolean enabled) {
        editKey.setVisibility(available ? VISIBLE : INVISIBLE);
        editKey.setSelected(listening);
        style.paint(editKey, listening ? Tone.ALERT : Tone.TOOL);
        editKey.setEnabled(enabled);
        editKey.setAlpha(enabled ? 1f : 0.4f);
    }

    /** See {@link BigKeysView#setFixKey}. */
    void setFixKey(boolean available, boolean busy, boolean enabled) {
        if (fixOffered != available) {
            fixOffered = available;
            fixKey.setVisibility(available ? VISIBLE : GONE);
            place();
        }
        fixKey.setBusy(busy);
        fixKey.setEnabled(enabled);
        fixKey.setAlpha(enabled || busy ? 1f : 0.4f);
    }

    /** See {@link BigKeysView#setRecording}. */
    // Removing DeleteHold's touch listener; the click listener serves every activation.
    @SuppressLint("ClickableViewAccessibility")
    void setRecording(boolean recording) {
        if (recording == cancelFace) return;
        cancelFace = recording;
        if (!recording) {
            deleteKey.set(R.drawable.ic_backspace, getContext().getString(R.string.big_delete), null);
            style.paint(deleteKey, Tone.TOOL);
            around.bindDelete(deleteKey);
            return;
        }
        deleteKey.setOnTouchListener(null);
        deleteKey.setPressed(false);
        deleteKey.set(R.drawable.ic_close, getContext().getString(R.string.big_cancel_recording), null);
        style.paint(deleteKey, Tone.REMOVE);
        deleteKey.setContentDescription(getContext().getString(R.string.ime_cancel_recording));
        deleteKey.setOnClickListener(v -> {
            around.keyUsed();
            host.cancelRecording();
        });
    }

    /** The corner key's name: where it goes next. */
    void setNextLabel(String label) {
        nextKey.setLabel(label);
        nextKey.setContentDescription(cornerDescription(getContext(), label));
    }

    /** TalkBack, for a corner key that goes to {@code label}. */
    static String cornerDescription(Context ctx, String label) {
        return ctx.getString(R.string.big_next_layout, label) + ". " + ctx.getString(R.string.layout_hold_desc);
    }

    /** See {@link BigKeysView#setEnterLabel}. */
    void setEnterLabel(int label) {
        sendKey.setLabel(getContext().getString(label));
    }

    // --- Read aloud: the phone's own voice (TextToSpeech), word by word -------------------

    void stopRead() {
        reader.stop();
    }

    /** The Read key's name back after a short message ("Nothing to read"). */
    private void resetReadKey() {
        if (!reader.isReading()) styleReadKey(false, R.string.big_read);
    }

    private void flashReadKey(int text) {
        styleReadKey(false, text);
        handler.removeCallbacks(resetReadKey);
        handler.postDelayed(resetReadKey, FLASH_MS);
    }

    private void styleReadKey(boolean on, int label) {
        style.paint(readKey, on ? Tone.OTHER : Tone.TOOL);
        readKey.set(on ? R.drawable.ic_stop : R.drawable.ic_read_aloud, getContext().getString(label), null);
    }

    // --- Shown and hidden ---------------------------------------------------------------

    void show(boolean on) {
        setVisibility(on ? VISIBLE : GONE);
        if (!on) question.close();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        reader.shutdown();
        handler.removeCallbacksAndMessages(null);
    }

    /** Equal columns and rows ({@link SpeakPlaces}); each key covers one or more cells. */
    private static final class Grid extends ViewGroup {
        private final int gap;
        private final int columns;
        private final int rows;

        Grid(Context c, int gap, int columns, int rows) {
            super(c);
            this.gap = gap;
            this.columns = columns;
            this.rows = rows;
        }

        /** Moves a key to another place or size. */
        void move(View v, Place to) {
            Cell c = (Cell) v.getLayoutParams();
            if (c.at.col == to.col && c.at.row == to.row && c.at.cols == to.cols && c.at.rows == to.rows) return;
            v.setLayoutParams(new Cell(to));
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            int h = MeasureSpec.getSize(heightSpec);
            float cw = (w - (columns - 1f) * gap) / columns;
            float ch = (h - (rows - 1f) * gap) / rows;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                Place c = ((Cell) v.getLayoutParams()).at;
                v.measure(MeasureSpec.makeMeasureSpec(Math.round(cw * c.cols + gap * (c.cols - 1)), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.round(ch * c.rows + gap * (c.rows - 1)), MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            float cw = (r - l - (columns - 1f) * gap) / columns;
            float ch = (b - t - (rows - 1f) * gap) / rows;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                Place c = ((Cell) v.getLayoutParams()).at;
                float col = rtl ? columns - c.col - c.cols : c.col;
                int x = Math.round(col * (cw + gap));
                int y = Math.round(c.row * (ch + gap));
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
        }

        private static final class Cell extends ViewGroup.LayoutParams {
            final Place at;

            Cell(Place at) {
                super(MATCH_PARENT, MATCH_PARENT);
                this.at = at;
            }
        }
    }
}
