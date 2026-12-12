package dev.notune.transcribe;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.content.res.AppCompatResources;

import com.google.android.material.color.MaterialColors;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Big keys: the keyboard for big fingers and shaky hands. A speak screen on
 * a 6 × 6 grid of equal cells (quick replies, favourite emoji, speak, read
 * aloud, paste, clipboard, undo, redo, voice edit, punctuation, delete, a
 * space bar and send), and tall letters, numbers and symbols where a key
 * types when the finger lifts. One key, always in the bottom-left corner,
 * goes round the four layouts.
 *
 * The keyboard service does the typing, recording and editing (through
 * {@link Host}) and tells this view what to show. Nothing typed or read here
 * is stored, apart from the copies the clipboard list already keeps.
 */
@SuppressLint("ViewConstructor")
final class BigKeysView extends FrameLayout {

    /** What the keyboard service does for these keys. */
    interface Host {
        InputConnection ic();
        /** Types a character, a word or an emoji, counted as a key edit. */
        void type(String text);
        void deleteBackward();
        void pressEnter();
        void undoRedo(boolean redo);
        void paste();
        void insertClip(String text);
        /** , . ? ! with the usual spacing (and the French space before ? !). */
        void punctuation(String mark);
        void speakKey();
        void voiceEditKey();
        void switchModel();
        void switchLayout(int mode);
        /** The clipboard list opened or closed (for the metrics). */
        void clipboardShown(boolean shown);
        /** A key was touched: closes what the keyboard had open. */
        void anyKey();
        /** The space bar was held: the app's settings. */
        void openSettings();
        /** EN / MULTI held (or the corner key, without it): the other keyboard. */
        void switchKeyboard();
    }

    static final int SPEAK_IDLE = 0;
    static final int SPEAK_LISTENING = 1;
    static final int SPEAK_EDIT_LISTENING = 2;
    static final int SPEAK_WRITING = 3;
    static final int SPEAK_EDITING = 4;

    private static final int VOICE = RustInputMethodService.LAYOUT_VOICE;
    private static final int LETTERS = RustInputMethodService.LAYOUT_LETTERS;
    private static final int NUMBERS = RustInputMethodService.LAYOUT_NUMBERS;
    private static final int SYMBOLS = RustInputMethodService.LAYOUT_SYMBOLS;

    private static final String K_SHIFT = "{shift}";
    private static final String K_BACK = "{back}";
    private static final String K_SPACE = "{space}";
    private static final String K_ENTER = "{enter}";
    private static final String K_NEXT = "{next}";
    /** The symbols' other page. */
    private static final String K_PAGE = "{page}";

    private static final String[][] AZERTY = {
            {"a", "z", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"q", "s", "d", "f", "g", "h", "j", "k", "l", "m"},
            {K_SHIFT + "@1.5", "w", "x", "c", "v", "b", "n", "'", K_BACK + "@1.5"},
            {K_NEXT + "@1.7", ",", K_SPACE + "@5", ".", K_ENTER + "@1.7"},
    };
    private static final String[][] QWERTY = {
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"a", "s", "d", "f", "g", "h", "j", "k", "l", "'"},
            {K_SHIFT + "@1.5", "z", "x", "c", "v", "b", "n", "m", K_BACK + "@1.5"},
            {K_NEXT + "@1.7", ",", K_SPACE + "@5", ".", K_ENTER + "@1.7"},
    };
    private static final String[][] NUMBER_ROWS = {
            {"1", "2", "3", K_BACK},
            {"4", "5", "6", K_SPACE},
            {"7", "8", "9", K_ENTER},
            {K_NEXT, ",", "0", "."},
    };
    /** The symbols, on two pages: the everyday ones first. */
    private static final String[][] SYMBOL_ROWS = {
            {"@", "#", "€", "$", "%", "&", "*"},
            {"-", "+", "=", "/", ":", ";", "_"},
            {"(", ")", "\"", "'", "!", "?", K_BACK},
            {K_NEXT + "@1.5", K_PAGE + "@1.2", ",", ".", K_SPACE + "@2", K_ENTER + "@1.3"},
    };
    private static final String[][] SYMBOL_ROWS_2 = {
            {"[", "]", "{", "}", "<", ">", "\\"},
            {"|", "~", "^", "`", "£", "¥", "§"},
            {"°", "…", "«", "»", "¿", "¡", K_BACK},
            {K_NEXT + "@1.5", K_PAGE + "@1.2", "×", "÷", K_SPACE + "@2", K_ENTER + "@1.3"},
    };

    /** "key@width": a width only when a number follows the @, so the @ key itself survives. */
    private static final Pattern KEY_WIDTH = Pattern.compile("^(.+)@([\\d.]+)$");
    /** The last word, with the spaces around it. */
    private static final Pattern LAST_WORD = Pattern.compile("\\s*\\S+\\s*$");

    private static final long WORD_DELETE_MS = 500;
    private static final long CLEAR_ALL_MS = 1500;
    private static final long ACCENT_MS = 700;
    private static final long EDITED_SHOWN_MS = 3200;
    private static final long FLASH_MS = 1800;
    private static final long REPEAT_DELAY_MS = 400;
    private static final long REPEAT_MS = 60;
    /** Holding the space bar this long opens the settings. */
    private static final long SETTINGS_HOLD_MS = 800;

    private final Host host;
    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean readAloud;
    private final boolean liftToType;
    private final String[][] letterRows;
    /** The language of these keys: English with the EN voice model, the MULTI language otherwise. */
    private final Locale locale;

    private final Grid grid;
    private final Board board;
    private final LinearLayout clipPanel;
    private final LinearLayout clipList;
    private final TextView clipEmpty;
    private final LinearLayout toast;
    private final TextView toastText;
    private Runnable toastAction;

    private final KeyView sayKey;
    private final KeyView readKey;
    private final KeyView pasteKey;
    private final KeyView clipKey;
    private final KeyView editKey;
    private final KeyView deleteKey;
    private final KeyView nextKey;
    private final KeyView sendKey;
    private final LinearLayout modelKey;
    private final TextView modelEnglish;
    private final TextView modelMulti;
    private final TextView lastReply;

    private int layout = VOICE;
    /** The symbols page shown: 0 (everyday) or 1 (more). */
    private int symbolPage;
    private int speakState = SPEAK_IDLE;
    private CharSequence speakNote;
    private CharSequence editInstruction;
    private long editedUntil;
    private boolean modelOffered;

    /**
     * @param ctx     a context in the keys' language (see {@link BigKeysPrefs#locale})
     * @param english the EN voice model is in use: its own quick replies
     * @param height  the whole keyboard's height in pixels (Normal or
     *                Large): every layout has the same.
     */
    BigKeysView(Context ctx, Host host, boolean english, int height) {
        super(ctx);
        this.host = host;
        locale = getResources().getConfiguration().getLocales().get(0);
        dp = getResources().getDisplayMetrics().density;
        readAloud = BigKeysPrefs.readAloud(ctx);
        liftToType = BigKeysPrefs.liftToType(ctx);
        letterRows = BigKeysPrefs.isQwerty(ctx) ? QWERTY : AZERTY;
        setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));

        // --- The speak screen -----------------------------------------------
        grid = new Grid(ctx, Math.round(6 * dp));
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        float cell = (height - 5 * 6 * dp) / 6f;

        String[] replies = BigKeysPrefs.replies(ctx, english);
        TextView last = null;
        for (int i = 0; i < replies.length; i++) {
            String reply = replies[i];
            TextView key = textKey(reply, colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                    colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), cell * 0.34f, true);
            key.setOnClickListener(v -> insertWord(reply));
            grid.add(key, (i % 3) * 2, i / 3, 2, 1);
            last = key;
        }
        lastReply = last;

        // EN / MULTI, in the 6th reply's place while both voice models are installed.
        modelKey = new LinearLayout(ctx);
        modelKey.setOrientation(LinearLayout.HORIZONTAL);
        modelKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest), 16));
        int inset = Math.round(5 * dp);
        modelKey.setPadding(inset, inset, inset, inset);
        modelEnglish = modelHalf(R.string.ime_model_english_short, cell);
        modelMulti = modelHalf(R.string.ime_model_international_short, cell);
        modelKey.addView(modelEnglish, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout.LayoutParams multiParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.4f);
        multiParams.setMarginStart(inset);
        modelKey.addView(modelMulti, multiParams);
        modelKey.setClickable(true);
        modelKey.setFocusable(true);
        modelKey.setOnClickListener(v -> {
            closeExtras();
            host.switchModel();
        });
        modelKey.setOnLongClickListener(v -> {
            closeExtras();
            host.switchKeyboard();
            return true;
        });
        modelKey.setVisibility(GONE);
        grid.add(modelKey, 4, 1, 2, 1);

        String[] emoji = BigKeysPrefs.emoji(ctx);
        for (int i = 0; i < emoji.length; i++) {
            String e = emoji[i];
            TextView key = textKey(e, colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                    colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.46f, false);
            key.setOnClickListener(v -> insertWord(e));
            grid.add(key, i % 2, 2 + i / 2, 1, 1);
        }

        sayKey = new KeyView(ctx, cell * 0.26f);
        sayKey.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            editedUntil = 0;
            host.speakKey();
        });
        grid.add(sayKey, 2, 2, readAloud ? 2 : 3, 2);

        pasteKey = toolKey(R.drawable.ic_paste, R.string.big_paste, cell);
        pasteKey.setOnClickListener(v -> {
            closeExtras();
            host.paste();
        });
        grid.add(pasteKey, readAloud ? 4 : 5, 2, 1, 1);

        clipKey = toolKey(R.drawable.ic_clipboard_history, R.string.big_clipboard, cell);
        clipKey.setOnClickListener(v -> showClipboard(true));
        grid.add(clipKey, readAloud ? 4 : 5, 3, 1, 1);

        readKey = toolKey(R.drawable.ic_read_aloud, R.string.big_read, cell);
        readKey.setOnClickListener(v -> read());
        readKey.setVisibility(readAloud ? VISIBLE : GONE);
        grid.add(readKey, 5, 2, 1, 2);

        KeyView undo = toolKey(R.drawable.ic_undo, R.string.big_undo, cell);
        undo.setOnClickListener(v -> {
            closeExtras();
            host.undoRedo(false);
        });
        grid.add(undo, 0, 4, 1, 1);
        KeyView redo = toolKey(R.drawable.ic_redo, R.string.big_redo, cell);
        redo.setOnClickListener(v -> {
            closeExtras();
            host.undoRedo(true);
        });
        grid.add(redo, 1, 4, 1, 1);

        editKey = toolKey(R.drawable.ic_voice_edit, R.string.big_edit, cell);
        editKey.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            editedUntil = 0;
            host.voiceEditKey();
        });
        grid.add(editKey, 2, 4, 1, 1);

        grid.add(markKey("?", cell), 3, 4, 1, 1);
        grid.add(markKey("!", cell), 4, 4, 1, 1);

        deleteKey = toolKey(R.drawable.ic_backspace, R.string.big_delete, cell);
        bindDeleteKey(deleteKey);
        grid.add(deleteKey, 5, 4, 1, 1);

        nextKey = toolKey(R.drawable.ic_layout_cycle, 0, cell);
        nextKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSecondaryContainer), 14));
        nextKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer));
        nextKey.setOnClickListener(v -> nextLayout());
        // Without the EN / MULTI key (one voice model), the corner key held
        // leaves for the other keyboard.
        nextKey.setOnLongClickListener(v -> {
            if (modelOffered) return false;
            closeExtras();
            host.switchKeyboard();
            return true;
        });
        grid.add(nextKey, 0, 5, 1, 1);

        TextView space = textKey(getResources().getString(R.string.big_space),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant), cell * 0.28f, false);
        space.setContentDescription(getResources().getString(R.string.big_space_desc));
        space.setOnLongClickListener(v -> {
            closeExtras();
            host.openSettings();
            return true;
        });
        space.setOnClickListener(v -> {
            closeExtras();
            InputConnection ic = host.ic();
            if (ic == null) return;
            // One space at most: none at the start or after a space.
            CharSequence before = ic.getTextBeforeCursor(1, 0);
            if (before != null && before.length() > 0 && !Character.isWhitespace(before.charAt(0))) {
                host.type(" ");
            }
        });
        grid.add(space, 1, 5, 2, 1);

        grid.add(markKey(",", cell), 3, 5, 1, 1);
        grid.add(markKey(".", cell), 4, 5, 1, 1);

        sendKey = toolKey(R.drawable.ic_enter, R.string.big_send, cell);
        sendKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorPrimaryContainer), 14));
        sendKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer));
        sendKey.setOnClickListener(v -> {
            closeExtras();
            host.pressEnter();
        });
        grid.add(sendKey, 5, 5, 1, 1);

        // --- Letters, numbers and symbols -------------------------------------
        board = new Board(ctx);
        board.setVisibility(GONE);
        addView(board, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- The clipboard list, over the speak screen -----------------------
        clipPanel = new LinearLayout(ctx);
        clipPanel.setOrientation(LinearLayout.VERTICAL);
        clipPanel.setBackgroundColor(colorAttr(com.google.android.material.R.attr.colorSurface));
        clipPanel.setClickable(true);
        clipPanel.setVisibility(GONE);
        TextView title = new TextView(ctx);
        title.setText(R.string.big_clip_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
        title.setPadding(Math.round(4 * dp), 0, 0, Math.round(6 * dp));
        clipPanel.addView(title);
        ScrollView scroll = new ScrollView(ctx);
        clipList = new LinearLayout(ctx);
        clipList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(clipList);
        clipPanel.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        clipEmpty = new TextView(ctx);
        clipEmpty.setText(R.string.big_clip_empty);
        clipEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        clipEmpty.setGravity(Gravity.CENTER);
        clipEmpty.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
        clipPanel.addView(clipEmpty, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView back = textKey(getResources().getString(R.string.big_clip_back),
                colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), cell * 0.32f, false);
        back.setOnClickListener(v -> showClipboard(false));
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(cell));
        backParams.topMargin = Math.round(6 * dp);
        clipPanel.addView(back, backParams);
        addView(clipPanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- "Message cleared · Undo", until the next key --------------------
        toast = new LinearLayout(ctx);
        toast.setOrientation(LinearLayout.HORIZONTAL);
        toast.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable toastBg = new GradientDrawable();
        toastBg.setCornerRadius(14 * dp);
        toastBg.setColor(colorAttr(com.google.android.material.R.attr.colorOnSurface));
        toast.setBackground(toastBg);
        toast.setElevation(6 * dp);
        int tp = Math.round(12 * dp);
        toast.setPadding(tp + Math.round(4 * dp), tp / 2, tp / 2, tp / 2);
        toastText = new TextView(ctx);
        toastText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        toastText.setTextColor(colorAttr(com.google.android.material.R.attr.colorSurface));
        toast.addView(toastText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView toastButton = textKey(getResources().getString(R.string.big_cleared_undo),
                colorAttr(com.google.android.material.R.attr.colorPrimaryContainer),
                colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer), 18 * dp, false);
        toastButton.setPadding(tp, 0, tp, 0);
        toastButton.setOnClickListener(v -> {
            Runnable action = toastAction;
            hideToast();
            if (action != null) action.run();
        });
        toast.addView(toastButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Math.round(Math.min(cell, 64 * dp))));
        toast.setVisibility(GONE);
        toast.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        LayoutParams toastParams = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        addView(toast, toastParams);

        refreshSpeak();
        updateNextLabel();
    }

    // --- What the service shows ----------------------------------------------

    /** Shows a layout: the speak screen or one of the boards. */
    void show(int mode) {
        if (mode != LETTERS && mode != NUMBERS && mode != SYMBOLS) mode = VOICE;
        if (mode != VOICE) {
            showClipboard(false);
            stopRead();
        }
        layout = mode;
        grid.setVisibility(mode == VOICE ? VISIBLE : GONE);
        board.setVisibility(mode == VOICE ? GONE : VISIBLE);
        symbolPage = 0;
        if (mode != VOICE) board.setRows(mode == LETTERS ? letterRows : mode == NUMBERS ? NUMBER_ROWS : SYMBOL_ROWS);
        updateNextLabel();
    }

    /** The speak key's state, and a line under it (a status, an error). */
    void setSpeak(int state, CharSequence note) {
        speakState = state;
        speakNote = note;
        refreshSpeak();
    }

    void setSpeakEnabled(boolean enabled) {
        sayKey.setEnabled(enabled);
        sayKey.setAlpha(enabled || speakState != SPEAK_IDLE ? 1f : 0.6f);
    }

    /** The instruction being applied, shown while the voice edit runs. */
    void setEditInstruction(CharSequence instruction) {
        editInstruction = instruction;
        refreshSpeak();
    }

    /** "✔ Edited «…»" on the speak key for a few seconds. */
    void showEdited(CharSequence instruction) {
        editInstruction = instruction;
        editedUntil = SystemClock.uptimeMillis() + EDITED_SHOWN_MS;
        refreshSpeak();
        handler.postDelayed(this::refreshSpeak, EDITED_SHOWN_MS + 50);
    }

    /** The Edit key: shown with a language model; on while it listens. */
    void setEditKey(boolean available, boolean listening, boolean enabled) {
        editKey.setVisibility(available ? VISIBLE : INVISIBLE);
        editKey.setSelected(listening);
        editKey.setBackground(keyBackground(listening
                ? colorAttr(androidx.appcompat.R.attr.colorError)
                : colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 14));
        editKey.setColors(listening ? colorAttr(com.google.android.material.R.attr.colorOnError)
                : colorAttr(com.google.android.material.R.attr.colorOnSurface));
        editKey.setEnabled(enabled);
        editKey.setAlpha(enabled ? 1f : 0.4f);
    }

    /** EN / MULTI in the 6th reply's place while both voice models are installed. */
    void setModel(boolean offered, boolean english, boolean enabled) {
        boolean changed = modelOffered != offered;
        modelOffered = offered;
        if (changed) updateNextLabel();
        modelKey.setVisibility(offered ? VISIBLE : GONE);
        if (lastReply != null) lastReply.setVisibility(offered ? GONE : VISIBLE);
        styleModelHalf(modelEnglish, english);
        styleModelHalf(modelMulti, !english);
        modelKey.setContentDescription(getResources().getString(english
                ? R.string.big_model_english : R.string.big_model_multi)
                + " " + getResources().getString(R.string.ime_model_hold_desc));
        modelKey.setEnabled(enabled);
        modelKey.setAlpha(enabled ? 1f : 0.5f);
    }

    /** The send key's name: the editor's action (Send, Search, Go, Next) or Enter. */
    void setEnterLabel(int label) {
        sendKey.setLabel(getResources().getString(label));
        board.invalidate();
    }

    boolean isClipboardShown() {
        return clipPanel.getVisibility() == VISIBLE;
    }

    /** The keyboard went away: stop reading, close the lists. */
    void onHidden() {
        stopRead();
        showClipboard(false);
        hideToast();
        board.cancel();
    }

    /** Refreshes the clipboard list if it is open (a new copy). */
    void clipboardChanged() {
        if (isClipboardShown()) fillClipboard();
    }

    boolean modelOffered() {
        return modelOffered;
    }

    // --- The speak screen's keys ---------------------------------------------

    private void refreshSpeak() {
        boolean edited = editedUntil > SystemClock.uptimeMillis() && speakState == SPEAK_IDLE;
        int bg;
        int fg;
        int icon = 0;
        boolean busy = false;
        CharSequence label;
        CharSequence note;
        switch (edited ? -1 : speakState) {
            case SPEAK_LISTENING:
                bg = colorAttr(androidx.appcompat.R.attr.colorError);
                fg = colorAttr(com.google.android.material.R.attr.colorOnError);
                icon = R.drawable.ic_stop;
                label = getResources().getString(R.string.big_listening);
                note = getResources().getString(R.string.big_tap_to_stop);
                break;
            case SPEAK_EDIT_LISTENING:
                bg = colorAttr(androidx.appcompat.R.attr.colorError);
                fg = colorAttr(com.google.android.material.R.attr.colorOnError);
                label = getResources().getString(R.string.big_edit_listening);
                note = getResources().getString(R.string.big_edit_then_tap);
                break;
            case SPEAK_WRITING:
                bg = colorAttr(com.google.android.material.R.attr.colorPrimaryContainer);
                fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                busy = true;
                label = getResources().getString(R.string.big_writing);
                note = null;
                break;
            case SPEAK_EDITING:
                bg = colorAttr(com.google.android.material.R.attr.colorPrimaryContainer);
                fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                busy = true;
                label = getResources().getString(R.string.big_editing);
                note = quoted(editInstruction);
                break;
            case -1:
                bg = colorAttr(com.google.android.material.R.attr.colorPrimaryContainer);
                fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                label = getResources().getString(R.string.big_edited);
                note = quoted(editInstruction);
                break;
            default:
                bg = colorAttr(com.google.android.material.R.attr.colorPrimaryContainer);
                fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                icon = R.drawable.ic_mic;
                label = getResources().getString(R.string.big_speak);
                note = speakNote;
                break;
        }
        sayKey.setBackground(keyBackground(bg, 18));
        sayKey.setColors(fg);
        sayKey.set(icon, label, note);
        sayKey.setBusy(busy);
        sayKey.setContentDescription(note == null ? label : label + ". " + note);
    }

    private CharSequence quoted(CharSequence text) {
        if (text == null || text.length() == 0) return null;
        return getResources().getString(R.string.ime_voice_edit_quoted, text);
    }

    /** A quick reply, an emoji or a clip: after a space, unless it starts the text. */
    private void insertWord(String word) {
        closeExtras();
        stopRead();
        InputConnection ic = host.ic();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        boolean spaced = before == null || before.length() == 0 || Character.isWhitespace(before.charAt(0));
        host.type(spaced ? word : " " + word);
    }

    private KeyView markKey(String mark, float cell) {
        KeyView key = new KeyView(getContext(), cell * 0.5f);
        key.set(0, mark, null);
        key.label.setTypeface(Typeface.DEFAULT_BOLD);
        key.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest), 14));
        key.setColors(colorAttr(com.google.android.material.R.attr.colorOnSurface));
        key.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            host.punctuation(mark);
        });
        return key;
    }

    private void nextLayout() {
        closeExtras();
        host.switchLayout(nextOf(layout));
    }

    private static int nextOf(int mode) {
        if (mode == VOICE) return LETTERS;
        if (mode == LETTERS) return NUMBERS;
        if (mode == NUMBERS) return SYMBOLS;
        return VOICE;
    }

    /** The corner key says where it goes next: ABC, 123, @#€ or Speak. */
    private String nextLabel() {
        switch (nextOf(layout)) {
            case LETTERS: return getResources().getString(R.string.ime_layout_letters_short);
            case NUMBERS: return getResources().getString(R.string.ime_layout_numbers_short);
            case SYMBOLS: return getResources().getString(R.string.big_layout_symbols_short);
            default: return getResources().getString(R.string.big_speak);
        }
    }

    private void updateNextLabel() {
        nextKey.setLabel(nextLabel());
        String description = getResources().getString(R.string.big_next_layout, nextLabel());
        nextKey.setContentDescription(modelOffered ? description
                : description + ". " + getResources().getString(R.string.ime_model_hold_desc));
        board.invalidate();
    }

    /** Closes the toast and the clipboard list: a key was used. */
    private void closeExtras() {
        hideToast();
        showClipboard(false);
        host.anyKey();
    }

    // --- Delete: tap a letter, hold the last word, keep holding everything ----

    @SuppressLint("ClickableViewAccessibility")
    private void bindDeleteKey(KeyView key) {
        key.setContentDescription(getResources().getString(R.string.big_delete_desc));
        final int[] fired = {0};
        final ValueAnimator[] progress = {null};
        Runnable word = () -> {
            fired[0] = 1;
            deleteLastWord();
        };
        Runnable all = () -> {
            fired[0] = 2;
            key.setProgress(0f);
            clearAll();
        };
        key.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    closeExtras();
                    stopRead();
                    fired[0] = 0;
                    key.setPressed(true);
                    handler.postDelayed(word, WORD_DELETE_MS);
                    handler.postDelayed(all, CLEAR_ALL_MS);
                    ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
                    a.setDuration(CLEAR_ALL_MS);
                    a.addUpdateListener(an -> {
                        if (fired[0] < 2) key.setProgress((float) an.getAnimatedValue());
                    });
                    a.start();
                    progress[0] = a;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(word);
                    handler.removeCallbacks(all);
                    if (progress[0] != null) progress[0].cancel();
                    key.setProgress(0f);
                    key.setPressed(false);
                    if (fired[0] == 0 && e.getActionMasked() == MotionEvent.ACTION_UP) host.deleteBackward();
                    return true;
                default:
                    return true;
            }
        });
        // TalkBack and Switch Access click without touch events.
        key.setOnClickListener(v -> host.deleteBackward());
    }

    private void deleteLastWord() {
        InputConnection ic = host.ic();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            host.deleteBackward();
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(200, 0);
        if (before == null || before.length() == 0) return;
        Matcher m = LAST_WORD.matcher(before);
        if (m.find()) ic.deleteSurroundingText(before.length() - m.start(), 0);
    }

    /** Empties the field; the toast's Undo puts the text back. */
    private void clearAll() {
        InputConnection ic = host.ic();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(100000, 0);
        CharSequence selected = ic.getSelectedText(0);
        CharSequence after = ic.getTextAfterCursor(100000, 0);
        String saved = (before == null ? "" : before.toString())
                + (selected == null ? "" : selected.toString())
                + (after == null ? "" : after.toString());
        if (saved.isEmpty()) return;
        ic.beginBatchEdit();
        if (selected != null && selected.length() > 0) ic.commitText("", 1);
        ic.deleteSurroundingText(before == null ? 0 : before.length(), after == null ? 0 : after.length());
        ic.endBatchEdit();
        showToast(getResources().getString(R.string.big_cleared), () -> {
            InputConnection now = host.ic();
            if (now != null) now.commitText(saved, 1);
        });
    }

    private void showToast(String text, Runnable action) {
        toastText.setText(text);
        toastAction = action;
        toast.setVisibility(VISIBLE);
    }

    private void hideToast() {
        toast.setVisibility(GONE);
        toastAction = null;
    }

    // --- Clipboard list -------------------------------------------------------

    private void showClipboard(boolean show) {
        if (show == isClipboardShown()) return;
        if (show) {
            hideToast();
            stopRead();
            if (speakState != SPEAK_IDLE) return; // keep the stop key reachable
            fillClipboard();
        }
        clipPanel.setVisibility(show ? VISIBLE : GONE);
        host.clipboardShown(show);
    }

    private void fillClipboard() {
        clipList.removeAllViews();
        List<String> items = ClipboardHistory.load(getContext());
        clipEmpty.setVisibility(items.isEmpty() ? VISIBLE : GONE);
        for (String item : items) {
            TextView row = new TextView(getContext());
            row.setText(item);
            row.setMaxLines(2);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            row.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurface));
            row.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest), 14));
            int p = Math.round(14 * dp);
            row.setPadding(p, p, p, p);
            row.setMinHeight(Math.round(64 * dp));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> {
                showClipboard(false);
                InputConnection ic = host.ic();
                if (ic == null) return;
                CharSequence before = ic.getTextBeforeCursor(1, 0);
                boolean spaced = before == null || before.length() == 0
                        || Character.isWhitespace(before.charAt(0));
                host.insertClip(spaced ? item : " " + item);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = Math.round(6 * dp);
            clipList.addView(row, params);
        }
    }

    // --- Read aloud: the phone's own voice (TextToSpeech), word by word -------

    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean reading;
    private boolean readPending;
    /** Where the read text starts in the field, to mark the word being read; -1: unknown. */
    private int readBase = -1;
    private String readText;
    private final Runnable resetReadKey = () -> {
        if (!reading) styleReadKey(false, R.string.big_read);
    };

    private void read() {
        closeExtras();
        if (reading || readPending) {
            stopRead();
            return;
        }
        InputConnection ic = host.ic();
        if (ic == null) return;
        String text;
        int base = -1;
        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et != null && et.text != null) {
            text = et.text.toString();
            base = et.startOffset;
        } else {
            CharSequence before = ic.getTextBeforeCursor(100000, 0);
            CharSequence after = ic.getTextAfterCursor(100000, 0);
            text = (before == null ? "" : before.toString()) + (after == null ? "" : after.toString());
        }
        if (text.trim().isEmpty()) {
            flashReadKey(R.string.big_read_nothing);
            return;
        }
        int max = TextToSpeech.getMaxSpeechInputLength();
        if (text.length() > max) text = text.substring(0, max);
        readText = text;
        readBase = base;
        if (tts == null) {
            readPending = true;
            styleReadKey(true, R.string.big_read_stop);
            tts = new TextToSpeech(getContext().getApplicationContext(), status -> handler.post(() -> {
                ttsReady = status == TextToSpeech.SUCCESS && tts != null;
                if (!ttsReady) {
                    readPending = false;
                    flashReadKey(R.string.big_read_unavailable);
                    return;
                }
                tts.setLanguage(locale);
                tts.setOnUtteranceProgressListener(new Progress());
                if (readPending) {
                    readPending = false;
                    speakNow();
                }
            }));
        } else if (ttsReady) {
            speakNow();
        } else {
            flashReadKey(R.string.big_read_unavailable);
        }
    }

    private void speakNow() {
        reading = true;
        styleReadKey(true, R.string.big_read_stop);
        if (tts.speak(readText, TextToSpeech.QUEUE_FLUSH, null, "big_keys_read") != TextToSpeech.SUCCESS) {
            reading = false;
            flashReadKey(R.string.big_read_unavailable);
        }
    }

    private final class Progress extends UtteranceProgressListener {
        @Override
        public void onStart(String utteranceId) { }

        @Override
        public void onDone(String utteranceId) {
            handler.post(BigKeysView.this::readEnded);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onError(String utteranceId) {
            handler.post(BigKeysView.this::readEnded);
        }

        @Override
        public void onRangeStart(String utteranceId, int start, int end, int frame) {
            handler.post(() -> markWord(start, end));
        }
    }

    /** Underlines the word being read, as the text being typed is. */
    private void markWord(int start, int end) {
        if (!reading || readBase < 0) return;
        InputConnection ic = host.ic();
        if (ic != null) ic.setComposingRegion(readBase + start, readBase + end);
    }

    private void readEnded() {
        if (!reading) return;
        reading = false;
        unmark();
        styleReadKey(false, R.string.big_read);
    }

    private void unmark() {
        if (readBase < 0) return;
        InputConnection ic = host.ic();
        if (ic != null) ic.finishComposingText();
    }

    /** Stops reading (any key does). */
    void stopRead() {
        readPending = false;
        if (!reading) return;
        reading = false;
        if (tts != null) tts.stop();
        unmark();
        styleReadKey(false, R.string.big_read);
    }

    private void flashReadKey(int text) {
        styleReadKey(false, text);
        handler.removeCallbacks(resetReadKey);
        handler.postDelayed(resetReadKey, FLASH_MS);
    }

    private void styleReadKey(boolean on, int label) {
        readKey.setBackground(keyBackground(on
                ? colorAttr(com.google.android.material.R.attr.colorTertiaryContainer)
                : colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 14));
        readKey.setColors(on ? colorAttr(com.google.android.material.R.attr.colorOnTertiaryContainer)
                : colorAttr(com.google.android.material.R.attr.colorOnSurface));
        readKey.set(on ? R.drawable.ic_stop : R.drawable.ic_read_aloud,
                getResources().getString(label), null);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopRead();
        handler.removeCallbacksAndMessages(null);
        if (tts != null) {
            tts.shutdown();
            tts = null;
            ttsReady = false;
        }
    }

    // --- Building blocks ------------------------------------------------------

    private int colorAttr(int attr) {
        return MaterialColors.getColor(this, attr);
    }

    /** A rounded key in a color, with the touch ripple. */
    private Drawable keyBackground(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(radiusDp * dp);
        shape.setColor(color);
        int ripple = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorControlHighlight);
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape, null);
    }

    /** A key that is only text (a quick reply, an emoji, the space bar). */
    private TextView textKey(String text, int bg, int fg, float maxPx, boolean twoLines) {
        TextView key = new FitTextView(getContext(), maxPx, twoLines ? 2 : 1);
        key.setText(text);
        key.setGravity(Gravity.CENTER);
        key.setTextColor(fg);
        key.setBackground(keyBackground(bg, twoLines ? 20 : 14));
        int p = Math.round(6 * dp);
        key.setPadding(p, 0, p, 0);
        key.setClickable(true);
        key.setFocusable(true);
        return key;
    }

    private KeyView toolKey(int icon, int label, float cell) {
        KeyView key = new KeyView(getContext(), cell * 0.22f);
        key.set(icon, label == 0 ? "" : getResources().getString(label), null);
        key.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 14));
        key.setColors(colorAttr(com.google.android.material.R.attr.colorOnSurface));
        return key;
    }

    private TextView modelHalf(int text, float cell) {
        TextView half = new FitTextView(getContext(), cell * 0.3f, 1);
        half.setText(text);
        half.setGravity(Gravity.CENTER);
        half.setTypeface(Typeface.DEFAULT_BOLD);
        half.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        return half;
    }

    private void styleModelHalf(TextView half, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(11 * dp);
        bg.setColor(on ? colorAttr(androidx.appcompat.R.attr.colorPrimary) : 0);
        half.setBackground(bg);
        half.setTextColor(on ? colorAttr(com.google.android.material.R.attr.colorOnPrimary)
                : colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
    }

    /** Text that shrinks until it fits its key: whole words, on at most this many lines. */
    private static float fitSize(CharSequence text, TextPaint paint, int width, int height,
                                 float maxPx, float minPx, int maxLines) {
        if (text == null || text.length() == 0 || width <= 0) return maxPx;
        TextPaint p = new TextPaint(paint);
        for (float size = maxPx; size > minPx; size -= 1f) {
            p.setTextSize(size);
            boolean wordsFit = true;
            for (String w : text.toString().split("\\s+")) {
                if (p.measureText(w) > width) {
                    wordsFit = false;
                    break;
                }
            }
            if (!wordsFit) continue;
            StaticLayout l = StaticLayout.Builder.obtain(text, 0, text.length(), p, width)
                    .setIncludePad(false).build();
            if (l.getLineCount() <= maxLines && (height <= 0 || l.getHeight() <= height)) return size;
        }
        return minPx;
    }

    /** A text key whose text shrinks to fit (long phrases, other languages). */
    private static final class FitTextView extends androidx.appcompat.widget.AppCompatTextView {
        private final float maxPx;
        private final int lines;

        FitTextView(Context c, float maxPx, int lines) {
            super(c);
            this.maxPx = maxPx;
            this.lines = lines;
            setMaxLines(lines);
            setEllipsize(TextUtils.TruncateAt.END);
            setTextSize(TypedValue.COMPLEX_UNIT_PX, maxPx);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int h = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED ? 0
                    : MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
            float size = fitSize(getText(), getPaint(), w, h, maxPx,
                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10,
                            getResources().getDisplayMetrics()), lines);
            if (size != getTextSize()) setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    /** A key with an icon over its name, a smaller line under it, and an optional spinner. */
    private final class KeyView extends LinearLayout {
        final ImageView icon;
        final ProgressBar spinner;
        final TextView label;
        final TextView note;
        private final float maxLabelPx;
        private float progress;
        private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        KeyView(Context c, float maxLabelPx) {
            super(c);
            this.maxLabelPx = maxLabelPx;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            int p = Math.round(4 * dp);
            setPadding(p, p, p, p);
            setClickable(true);
            setFocusable(true);
            setWillNotDraw(false);
            icon = new ImageView(c);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(Math.round(26 * dp), Math.round(26 * dp)));
            spinner = new ProgressBar(c);
            spinner.setIndeterminate(true);
            spinner.setVisibility(GONE);
            addView(spinner, new LayoutParams(Math.round(26 * dp), Math.round(26 * dp)));
            label = new TextView(c);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(2 * dp);
            addView(label, lp);
            note = new TextView(c);
            note.setGravity(Gravity.CENTER);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            note.setVisibility(GONE);
            note.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams np = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            np.topMargin = Math.round(2 * dp);
            addView(note, np);
            progressPaint.setColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorError));
        }

        void set(int iconRes, CharSequence text, CharSequence noteText) {
            if (iconRes != 0) icon.setImageDrawable(AppCompatResources.getDrawable(getContext(), iconRes));
            icon.setVisibility(iconRes != 0 && spinner.getVisibility() != VISIBLE ? VISIBLE : GONE);
            icon.setTag(iconRes);
            label.setText(text);
            label.setVisibility(text == null || text.length() == 0 ? GONE : VISIBLE);
            note.setText(noteText);
            note.setVisibility(noteText == null || noteText.length() == 0 ? GONE : VISIBLE);
            if (getContentDescription() == null || iconRes != 0) setContentDescription(text);
            requestLayout();
        }

        void setLabel(CharSequence text) {
            label.setText(text);
            label.setVisibility(text == null || text.length() == 0 ? GONE : VISIBLE);
            setContentDescription(text);
            requestLayout();
        }

        void setBusy(boolean busy) {
            spinner.setVisibility(busy ? VISIBLE : GONE);
            Object tag = icon.getTag();
            icon.setVisibility(!busy && tag instanceof Integer && (Integer) tag != 0 ? VISIBLE : GONE);
        }

        void setColors(int fg) {
            icon.setImageTintList(ColorStateList.valueOf(fg));
            spinner.setIndeterminateTintList(ColorStateList.valueOf(fg));
            label.setTextColor(fg);
            note.setTextColor(fg);
        }

        void setProgress(float p) {
            progress = p;
            invalidate();
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
            int h = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
            // The icon takes about a third of a small key, less of a tall one.
            int iconPx = Math.round(Math.min(32 * dp, Math.max(18 * dp, h * 0.32f)));
            sizeIcon(icon, iconPx);
            sizeIcon(spinner, iconPx);
            boolean hasIcon = icon.getVisibility() == VISIBLE || spinner.getVisibility() == VISIBLE;
            boolean hasNote = note.getVisibility() == VISIBLE;
            int room = h - (hasIcon ? iconPx : 0) - Math.round(4 * dp);
            float labelMax = Math.min(maxLabelPx, (hasNote ? room * 0.45f : room) / 1.25f);
            float min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9,
                    getResources().getDisplayMetrics());
            float size = fitSize(label.getText(), label.getPaint(), w,
                    hasNote ? (int) (room * 0.55f) : room, Math.max(min, labelMax), min, 2);
            if (size != label.getTextSize()) label.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
            float noteSize = Math.max(min, Math.min(size * 0.72f, 15 * dp));
            if (noteSize != note.getTextSize()) note.setTextSize(TypedValue.COMPLEX_UNIT_PX, noteSize);
            super.onMeasure(widthSpec, heightSpec);
        }

        private void sizeIcon(View v, int px) {
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp.width != px) {
                lp.width = px;
                lp.height = px;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (progress > 0f) {
                // How far the hold has gone towards clearing everything.
                float bar = 5 * dp;
                canvas.drawRect(0, getHeight() - bar, getWidth() * progress, getHeight(), progressPaint);
            }
        }
    }

    /** Six equal columns and rows; each key covers whole cells. */
    private static final class Grid extends ViewGroup {
        private final int gap;

        Grid(Context c, int gap) {
            super(c);
            this.gap = gap;
        }

        void add(View v, int col, int row, int cols, int rows) {
            addView(v, new Cell(col, row, cols, rows));
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            int h = MeasureSpec.getSize(heightSpec);
            float cw = (w - 5f * gap) / 6f;
            float ch = (h - 5f * gap) / 6f;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                Cell c = (Cell) v.getLayoutParams();
                v.measure(MeasureSpec.makeMeasureSpec(Math.round(cw * c.cols + gap * (c.cols - 1)), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.round(ch * c.rows + gap * (c.rows - 1)), MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            float cw = (r - l - 5f * gap) / 6f;
            float ch = (b - t - 5f * gap) / 6f;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                Cell c = (Cell) v.getLayoutParams();
                int col = rtl ? 6 - c.col - c.cols : c.col;
                int x = Math.round(col * (cw + gap));
                int y = Math.round(c.row * (ch + gap));
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            }
        }

        private static final class Cell extends ViewGroup.LayoutParams {
            final int col;
            final int row;
            final int cols;
            final int rows;

            Cell(int col, int row, int cols, int rows) {
                super(MATCH_PARENT, MATCH_PARENT);
                this.col = col;
                this.row = row;
                this.cols = cols;
                this.rows = rows;
            }
        }
    }

    // --- Letters, numbers, symbols: tall keys that type when the finger lifts -

    /**
     * The keys are drawn, edge to edge with no gaps between their touch
     * areas. Pressing shows the key under the finger in a bubble; sliding
     * moves it; lifting the finger types it. The touch counts a little higher
     * than the finger's centre, where people aim. Holding a vowel offers its
     * accents: slide onto one and lift.
     */
    private final class Board extends View {
        private String[][] rows = AZERTY;
        private RectF[][] rects;
        private String[][] values;
        private int pressedRow = -1;
        private int pressedKey = -1;
        private boolean shift;
        private String[] accents;
        private RectF[] accentRects;
        private int accent = -1;
        private boolean typedOnPress;
        private final float aim;
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tmp = new RectF();
        private final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                host.deleteBackward();
                handler.postDelayed(this, REPEAT_MS);
            }
        };
        private final Runnable showAccents = this::openAccents;
        /** The space bar held: the settings, and the finger's lift types nothing. */
        private final Runnable openSettings = () -> {
            cancel();
            typedOnPress = false;
            host.openSettings();
        };
        /** The corner key held, without the EN / MULTI key: the other keyboard. */
        private final Runnable switchKeyboard = () -> {
            cancel();
            typedOnPress = false;
            host.switchKeyboard();
        };

        Board(Context c) {
            super(c);
            aim = 6 * dp;
            text.setTextAlign(Paint.Align.CENTER);
            setClickable(true);
            setFocusable(true);
            setContentDescription(getResources().getString(R.string.big_board_desc) + ". "
                    + getResources().getString(R.string.big_space_desc));
        }

        void setRows(String[][] r) {
            rows = r;
            shift = false;
            cancel();
            layoutKeys();
            invalidate();
        }

        void cancel() {
            handler.removeCallbacks(repeat);
            handler.removeCallbacks(showAccents);
            handler.removeCallbacks(openSettings);
            handler.removeCallbacks(switchKeyboard);
            pressedRow = -1;
            pressedKey = -1;
            accents = null;
            accent = -1;
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            layoutKeys();
        }

        private void layoutKeys() {
            int w = getWidth();
            int h = getHeight();
            rects = new RectF[rows.length][];
            values = new String[rows.length][];
            float rowH = h / (float) rows.length;
            for (int r = 0; r < rows.length; r++) {
                float total = 0;
                float[] widths = new float[rows[r].length];
                values[r] = new String[rows[r].length];
                for (int k = 0; k < rows[r].length; k++) {
                    Matcher m = KEY_WIDTH.matcher(rows[r][k]);
                    if (m.matches()) {
                        values[r][k] = m.group(1);
                        widths[k] = Float.parseFloat(m.group(2));
                    } else {
                        values[r][k] = rows[r][k];
                        widths[k] = 1f;
                    }
                    total += widths[k];
                }
                rects[r] = new RectF[rows[r].length];
                float x = 0;
                boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
                for (int k = 0; k < rows[r].length; k++) {
                    float kw = w * widths[k] / total;
                    float left = rtl ? w - x - kw : x;
                    rects[r][k] = new RectF(left, r * rowH, left + kw, (r + 1) * rowH);
                    x += kw;
                }
            }
        }

        private int[] hit(float x, float y) {
            if (rects == null || rects.length == 0) return null;
            float rowH = getHeight() / (float) rects.length;
            int r = Math.max(0, Math.min(rects.length - 1, (int) ((y - aim) / rowH)));
            for (int k = 0; k < rects[r].length; k++) {
                if (rects[r][k].contains(x, rects[r][k].centerY())) return new int[] {r, k};
            }
            // Past the edge: the nearest key of the row.
            return new int[] {r, x < getWidth() / 2f ? 0 : rects[r].length - 1};
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    closeExtras();
                    int[] k = hit(e.getX(), e.getY());
                    if (k == null) return true;
                    press(k[0], k[1]);
                    String v = values[k[0]][k[1]];
                    if (v.equals(K_BACK)) {
                        host.deleteBackward();
                        handler.postDelayed(repeat, REPEAT_DELAY_MS);
                    } else if (!liftToType) {
                        typedOnPress = true;
                        act(v);
                    }
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (pressedRow < 0) return true;
                    if (accents != null) {
                        accent = accentAt(e.getX(), e.getY());
                        invalidate();
                        return true;
                    }
                    if (!liftToType || K_BACK.equals(values[pressedRow][pressedKey])) return true;
                    int[] k = hit(e.getX(), e.getY());
                    if (k != null && (k[0] != pressedRow || k[1] != pressedKey)) press(k[0], k[1]);
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (pressedRow < 0) return true;
                    String v = values[pressedRow][pressedKey];
                    String[] shown = accents;
                    int chosen = accents != null ? accentAt(e.getX(), e.getY()) : -1;
                    boolean pressed = typedOnPress;
                    cancel();
                    typedOnPress = false;
                    if (shown != null) {
                        if (chosen >= 0) {
                            // The letter typed on press gives way to the accent.
                            if (pressed) host.deleteBackward();
                            typeLetter(shown[chosen]);
                        }
                    } else if (!pressed && !v.equals(K_BACK)) {
                        act(v);
                    }
                    performClick();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    cancel();
                    typedOnPress = false;
                    return true;
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        private void press(int r, int k) {
            pressedRow = r;
            pressedKey = k;
            handler.removeCallbacks(showAccents);
            handler.removeCallbacks(openSettings);
            handler.removeCallbacks(switchKeyboard);
            if (RustInputMethodService.ACCENTS.containsKey(values[r][k])) {
                handler.postDelayed(showAccents, ACCENT_MS);
            } else if (K_SPACE.equals(values[r][k])) {
                handler.postDelayed(openSettings, SETTINGS_HOLD_MS);
            } else if (K_NEXT.equals(values[r][k]) && !modelOffered && liftToType) {
                handler.postDelayed(switchKeyboard, SETTINGS_HOLD_MS);
            }
            invalidate();
        }

        /** The accents of the held vowel, in a row over it (the plain letter first, when lifting types). */
        private void openAccents() {
            if (pressedRow < 0) return;
            String base = values[pressedRow][pressedKey];
            String[] marks = RustInputMethodService.ACCENTS.get(base);
            if (marks == null) return;
            String[] opts;
            if (liftToType) {
                opts = new String[marks.length + 1];
                opts[0] = base;
                System.arraycopy(marks, 0, opts, 1, marks.length);
            } else {
                opts = marks;
            }
            RectF key = rects[pressedRow][pressedKey];
            float cw = key.width();
            float ch = key.height();
            float total = cw * opts.length;
            float top = Math.max(0, key.top - ch);
            // The first option right over the held key, so lifting without
            // sliding types it; the others run away from the nearer edge.
            boolean rightwards = key.left + total <= getWidth();
            accentRects = new RectF[opts.length];
            for (int i = 0; i < opts.length; i++) {
                float left = rightwards ? key.left + i * cw : Math.max(0, key.right - (i + 1) * cw);
                accentRects[i] = new RectF(left, top, left + cw, top + ch);
            }
            accents = opts;
            accent = liftToType ? 0 : -1;
            invalidate();
        }

        private int accentAt(float x, float y) {
            if (accentRects == null) return -1;
            RectF first = accentRects[0];
            // Anywhere from the row's top to the bottom of the held key counts.
            if (y < first.top - first.height() || y > first.bottom + first.height() * 1.5f) return -1;
            for (int i = 0; i < accentRects.length; i++) {
                if (x >= accentRects[i].left && x < accentRects[i].right) return i;
            }
            return -1;
        }

        private void act(String v) {
            switch (v) {
                case K_SHIFT:
                    shift = !shift;
                    invalidate();
                    break;
                case K_NEXT:
                    nextLayout();
                    break;
                case K_PAGE:
                    symbolPage = 1 - symbolPage;
                    setRows(symbolPage == 0 ? SYMBOL_ROWS : SYMBOL_ROWS_2);
                    break;
                case K_SPACE:
                    host.type(" ");
                    break;
                case K_ENTER:
                    host.pressEnter();
                    break;
                case K_BACK:
                    host.deleteBackward();
                    break;
                default:
                    if (layout == LETTERS && (v.equals(",") || v.equals("."))) host.punctuation(v);
                    else typeLetter(v);
                    break;
            }
        }

        private void typeLetter(String v) {
            boolean capital = shift && layout == LETTERS;
            host.type(capital ? v.toUpperCase(locale) : v);
            if (capital) {
                shift = false;
                invalidate();
            }
        }

        private String label(String v) {
            switch (v) {
                case K_SPACE: return getResources().getString(R.string.big_space);
                case K_NEXT: return nextLabel();
                case K_PAGE: return symbolPage == 0 ? "1/2" : "2/2";
                case K_ENTER: return null;
                case K_BACK: return null;
                case K_SHIFT: return null;
                default: return shift && layout == LETTERS ? v.toUpperCase(locale) : v;
            }
        }

        private int icon(String v) {
            switch (v) {
                case K_BACK: return R.drawable.ic_backspace;
                case K_ENTER: return R.drawable.ic_enter;
                case K_SHIFT: return shift ? R.drawable.ic_shift_on : R.drawable.ic_shift;
                default: return 0;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (rects == null) return;
            float inset = 2.5f * dp;
            float radius = 10 * dp;
            int keyBg = colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest);
            int fnBg = colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int onKey = colorAttr(com.google.android.material.R.attr.colorOnSurface);
            float rowH = getHeight() / (float) rects.length;
            for (int r = 0; r < rects.length; r++) {
                for (int k = 0; k < rects[r].length; k++) {
                    String v = values[r][k];
                    boolean pressed = r == pressedRow && k == pressedKey;
                    int bg;
                    int fg = onKey;
                    if (pressed) {
                        bg = colorAttr(androidx.appcompat.R.attr.colorPrimary);
                        fg = colorAttr(com.google.android.material.R.attr.colorOnPrimary);
                    } else if (v.equals(K_ENTER)) {
                        bg = colorAttr(com.google.android.material.R.attr.colorPrimaryContainer);
                        fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                    } else if (v.equals(K_NEXT) || v.equals(K_PAGE) || (v.equals(K_SHIFT) && shift)) {
                        bg = colorAttr(com.google.android.material.R.attr.colorSecondaryContainer);
                        fg = colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer);
                    } else if (v.length() > 1 && v.startsWith("{")) {
                        bg = fnBg;
                    } else {
                        bg = keyBg;
                    }
                    tmp.set(rects[r][k]);
                    tmp.inset(inset, inset);
                    fill.setColor(bg);
                    canvas.drawRoundRect(tmp, radius, radius, fill);
                    int ic = icon(v);
                    if (ic != 0) {
                        drawIcon(canvas, ic, tmp, fg, Math.min(rowH * 0.36f, 34 * dp));
                    } else {
                        String l = label(v);
                        float max = v.length() == 1 ? Math.min(rowH * 0.42f, tmp.width() * 0.62f)
                                : Math.min(rowH * 0.26f, 22 * dp);
                        drawText(canvas, l, tmp, fg, max);
                    }
                }
            }
            if (accents != null) {
                drawAccents(canvas, radius);
            } else if (liftToType && pressedRow >= 0) {
                drawBubble(canvas, radius);
            }
        }

        private void drawText(Canvas canvas, String l, RectF box, int color, float maxPx) {
            if (l == null) return;
            text.setColor(color);
            text.setTextSize(maxPx);
            float w = text.measureText(l);
            if (w > box.width() * 0.9f) text.setTextSize(maxPx * box.width() * 0.9f / w);
            Paint.FontMetrics fm = text.getFontMetrics();
            canvas.drawText(l, box.centerX(), box.centerY() - (fm.ascent + fm.descent) / 2f, text);
        }

        private void drawIcon(Canvas canvas, int res, RectF box, int color, float size) {
            Drawable d = AppCompatResources.getDrawable(getContext(), res);
            if (d == null) return;
            d = d.mutate();
            d.setTint(color);
            int s = Math.round(size);
            int x = Math.round(box.centerX() - s / 2f);
            int y = Math.round(box.centerY() - s / 2f);
            d.setBounds(x, y, x + s, y + s);
            d.draw(canvas);
        }

        /** The pressed key, big, above the finger. */
        private void drawBubble(Canvas canvas, float radius) {
            String v = values[pressedRow][pressedKey];
            RectF key = rects[pressedRow][pressedKey];
            float bw = Math.max(key.width() * 1.3f, 60 * dp);
            float bh = key.height() * 1.05f;
            float left = Math.max(0, Math.min(getWidth() - bw, key.centerX() - bw / 2f));
            float top = Math.max(0, key.top - bh * 0.85f);
            tmp.set(left, top, left + bw, top + bh);
            fill.setColor(colorAttr(androidx.appcompat.R.attr.colorPrimary));
            fill.setShadowLayer(8 * dp, 0, 2 * dp, 0x55000000);
            canvas.drawRoundRect(tmp, radius * 1.4f, radius * 1.4f, fill);
            fill.clearShadowLayer();
            int fg = colorAttr(com.google.android.material.R.attr.colorOnPrimary);
            int ic = icon(v);
            if (ic != 0) {
                drawIcon(canvas, ic, tmp, fg, Math.min(bh * 0.45f, 40 * dp));
            } else {
                String l = label(v);
                drawText(canvas, l, tmp, fg, l != null && l.length() <= 2 ? bh * 0.55f : Math.min(bh * 0.3f, 24 * dp));
            }
        }

        private void drawAccents(Canvas canvas, float radius) {
            tmp.set(accentRects[0]);
            for (RectF r : accentRects) tmp.union(r);
            fill.setColor(colorAttr(com.google.android.material.R.attr.colorPrimaryContainer));
            fill.setShadowLayer(8 * dp, 0, 2 * dp, 0x55000000);
            canvas.drawRoundRect(tmp, radius, radius, fill);
            fill.clearShadowLayer();
            for (int i = 0; i < accents.length; i++) {
                RectF r = accentRects[i];
                int fg = colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer);
                if (i == accent) {
                    tmp.set(r);
                    tmp.inset(3 * dp, 3 * dp);
                    fill.setColor(colorAttr(androidx.appcompat.R.attr.colorPrimary));
                    canvas.drawRoundRect(tmp, radius, radius, fill);
                    fg = colorAttr(com.google.android.material.R.attr.colorOnPrimary);
                }
                String a = shift ? accents[i].toUpperCase(locale) : accents[i];
                drawText(canvas, a, r, fg, Math.min(r.height() * 0.45f, r.width() * 0.6f));
            }
        }
    }
}
