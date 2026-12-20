package dev.notune.transcribe;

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
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.content.res.AppCompatResources;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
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
        /** A quick reply, with a capital at a sentence's start and none inside one. */
        void insertReply(String reply);
        void deleteBackward();
        /** The last word, with the spaces around it (or the selection). */
        void deleteWord();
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
        /** The recording is thrown away: nothing is written. */
        void cancelRecording();
        /** The full stop held: the punctuation strip above it. */
        void punctuationMenu(View anchor);
        /** A mark from that strip (or the board's row): ! ? ; : … spaced, ' " - bare. */
        void typeMark(String mark);
        /** An emoji, spaced like a full stop (a space after, none between two). */
        void typeEmoji(String emoji);
        /** The copied code offered on the number pad's paste key goes in. */
        void pasteOffer();
        /** The copied e-mail address offered in an e-mail field goes in (in place of one being typed). */
        void pasteClipEmail();
        /** EN / MULTI held (or the corner key, without it): the other keyboard. */
        void switchKeyboard();
        /** Replaces the {@code count} characters before the cursor with {@code text}: one Undo step. */
        void replaceBefore(int count, String text);
        /** The Speak screen settings, at the E-mail addresses card (to set your own). */
        void openEmailSettings();
        /** Auto Fix: the selection, or the whole text, corrected by the language model. */
        void autoFix();
        /** Selects the field's whole text. */
        void selectAll();
        /** A word suggestion over the letters was tapped: it replaces the word being typed. */
        void pickSuggestion(String word);
        /** A suggestion in the Speak screen's reply keys was tapped. */
        void pickSpeakSuggestion(String word);
        /** "Don't suggest": the word is hidden from the suggestions. */
        void hideSuggestion(String word);
        /** True where a letter typed now starts the text or a sentence (and the field takes capitals). */
        boolean autoCapital();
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
    private static final int EMOJI = RustInputMethodService.LAYOUT_EMOJI;

    private static final String K_SHIFT = "{shift}";
    private static final String K_BACK = "{back}";
    private static final String K_SPACE = "{space}";
    /** The number pad's space key while a copied code is offered: it pastes the code. */
    private static final String K_PASTE = "{paste}";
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
    /** The first address key's place while no address of your own is set: it opens Settings. */
    private static final String SET_EMAIL = "{set_email}";
    /** What the favourite emoji keys type in e-mail mode. */
    private static final String[] EMAIL_KEYS = {"@", ".", ".com", ".fr"};
    /** Two taps on shift this close together lock capitals. */
    private static final long CAPS_LOCK_DOUBLE_TAP_MS = 400;
    /** The numbers held on the letters' top row, left to right. */
    private static final String DIGITS = "1234567890";
    /** The e-mail letters' ending key: held, .fr .nl .be .org .net. */
    static final String DOT_COM = ".com";
    /** In an e-mail address field, the letters' bottom row: @ . .com in place of comma and space. */
    private static final String[] EMAIL_BOTTOM_ROW = {K_NEXT + "@1.5", "@", ".", DOT_COM + "@1.6", K_ENTER + "@1.5"};
    /** 1 to 9 in a 3 × 3 block like a dial pad, 0 under 8; delete, space and send down the right. */
    private static final String[][] NUMBER_ROWS = {
            {"1", "2", "3", K_BACK},
            {"4", "5", "6", K_SPACE},
            {"7", "8", "9", ","},
            {K_NEXT, "0", ".", K_ENTER},
    };
    /** In a phone field the comma, useless in a number, is + (+31 6…). */
    private static final String[][] PHONE_ROWS = {
            {"1", "2", "3", K_BACK},
            {"4", "5", "6", K_SPACE},
            {"7", "8", "9", "+"},
            {K_NEXT, "0", ".", K_ENTER},
    };
    /** Held on the number pad, 0 gives + (as on a phone's dial pad). */
    private static final String PLUS = "+";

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

    private static final long EDITED_SHOWN_MS = 3200;
    private static final long FLASH_MS = 1800;
    /** Holding the space bar this long opens the settings. */
    private static final long SETTINGS_HOLD_MS = 800;

    private final Host host;
    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean liftToType;
    /** Held delete: one more word this often (Settings › Keyboard). */
    private final long deleteRepeat;
    private final String[][] letterRows;
    /** In an e-mail address field: addresses, @ . .com keys, and the domain strip over the letters. */
    private boolean email;
    /** A phone number field: the number pad's comma is + . */
    private boolean phone;
    /** A freshly copied code's label ("📋 482 913"): the number pad's space key pastes it; null for none. */
    private String pasteOffer;
    /** A freshly copied e-mail address, offered first in e-mail fields, and its label; null for none. */
    private String clipEmail;
    private String clipEmailLabel;
    /** The quick reply keys and their replies; in e-mail mode, the addresses they show. */
    private final java.util.List<TextView> replyKeys = new java.util.ArrayList<>();
    private final java.util.List<String> replyTexts = new java.util.ArrayList<>();
    private final java.util.List<String> addressTexts = new java.util.ArrayList<>();
    /** The favourite emoji keys and their emoji (in e-mail mode: @ . .com .fr). */
    private final java.util.List<TextView> emojiKeys = new java.util.ArrayList<>();
    private final java.util.List<String> emojiTexts = new java.util.ArrayList<>();
    /** ? and ! (in e-mail mode: _ and -). */
    private KeyView questionKey;
    private KeyView exclaimKey;
    /** What the Speak key says in e-mail mode: Say the address, or the address check. */
    private CharSequence emailNote;
    /** Over the letters in e-mail mode: the endings after the @, or the check. */
    private final android.widget.HorizontalScrollView domainScroll;
    private final LinearLayout domainStrip;
    private final int domainStripHeight;
    /** Word suggestions over the letters: three keys, the best in the middle. */
    private final LinearLayout suggestBar;
    private final TextView[] suggestKeys = new TextView[3];
    private final List<String> suggestWords = new ArrayList<>();
    private final int suggestHeight;
    /** Mid-sentence, the Speak screen's reply keys (and a 6th without EN / MULTI) show suggestions. */
    private boolean speakSuggest;
    private final List<String> speakWords = new ArrayList<>();
    private final TextView sixthKey;
    /** Over the Speak screen's two top rows: "Don't suggest «word»?" */
    private final LinearLayout speakHide;
    private final TextView speakHideQuestion;
    private final int topRowsHeight;
    /** "Add to my words?", over the keys (its place depends on the layout). */
    private FixOfferStrip offerStrip;
    /** Held on a suggestion: "Don't suggest «word»?" with Remove and Keep, over the three keys. */
    private final LinearLayout hideConfirm;
    private final TextView hideQuestion;
    private String hideWord;
    /** The language of these keys: English with the EN voice model, the MULTI language otherwise. */
    private final Locale locale;

    private final Grid grid;
    private final Board board;
    private final LinearLayout clipPanel;
    /** The list's title, or the "Delete all N items?" question. */
    private final TextView clipTitle;
    /** Back and Clear all; Cancel and Delete while asking. */
    private final LinearLayout clipBar;
    private final LinearLayout clipConfirmBar;
    private final TextView clipClear;
    /** The panel for the debug Auto Fix A/B mode (see {@link AbPanel}), over the speak screen. */
    private final ScrollView abScroll;
    private final LinearLayout abContent;
    private final LinearLayout clipList;
    private final TextView clipEmpty;
    /** The Read key's voice: the phone's text-to-speech, in the keys' language. */
    private final ReadAloud reader;

    private final KeyView sayKey;
    private final KeyView readKey;
    private final KeyView pasteKey;
    private final KeyView clipKey;
    private final KeyView editKey;
    private final KeyView deleteKey;
    private final KeyView nextKey;
    private final KeyView sendKey;
    /** Auto Fix, under Clipboard: shown while a language model is imported. */
    private final KeyView fixKey;
    private boolean fixOffered;
    /** What {@link #placeTopRight} last laid out: 0 the 6th reply, 1 EN / MULTI, 2 Read, 3 both. */
    private int topRightPlaced = -1;
    private final LinearLayout modelKey;
    private final TextView modelEnglish;
    private final TextView modelMulti;
    private int layout = VOICE;
    /** The symbols page shown: 0 (everyday) or 1 (more). */
    private int symbolPage;

    /** The emoji layout: category tabs, a scrolling grid of big emoji, the usual bottom row. */
    private final LinearLayout emojiPanel;
    private final TextView[] emojiTabs = new TextView[EmojiData.ICONS.length];
    private final ScrollView emojiScroll;
    private final LinearLayout emojiGrid;
    private final int emojiCellHeight;
    private int emojiCategory = -1;

    /** Holding the corner key: every layout in big tiles, and another keyboard. */
    private final LinearLayout menu;
    private final TextView[] menuTiles = new TextView[6];
    private static final int[] MENU_LAYOUTS = {VOICE, LETTERS, NUMBERS, SYMBOLS, EMOJI, -1};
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
        liftToType = BigKeysPrefs.liftToType(ctx);
        deleteRepeat = BigKeysPrefs.deleteRepeatMs(ctx);
        letterRows = BigKeysPrefs.isQwerty(ctx) ? QWERTY : AZERTY;
        setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));

        // --- The speak screen -----------------------------------------------
        grid = new Grid(ctx, Math.round(6 * dp));
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        float cell = (height - 5 * 6 * dp) / 6f;

        // Five quick replies: the 6th's place holds EN / MULTI and Read.
        String[] replies = BigKeysPrefs.replies(ctx, english);
        for (int i = 0; i < replies.length; i++) {
            final int index = i;
            String reply = replies[i];
            TextView key = textKey(reply, colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                    colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), cell * 0.34f, true);
            key.setOnClickListener(v -> {
                closeExtras();
                stopRead();
                if (!email && speakSuggest) {
                    if (index < speakWords.size()) host.pickSpeakSuggestion(speakWords.get(index));
                } else if (!email) {
                    host.insertReply(reply);
                } else if (index < addressTexts.size()) {
                    String a = addressTexts.get(index);
                    if (SET_EMAIL.equals(a)) {
                        host.openEmailSettings();
                    } else if (a.equals(clipEmail)) {
                        host.pasteClipEmail();
                    } else {
                        host.type(a);
                        refreshEmail();
                    }
                }
            });
            key.setOnLongClickListener(v -> {
                if (email || !speakSuggest || index >= speakWords.size()) return false;
                showSpeakHide(speakWords.get(index));
                return true;
            });
            grid.add(key, (i % 3) * 2, i / 3, 2, 1);
            replyKeys.add(key);
            replyTexts.add(reply);
        }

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
        grid.add(modelKey, 4, 1, 1, 1);

        fixKey = toolKey(R.drawable.ic_llm, R.string.big_fix, cell);
        fixKey.setContentDescription(getResources().getString(R.string.ime_cleanup));
        fixKey.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            host.autoFix();
        });
        fixKey.setVisibility(GONE);
        grid.add(fixKey, 4, 3, 1, 1);

        String[] emoji = BigKeysPrefs.emoji(ctx);
        for (int i = 0; i < emoji.length; i++) {
            String e = emoji[i];
            TextView key = textKey(e, colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                    colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.46f, false);
            final int index = i;
            key.setOnClickListener(v -> {
                if (!email) {
                    closeExtras();
                    stopRead();
                    host.typeEmoji(e);
                } else {
                    closeExtras();
                    stopRead();
                    host.type(EMAIL_KEYS[index]);
                    refreshEmail();
                }
            });
            grid.add(key, i % 2, 2 + i / 2, 1, 1);
            emojiKeys.add(key);
            emojiTexts.add(e);
        }

        sayKey = new KeyView(ctx, cell * 0.26f);
        sayKey.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            editedUntil = 0;
            host.speakKey();
        });
        grid.add(sayKey, 2, 2, 2, 2);

        pasteKey = toolKey(R.drawable.ic_paste, R.string.big_paste, cell);
        pasteKey.setOnClickListener(v -> {
            closeExtras();
            host.paste();
        });
        grid.add(pasteKey, 5, 2, 1, 1);

        clipKey = toolKey(R.drawable.ic_clipboard_history, R.string.big_clipboard, cell);
        clipKey.setOnClickListener(v -> showClipboard(true));
        // Down into Auto Fix's cell while there's no language model.
        grid.add(clipKey, 4, 2, 1, 2);

        readKey = toolKey(R.drawable.ic_read_aloud, R.string.big_read, cell);
        readKey.setOnClickListener(v -> read());
        grid.add(readKey, 5, 1, 1, 1);

        // Without EN / MULTI, mid-sentence: a 6th suggestion beside Read.
        sixthKey = textKey("", colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.30f, true);
        sixthKey.setVisibility(GONE);
        sixthKey.setOnClickListener(v -> {
            closeExtras();
            if (speakWords.size() > 5) host.pickSpeakSuggestion(speakWords.get(5));
        });
        sixthKey.setOnLongClickListener(v -> {
            if (speakWords.size() <= 5) return false;
            showSpeakHide(speakWords.get(5));
            return true;
        });
        grid.add(sixthKey, 4, 1, 1, 1);
        placeTopRight();

        KeyView selectAll = toolKey(R.drawable.ic_select_all, R.string.big_select_all, cell);
        selectAll.setContentDescription(getResources().getString(R.string.ime_select_all));
        selectAll.setOnClickListener(v -> {
            closeExtras();
            stopRead();
            host.selectAll();
        });
        grid.add(selectAll, 5, 3, 1, 1);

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
        grid.add(editKey, 4, 4, 1, 1);

        questionKey = markKey("?", cell);
        grid.add(questionKey, 3, 4, 1, 1);
        exclaimKey = markKey("!", cell);
        grid.add(exclaimKey, 2, 4, 1, 1);

        deleteKey = toolKey(R.drawable.ic_backspace, R.string.big_delete, cell);
        bindDeleteKey(deleteKey);
        grid.add(deleteKey, 5, 4, 1, 1);

        nextKey = toolKey(R.drawable.ic_layout_cycle, 0, cell);
        nextKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSecondaryContainer), 14));
        nextKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer));
        nextKey.setOnClickListener(v -> nextLayout());
        // Held: every layout to pick from, and another keyboard.
        nextKey.setOnLongClickListener(v -> {
            openMenu();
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
        grid.add(space, 2, 5, 2, 1);

        grid.add(markKey(",", cell), 1, 5, 1, 1);
        grid.add(markKey(".", cell), 4, 5, 1, 1);

        sendKey = toolKey(R.drawable.ic_enter, R.string.big_send, cell);
        sendKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorPrimaryContainer), 14));
        sendKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer));
        sendKey.setOnClickListener(v -> {
            closeExtras();
            host.pressEnter();
        });
        grid.add(sendKey, 5, 5, 1, 1);

        // --- "Don't suggest «word»?" over the Speak screen's two top rows ----
        topRowsHeight = Math.round(2 * cell + 6 * dp);
        speakHide = new LinearLayout(ctx);
        speakHide.setOrientation(LinearLayout.VERTICAL);
        speakHide.setGravity(Gravity.CENTER_VERTICAL);
        speakHide.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 16));
        int hp = Math.round(10 * dp);
        speakHide.setPadding(hp, hp, hp, hp);
        speakHide.setClickable(true);
        speakHide.setVisibility(GONE);
        speakHideQuestion = new TextView(ctx);
        speakHideQuestion.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        speakHideQuestion.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurface));
        speakHideQuestion.setGravity(Gravity.CENTER);
        speakHide.addView(speakHideQuestion, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout hideRow = new LinearLayout(ctx);
        hideRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView speakRemove = textKey(getResources().getString(R.string.suggest_hide_remove),
                colorAttr(com.google.android.material.R.attr.colorErrorContainer),
                colorAttr(com.google.android.material.R.attr.colorOnErrorContainer), cell * 0.30f, false);
        speakRemove.setOnClickListener(v -> {
            String w = hideWord;
            closeSpeakHide();
            if (w != null) host.hideSuggestion(w);
        });
        hideRow.addView(speakRemove, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        TextView speakKeep = textKey(getResources().getString(R.string.suggest_hide_keep),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.30f, false);
        speakKeep.setOnClickListener(v -> closeSpeakHide());
        LinearLayout.LayoutParams skl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        skl.setMarginStart(Math.round(6 * dp));
        hideRow.addView(speakKeep, skl);
        speakHide.addView(hideRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Math.round(cell * 0.9f)));
        addView(speakHide, new LayoutParams(LayoutParams.MATCH_PARENT, topRowsHeight, Gravity.TOP));

        // --- Letters, numbers and symbols -------------------------------------
        board = new Board(ctx);
        board.setVisibility(GONE);
        addView(board, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- E-mail fields: the endings after the @, over the letters ----------
        domainStripHeight = Math.round(46 * dp);
        domainScroll = new android.widget.HorizontalScrollView(ctx);
        domainScroll.setHorizontalScrollBarEnabled(false);
        domainScroll.setVisibility(GONE);
        domainStrip = new LinearLayout(ctx);
        domainStrip.setOrientation(LinearLayout.HORIZONTAL);
        domainStrip.setGravity(Gravity.CENTER_VERTICAL);
        domainScroll.addView(domainStrip, new android.widget.HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        addView(domainScroll, new LayoutParams(LayoutParams.MATCH_PARENT, domainStripHeight, Gravity.TOP));

        // --- Word suggestions over the letters: the board makes room for them --
        suggestHeight = Math.round(52 * dp);
        suggestBar = new LinearLayout(ctx);
        suggestBar.setOrientation(LinearLayout.HORIZONTAL);
        suggestBar.setVisibility(GONE);
        int sgap = Math.round(5 * dp);
        suggestBar.setPadding(sgap, 0, sgap, sgap);
        for (int i = 0; i < suggestKeys.length; i++) {
            final int slot = i;
            TextView key = textKey("", colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                    colorAttr(com.google.android.material.R.attr.colorOnSurface), 22 * dp, false);
            key.setOnClickListener(v -> {
                int index = slotIndex(slot);
                if (index < suggestWords.size()) host.pickSuggestion(suggestWords.get(index));
            });
            key.setOnLongClickListener(v -> {
                int index = slotIndex(slot);
                if (index >= suggestWords.size()) return false;
                showHideConfirm(suggestWords.get(index));
                return true;
            });
            hideAction(key, true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(sgap);
            suggestBar.addView(key, lp);
            suggestKeys[i] = key;
        }
        hideConfirm = new LinearLayout(ctx);
        hideConfirm.setOrientation(LinearLayout.HORIZONTAL);
        hideConfirm.setGravity(Gravity.CENTER_VERTICAL);
        hideConfirm.setVisibility(GONE);
        hideQuestion = new TextView(ctx);
        hideQuestion.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        hideQuestion.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurface));
        hideQuestion.setMaxLines(2);
        hideQuestion.setPadding(Math.round(10 * dp), 0, sgap, 0);
        hideConfirm.addView(hideQuestion, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f));
        TextView remove = textKey(getResources().getString(R.string.suggest_hide_remove),
                colorAttr(com.google.android.material.R.attr.colorErrorContainer),
                colorAttr(com.google.android.material.R.attr.colorOnErrorContainer), 18 * dp, false);
        remove.setOnClickListener(v -> {
            String w = hideWord;
            closeHideConfirm();
            if (w != null) host.hideSuggestion(w);
        });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        rl.setMarginStart(sgap);
        hideConfirm.addView(remove, rl);
        TextView keepKey = textKey(getResources().getString(R.string.suggest_hide_keep),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                colorAttr(com.google.android.material.R.attr.colorOnSurface), 18 * dp, false);
        keepKey.setOnClickListener(v -> closeHideConfirm());
        LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        kl.setMarginStart(sgap);
        hideConfirm.addView(keepKey, kl);
        suggestBar.addView(hideConfirm, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 3f));
        addView(suggestBar, new LayoutParams(LayoutParams.MATCH_PARENT, suggestHeight, Gravity.TOP));

        // --- Emoji ------------------------------------------------------------
        emojiPanel = new LinearLayout(ctx);
        emojiPanel.setOrientation(LinearLayout.VERTICAL);
        emojiPanel.setVisibility(GONE);
        int gap = Math.round(4 * dp);
        LinearLayout tabs = new LinearLayout(ctx);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        int tabHeight = Math.round(height * 0.15f);
        for (int i = 0; i < emojiTabs.length; i++) {
            final int category = i;
            TextView tab = new TextView(ctx);
            tab.setText(EmojiData.ICONS[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(tabHeight * 0.5f, 26 * dp));
            tab.setContentDescription(getResources().getString(EmojiData.NAMES[i]));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                closeExtras();
                showEmojiCategory(category);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(Math.round(3 * dp));
            tabs.addView(tab, lp);
            emojiTabs[i] = tab;
        }
        emojiPanel.addView(tabs, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, tabHeight));
        emojiScroll = new ScrollView(ctx);
        emojiScroll.setVerticalScrollBarEnabled(false);
        emojiGrid = new LinearLayout(ctx);
        emojiGrid.setOrientation(LinearLayout.VERTICAL);
        emojiScroll.addView(emojiGrid);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = gap;
        emojiPanel.addView(emojiScroll, scrollParams);
        // About three and a half rows show, so the list visibly scrolls.
        emojiCellHeight = Math.round(height * 0.62f / 3.5f);
        LinearLayout emojiBottom = new LinearLayout(ctx);
        emojiBottom.setOrientation(LinearLayout.HORIZONTAL);
        KeyView emojiNext = toolKey(R.drawable.ic_layout_cycle, R.string.big_speak, cell);
        emojiNext.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSecondaryContainer), 14));
        emojiNext.setColors(colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer));
        emojiNext.setContentDescription(getResources().getString(R.string.big_next_layout,
                getResources().getString(R.string.big_speak)) + ". " + getResources().getString(R.string.layout_hold_desc));
        emojiNext.setOnClickListener(v -> nextLayout());
        emojiNext.setOnLongClickListener(v -> {
            openMenu();
            return true;
        });
        TextView emojiSpace = textKey(getResources().getString(R.string.big_space),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest),
                colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant), cell * 0.28f, false);
        emojiSpace.setContentDescription(getResources().getString(R.string.big_space_desc));
        emojiSpace.setOnClickListener(v -> {
            closeExtras();
            host.type(" ");
        });
        emojiSpace.setOnLongClickListener(v -> {
            closeExtras();
            host.openSettings();
            return true;
        });
        KeyView emojiBack = toolKey(R.drawable.ic_backspace, 0, cell);
        bindDeleteKey(emojiBack);
        KeyView emojiEnter = toolKey(R.drawable.ic_enter, 0, cell);
        emojiEnter.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorPrimaryContainer), 14));
        emojiEnter.setColors(colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer));
        emojiEnter.setContentDescription(getResources().getString(R.string.ime_enter));
        emojiEnter.setOnClickListener(v -> {
            closeExtras();
            host.pressEnter();
        });
        float[] bottomWeights = {2.1f, 4.6f, 1.5f, 1.7f};
        View[] bottomKeys = {emojiNext, emojiSpace, emojiBack, emojiEnter};
        for (int i = 0; i < bottomKeys.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, bottomWeights[i]);
            if (i > 0) lp.setMarginStart(gap);
            emojiBottom.addView(bottomKeys[i], lp);
        }
        LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(height * 0.2f));
        bottomParams.topMargin = gap;
        emojiPanel.addView(emojiBottom, bottomParams);
        addView(emojiPanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- The layout menu (hold the corner key) ------------------------------
        menu = new LinearLayout(ctx);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setBackgroundColor(colorAttr(com.google.android.material.R.attr.colorSurface));
        menu.setClickable(true);
        menu.setVisibility(GONE);
        TextView menuTitle = new TextView(ctx);
        menuTitle.setText(R.string.big_menu_title);
        menuTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        menuTitle.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
        menuTitle.setPadding(Math.round(4 * dp), 0, 0, Math.round(4 * dp));
        menu.addView(menuTitle);
        String[] icons = {"🎤", getResources().getString(R.string.ime_layout_letters_short),
                getResources().getString(R.string.ime_layout_numbers_short),
                getResources().getString(R.string.big_layout_symbols_short), "😊", "⌨"};
        int[] names = {R.string.big_speak, R.string.layout_name_letters, R.string.layout_name_numbers,
                R.string.layout_name_symbols, R.string.layout_name_emoji, R.string.layout_other_keyboard};
        for (int row = 0; row < 3; row++) {
            LinearLayout line = new LinearLayout(ctx);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int col = 0; col < 2; col++) {
                final int i = row * 2 + col;
                TextView tile = textKey(icons[i] + "\n" + getResources().getString(names[i]), 0, 0, cell * 0.36f, true);
                tile.setTypeface(Typeface.DEFAULT_BOLD);
                tile.setOnClickListener(v -> pickFromMenu(MENU_LAYOUTS[i]));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) lp.setMarginStart(gap);
                line.addView(tile, lp);
                menuTiles[i] = tile;
            }
            LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            if (row > 0) lineParams.topMargin = gap;
            menu.addView(line, lineParams);
        }
        TextView menuCancel = textKey(getResources().getString(R.string.layout_menu_cancel),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh),
                colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.32f, false);
        menuCancel.setOnClickListener(v -> menu.setVisibility(GONE));
        LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(cell * 0.85f));
        cancelParams.topMargin = gap;
        menu.addView(menuCancel, cancelParams);
        addView(menu, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- The clipboard list, over the speak screen -----------------------
        clipPanel = new LinearLayout(ctx);
        clipPanel.setOrientation(LinearLayout.VERTICAL);
        clipPanel.setBackgroundColor(colorAttr(com.google.android.material.R.attr.colorSurface));
        clipPanel.setClickable(true);
        clipPanel.setVisibility(GONE);
        clipTitle = new TextView(ctx);
        clipTitle.setText(R.string.big_clip_title);
        clipTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        clipTitle.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
        clipTitle.setPadding(Math.round(4 * dp), 0, 0, Math.round(6 * dp));
        clipPanel.addView(clipTitle);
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
        // Back, and Clear all (asked first, with the number of copies).
        clipBar = new LinearLayout(ctx);
        TextView back = textKey(getResources().getString(R.string.big_clip_back),
                colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), cell * 0.32f, false);
        back.setOnClickListener(v -> showClipboard(false));
        clipBar.addView(back, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 2f));
        clipClear = textKey(getResources().getString(R.string.clipboard_clear_all),
                colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh),
                colorAttr(com.google.android.material.R.attr.colorOnSurface), cell * 0.28f, false);
        clipClear.setOnClickListener(v -> askClearClipboard(true));
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        clearParams.setMarginStart(Math.round(6 * dp));
        clipBar.addView(clipClear, clearParams);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(cell));
        barParams.topMargin = Math.round(6 * dp);
        clipPanel.addView(clipBar, barParams);

        clipConfirmBar = new LinearLayout(ctx);
        TextView keep = textKey(getResources().getString(android.R.string.cancel),
                colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), cell * 0.32f, false);
        keep.setOnClickListener(v -> askClearClipboard(false));
        clipConfirmBar.addView(keep, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        TextView clearAll = textKey(getResources().getString(R.string.clipboard_confirm_delete),
                colorAttr(androidx.appcompat.R.attr.colorError),
                colorAttr(com.google.android.material.R.attr.colorOnError), cell * 0.32f, false);
        clearAll.setOnClickListener(v -> {
            ClipboardHistory.clear(getContext());
            askClearClipboard(false);
            fillClipboard();
        });
        LinearLayout.LayoutParams clearAllParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        clearAllParams.setMarginStart(Math.round(6 * dp));
        clipConfirmBar.addView(clearAll, clearAllParams);
        clipConfirmBar.setVisibility(GONE);
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(cell));
        confirmParams.topMargin = Math.round(6 * dp);
        clipPanel.addView(clipConfirmBar, confirmParams);
        addView(clipPanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // --- Auto Fix A/B (debug mode), over the speak screen ----------------
        abScroll = new ScrollView(ctx);
        abScroll.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSecondaryContainer), 20));
        abScroll.setClickable(true);
        abScroll.setVisibility(GONE);
        abContent = new LinearLayout(ctx);
        abContent.setOrientation(LinearLayout.VERTICAL);
        int abPad = Math.round(10 * dp);
        abContent.setPadding(abPad, abPad, abPad, abPad);
        abScroll.addView(abContent, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        addView(abScroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        reader = new ReadAloud(ctx, locale, host::ic, new ReadAloud.Listener() {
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

        refreshSpeak();
        updateNextLabel();
    }

    // --- What the service shows ----------------------------------------------

    /** Shows a layout: the speak screen or one of the boards. */
    /** The letters' rows: in an e-mail field, @ . .com in place of comma and space. */
    private String[][] lettersRows() {
        if (!email) return letterRows;
        String[][] rows = new String[letterRows.length][];
        for (int i = 0; i < letterRows.length - 1; i++) rows[i] = letterRows[i];
        rows[rows.length - 1] = EMAIL_BOTTOM_ROW;
        return rows;
    }

    /**
     * An e-mail address field (or not): the reply keys show the user's and
     * remembered addresses, the emoji keys @ . .com .fr, ? and ! become - and
     * _, Speak says "Say the address", and the letters get @ . .com and the
     * endings strip. Everything stays in its place.
     */
    /** A phone number field (or not): the number pad's comma becomes + there. */
    void setPhoneMode(boolean on) {
        if (phone == on) return;
        phone = on;
        if (layout == NUMBERS) board.setRows(numberRows());
    }

    private String[][] numberRows() {
        String[][] rows = phone ? PHONE_ROWS : NUMBER_ROWS;
        if (pasteOffer == null) return rows;
        String[][] out = new String[rows.length][];
        for (int r = 0; r < rows.length; r++) {
            out[r] = rows[r].clone();
            for (int k = 0; k < out[r].length; k++) if (K_SPACE.equals(out[r][k])) out[r][k] = K_PASTE;
        }
        return out;
    }

    /**
     * A freshly copied code to offer ({@code label}, such as "📋 482 913" or
     * "📋 ***"), or none (null): the number pad's space key becomes a key
     * that pastes it (held, it still types a space).
     */
    void setPasteOffer(String label) {
        if (java.util.Objects.equals(pasteOffer, label)) return;
        pasteOffer = label;
        if (layout == NUMBERS) board.setRows(numberRows());
    }

    /**
     * A freshly copied e-mail address to offer first in e-mail fields (the
     * Speak screen's first address key, the first chip over the letters),
     * shown as {@code label}; null for none.
     */
    void setClipEmail(String address, String label) {
        if (java.util.Objects.equals(clipEmail, address) && java.util.Objects.equals(clipEmailLabel, label)) return;
        clipEmail = address;
        clipEmailLabel = label;
        if (email) {
            setEmailMode(true);
            refreshEmail();
        }
    }

    void setEmailMode(boolean on) {
        email = on;
        speakSuggest = false;
        speakWords.clear();
        closeSpeakHide();
        placeTopRight();
        addressTexts.clear();
        if (on) {
            // No address of your own yet: the first key sets it (in Settings).
            if (EmailAddresses.load(getContext()).mine.isEmpty()) addressTexts.add(SET_EMAIL);
            for (String a : EmailAddresses.forKeys(getContext())) {
                if (addressTexts.size() < replyKeys.size()) addressTexts.add(a);
            }
            // A freshly copied address comes first.
            if (clipEmail != null) {
                addressTexts.removeIf(a -> a.equalsIgnoreCase(clipEmail));
                addressTexts.add(0, clipEmail);
                while (addressTexts.size() > replyKeys.size()) addressTexts.remove(addressTexts.size() - 1);
            }
        }
        for (int i = 0; i < replyKeys.size(); i++) {
            TextView key = replyKeys.get(i);
            if (!on) {
                showReply(i);
                continue;
            }
            String a = i < addressTexts.size() ? addressTexts.get(i) : null;
            if (SET_EMAIL.equals(a)) {
                key.setEnabled(true);
                key.setAlpha(1f);
                key.setText(getResources().getString(R.string.email_set_yours));
                key.setContentDescription(getResources().getString(R.string.email_set_yours));
                key.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorTertiaryContainer), 20));
                key.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnTertiaryContainer));
                continue;
            }
            key.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer));
            key.setEnabled(a != null);
            key.setAlpha(a != null ? 1f : 0.35f);
            boolean copied = a != null && a.equals(clipEmail);
            key.setText(a == null ? "" : !copied ? addressLabel(a)
                    : ClipOffer.MASK.equals(clipEmailLabel) ? ClipOffer.MASK
                    : android.text.TextUtils.concat("📋 ", addressLabel(a)));
            key.setContentDescription(a == null ? "" : a);
            boolean mine = a != null && EmailAddresses.isMine(getContext(), a);
            key.setBackground(keyBackground(colorAttr(mine
                    ? com.google.android.material.R.attr.colorPrimaryContainer
                    : com.google.android.material.R.attr.colorSecondaryContainer), 20));
        }
        for (int i = 0; i < emojiKeys.size(); i++) {
            emojiKeys.get(i).setText(on && i < EMAIL_KEYS.length ? EMAIL_KEYS[i] : emojiTexts.get(i));
        }
        questionKey.setLabel(on ? "-" : "?");
        exclaimKey.setLabel(on ? "_" : "!");
        if (layout == LETTERS) board.setRows(lettersRows());
        placeDomainStrip();
        refreshEmail();
        refreshAutoCapital();
    }

    /** Letters: shift on by itself at the start of the text and of each sentence. */
    void refreshAutoCapital() {
        if (layout == LETTERS) board.autoShift(host.autoCapital());
    }

    /** "jean.dupont" over a smaller "@gmail.com". */
    private CharSequence addressLabel(String address) {
        int at = address.indexOf('@');
        if (at < 0) return address;
        android.text.SpannableStringBuilder s = new android.text.SpannableStringBuilder(address.substring(0, at));
        s.append('\n');
        int start = s.length();
        s.append(address.substring(at));
        s.setSpan(new android.text.style.RelativeSizeSpan(0.78f), start, s.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return s;
    }

    /** The best suggestion goes in the middle key, the next two on its sides. */
    private static int slotIndex(int slot) {
        return slot == 1 ? 0 : slot == 0 ? 1 : 2;
    }

    /**
     * The word suggestions for what's being typed on the letters, best first
     * ({@code fixes}: those that fix a slip, marked with a line under them).
     * An empty list hides the bar.
     */
    void setSuggestions(List<String> words, List<Boolean> fixes) {
        // Typing on: the question about a word no longer shown goes away.
        if (hideWord != null && !words.equals(suggestWords)) closeHideConfirm();
        suggestWords.clear();
        suggestWords.addAll(words);
        for (int slot = 0; slot < suggestKeys.length; slot++) {
            int index = slotIndex(slot);
            TextView key = suggestKeys[slot];
            boolean has = index < words.size();
            key.setText(has ? words.get(index) : "");
            key.setEnabled(has);
            boolean fix = has && index < fixes.size() && fixes.get(index);
            key.setContentDescription(has ? suggestionDescription(words.get(index), fix) : "");
            int bg = colorAttr(slot == 1 && has
                    ? com.google.android.material.R.attr.colorSecondaryContainer
                    : com.google.android.material.R.attr.colorSurfaceContainerHighest);
            key.setBackground(fix ? fixBackground(bg) : keyBackground(bg, 14));
            key.setTextColor(colorAttr(slot == 1 && has
                    ? com.google.android.material.R.attr.colorOnSecondaryContainer
                    : com.google.android.material.R.attr.colorOnSurface));
        }
        placeDomainStrip();
    }

    private void showHideConfirm(String word) {
        hideWord = word;
        hideQuestion.setText(getResources().getString(R.string.suggest_hide_question, word));
        for (TextView k : suggestKeys) k.setVisibility(GONE);
        hideConfirm.setVisibility(VISIBLE);
    }

    private void closeHideConfirm() {
        hideWord = null;
        hideConfirm.setVisibility(GONE);
        for (TextView k : suggestKeys) k.setVisibility(VISIBLE);
    }

    /** TalkBack: "Suggestion: maison", or "Fix: maison" for one that fixes a slip. */
    private String suggestionDescription(String word, boolean fix) {
        return getResources().getString(fix ? R.string.suggest_fix_desc : R.string.suggest_desc, word);
    }

    /** TalkBack names the hold on a suggestion "Don't suggest" (none on a quick reply). */
    private void hideAction(View key, boolean on) {
        androidx.core.view.ViewCompat.replaceAccessibilityAction(key,
                androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
                on ? getResources().getString(R.string.suggest_hide_action) : null, null);
    }

    /** Reply key {@code i} as a quick reply again. */
    private void showReply(int i) {
        TextView key = replyKeys.get(i);
        hideAction(key, false);
        key.setTextColor(colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer));
        key.setText(replyTexts.get(i));
        key.setContentDescription(replyTexts.get(i));
        key.setEnabled(true);
        key.setAlpha(1f);
        key.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSecondaryContainer), 20));
    }

    /**
     * The Speak screen's reply keys: suggestions mid-sentence (best first:
     * the five reply keys, then a 6th beside Read without EN / MULTI), the
     * quick replies again for an empty list. In e-mail mode they keep the
     * addresses. {@code fixes}: other words for a misheard one.
     */
    void setSpeakSuggestions(List<String> words, List<Boolean> fixes) {
        if (email) return;
        if (hideWord != null && speakHide.getVisibility() == VISIBLE && !words.equals(speakWords)) closeSpeakHide();
        if (words.isEmpty()) {
            if (speakSuggest) {
                speakSuggest = false;
                speakWords.clear();
                for (int i = 0; i < replyKeys.size(); i++) showReply(i);
                placeTopRight();
            }
            return;
        }
        speakSuggest = true;
        speakWords.clear();
        speakWords.addAll(words);
        List<TextView> keys = new ArrayList<>(replyKeys);
        keys.add(sixthKey);
        for (int i = 0; i < keys.size(); i++) {
            TextView key = keys.get(i);
            boolean has = i < words.size();
            key.setText(has ? words.get(i) : "");
            boolean fixDesc = has && i < fixes.size() && fixes.get(i);
            key.setContentDescription(has ? suggestionDescription(words.get(i), fixDesc) : "");
            hideAction(key, has);
            key.setEnabled(has);
            key.setAlpha(has ? 1f : 0.4f);
            int bg = colorAttr(i == 0 && has ? com.google.android.material.R.attr.colorSecondaryContainer
                    : com.google.android.material.R.attr.colorSurfaceContainerHighest);
            boolean fix = has && i < fixes.size() && fixes.get(i);
            key.setBackground(fix ? fixBackground(bg) : keyBackground(bg, 20));
            key.setTextColor(colorAttr(i == 0 && has ? com.google.android.material.R.attr.colorOnSecondaryContainer
                    : com.google.android.material.R.attr.colorOnSurface));
        }
        placeTopRight();
    }

    private void showSpeakHide(String word) {
        hideWord = word;
        speakHideQuestion.setText(getResources().getString(R.string.suggest_hide_question, word));
        speakHide.setVisibility(VISIBLE);
    }

    private void closeSpeakHide() {
        if (speakHide.getVisibility() == VISIBLE) hideWord = null;
        speakHide.setVisibility(GONE);
    }

    /**
     * The "Add to my words?" strip lives over the keys: over the Speak
     * screen's two top rows, or as one row in the suggestion bar's place
     * over the boards (which make room for it). The keyboard never grows.
     */
    void setOfferStrip(FixOfferStrip strip) {
        offerStrip = strip;
        addView(strip, new LayoutParams(LayoutParams.MATCH_PARENT, topRowsHeight, Gravity.TOP));
        strip.setOnShown(this::placeOffer);
        placeOffer();
    }

    private void placeOffer() {
        if (offerStrip == null) return;
        boolean voice = layout == VOICE;
        offerStrip.setRow(!voice);
        LayoutParams lp = (LayoutParams) offerStrip.getLayoutParams();
        int h = voice ? topRowsHeight : suggestHeight;
        if (lp.height != h) {
            lp.height = h;
            offerStrip.setLayoutParams(lp);
        }
        offerStrip.bringToFront();
        placeDomainStrip();
    }

    private boolean offerShown() {
        return offerStrip != null && offerStrip.getVisibility() == VISIBLE;
    }

    /** A key with a line along its bottom: the suggestion fixes a slip. */
    private Drawable fixBackground(int bg) {
        GradientDrawable line = new GradientDrawable();
        line.setColor(colorAttr(androidx.appcompat.R.attr.colorError));
        line.setCornerRadius(2 * dp);
        android.graphics.drawable.LayerDrawable layers =
                new android.graphics.drawable.LayerDrawable(new Drawable[]{keyBackground(bg, 14), line});
        int inset = Math.round(14 * dp);
        layers.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        layers.setLayerHeight(1, Math.round(3 * dp));
        layers.setLayerInset(1, inset, 0, inset, 0);
        return layers;
    }

    /**
     * Over the letters: the e-mail endings strip in e-mail mode, else the
     * word suggestions while there are some. The board makes room for them,
     * so the keyboard keeps its height.
     */
    private void placeDomainStrip() {
        boolean shown = email && layout == LETTERS;
        boolean suggest = !email && layout == LETTERS && !suggestWords.isEmpty();
        boolean offer = offerShown() && layout != VOICE && layout != EMOJI;
        domainScroll.setVisibility(shown ? VISIBLE : GONE);
        suggestBar.setVisibility(suggest ? VISIBLE : GONE);
        LayoutParams lp = (LayoutParams) board.getLayoutParams();
        int top = shown ? domainStripHeight : (suggest || offer) ? suggestHeight : 0;
        if (lp.topMargin != top) {
            lp.topMargin = top;
            board.setLayoutParams(lp);
        }
    }

    /**
     * In e-mail mode, after any change: the check of the address being
     * written (for the Speak key) and, on the letters, the endings that fit
     * what follows the @, or the check when none does.
     */
    void refreshEmail() {
        if (!email) return;
        InputConnection ic = host.ic();
        CharSequence before = ic == null ? null : ic.getTextBeforeCursor(120, 0);
        EmailAddresses.Check check = EmailAddresses.check(before);
        String checkText = checkText(check);
        emailNote = checkText != null ? checkText : getResources().getString(R.string.email_say);
        if (layout == VOICE) refreshSpeak();
        if (layout != LETTERS) return;
        domainStrip.removeAllViews();
        String part = EmailAddresses.domainPart(before);
        List<String> domains = EmailAddresses.domainsFor(part);
        int pad = Math.round(14 * dp);
        int gap = Math.round(6 * dp);
        if (domains.isEmpty() && clipEmail != null) {
            // A freshly copied address, first: one tap writes it.
            TextView chip = textKey(clipEmailLabel != null ? clipEmailLabel : "📋 " + clipEmail,
                    colorAttr(com.google.android.material.R.attr.colorPrimaryContainer),
                    colorAttr(com.google.android.material.R.attr.colorOnPrimaryContainer), 18 * dp, false);
            chip.setPadding(pad, 0, pad, 0);
            chip.setOnClickListener(v -> {
                host.pasteClipEmail();
                refreshEmail();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, domainStripHeight - gap);
            lp.setMarginEnd(gap);
            domainStrip.addView(chip, lp);
        }
        if (domains.isEmpty()) {
            TextView msg = new TextView(getContext());
            msg.setText(checkText != null ? checkText : getResources().getString(R.string.email_chips_hint));
            msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            msg.setTextColor(colorAttr(check == EmailAddresses.Check.OK
                    ? androidx.appcompat.R.attr.colorPrimary
                    : com.google.android.material.R.attr.colorOnSurfaceVariant));
            msg.setPadding(pad, 0, pad, 0);
            domainStrip.addView(msg);
            return;
        }
        for (String d : domains) {
            TextView chip = textKey("@" + d, colorAttr(com.google.android.material.R.attr.colorSecondaryContainer),
                    colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer), 18 * dp, false);
            chip.setPadding(pad, 0, pad, 0);
            chip.setOnClickListener(v -> {
                InputConnection now = host.ic();
                if (now == null) return;
                String typed = EmailAddresses.domainPart(now.getTextBeforeCursor(120, 0));
                if (typed == null) return;
                host.replaceBefore(typed.length(), d);
                refreshEmail();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, domainStripHeight - gap);
            lp.setMarginEnd(gap);
            domainStrip.addView(chip, lp);
        }
    }

    private String checkText(EmailAddresses.Check check) {
        switch (check) {
            case OK: return getResources().getString(R.string.email_check_ok);
            case NO_AT: return getResources().getString(R.string.email_check_no_at);
            case NO_END: return getResources().getString(R.string.email_check_no_end);
            default: return null;
        }
    }

    void show(int mode) {
        if (mode != LETTERS && mode != NUMBERS && mode != SYMBOLS && mode != EMOJI) mode = VOICE;
        if (mode != VOICE) {
            showClipboard(false);
            stopRead();
        }
        menu.setVisibility(GONE);
        layout = mode;
        boolean onBoard = mode == LETTERS || mode == NUMBERS || mode == SYMBOLS;
        grid.setVisibility(mode == VOICE ? VISIBLE : GONE);
        board.setVisibility(onBoard ? VISIBLE : GONE);
        emojiPanel.setVisibility(mode == EMOJI ? VISIBLE : GONE);
        symbolPage = 0;
        if (onBoard) board.setRows(mode == LETTERS ? lettersRows() : mode == NUMBERS ? numberRows() : SYMBOL_ROWS);
        else board.cancel();
        if (mode != VOICE) closeSpeakHide();
        placeDomainStrip();
        placeOffer();
        if (email) refreshEmail();
        if (mode == EMOJI && emojiCategory < 0) showEmojiCategory(0);
        updateNextLabel();
        refreshAutoCapital();
    }

    /** The emoji of one category, six big ones a row. */
    private void showEmojiCategory(int category) {
        emojiCategory = category;
        for (int i = 0; i < emojiTabs.length; i++) {
            boolean on = i == category;
            emojiTabs[i].setBackground(keyBackground(on
                    ? colorAttr(com.google.android.material.R.attr.colorSecondaryContainer)
                    : colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 10));
            emojiTabs[i].setSelected(on);
        }
        emojiGrid.removeAllViews();
        String[] list = EmojiData.EMOJI[category];
        int gap = Math.round(3 * dp);
        for (int start = 0; start < list.length; start += 6) {
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 6; c++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) lp.setMarginStart(gap);
                if (start + c >= list.length) {
                    row.addView(new View(getContext()), lp);
                    continue;
                }
                String emoji = list[start + c];
                TextView cellView = new TextView(getContext());
                cellView.setText(emoji);
                cellView.setGravity(Gravity.CENTER);
                cellView.setTextSize(TypedValue.COMPLEX_UNIT_PX, emojiCellHeight * 0.55f);
                cellView.setBackground(keyBackground(
                        colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest), 12));
                cellView.setClickable(true);
                cellView.setFocusable(true);
                cellView.setOnClickListener(v -> {
                    closeExtras();
                    host.typeEmoji(emoji);
                });
                row.addView(cellView, lp);
            }
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, emojiCellHeight);
            if (start > 0) rowParams.topMargin = gap;
            emojiGrid.addView(row, rowParams);
        }
        emojiScroll.scrollTo(0, 0);
    }

    /** Holding the corner key: the layouts in big tiles, the one shown lit. */
    private void openMenu() {
        closeExtras();
        stopRead();
        board.cancel();
        for (int i = 0; i < menuTiles.length; i++) {
            boolean current = MENU_LAYOUTS[i] == layout;
            boolean other = MENU_LAYOUTS[i] < 0;
            menuTiles[i].setBackground(keyBackground(current
                    ? colorAttr(com.google.android.material.R.attr.colorSecondaryContainer)
                    : other ? colorAttr(com.google.android.material.R.attr.colorTertiaryContainer)
                    : colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHighest), 16));
            menuTiles[i].setTextColor(current
                    ? colorAttr(com.google.android.material.R.attr.colorOnSecondaryContainer)
                    : other ? colorAttr(com.google.android.material.R.attr.colorOnTertiaryContainer)
                    : colorAttr(com.google.android.material.R.attr.colorOnSurface));
            menuTiles[i].setSelected(current);
        }
        menu.setVisibility(VISIBLE);
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
    }

    private void pickFromMenu(int mode) {
        menu.setVisibility(GONE);
        if (mode < 0) host.switchKeyboard();
        else host.switchLayout(mode);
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
        modelOffered = offered;
        placeTopRight();
        styleModelHalf(modelEnglish, english);
        styleModelHalf(modelMulti, !english);
        modelKey.setContentDescription(getResources().getString(english
                ? R.string.big_model_english : R.string.big_model_multi)
                + " " + getResources().getString(R.string.ime_model_hold_desc));
        modelKey.setEnabled(enabled);
        modelKey.setAlpha(enabled ? 1f : 0.5f);
    }

    /**
     * Auto Fix: shown while a language model is imported, a spinner while it
     * works, greyed out while it can't be used (recording, a clean text…).
     */
    void setFixKey(boolean available, boolean busy, boolean enabled) {
        if (fixOffered != available) {
            fixOffered = available;
            fixKey.setVisibility(available ? VISIBLE : GONE);
            grid.move(clipKey, 4, 2, 1, available ? 1 : 2);
        }
        fixKey.setBusy(busy);
        fixKey.setEnabled(enabled);
        fixKey.setAlpha(enabled || busy ? 1f : 0.4f);
    }

    /**
     * The 6th reply's place: EN / MULTI and Read side by side, or Read across
     * both cells with one voice model installed.
     */
    private void placeTopRight() {
        // 0: Read in two cells; 1: EN / MULTI and Read; 2: a 6th suggestion and Read.
        int placement = modelOffered ? 1 : speakSuggest ? 2 : 0;
        if (placement == topRightPlaced) return;
        topRightPlaced = placement;
        sixthKey.setVisibility(placement == 2 ? VISIBLE : GONE);
        boolean both = modelOffered;
        modelKey.setVisibility(modelOffered ? VISIBLE : GONE);
        // One cell: EN over MULTI; two: side by side.
        modelKey.setOrientation(both ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams en = both
                ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        LinearLayout.LayoutParams multi = both
                ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.4f);
        int inset = Math.round(5 * dp);
        if (both) multi.topMargin = inset;
        else multi.setMarginStart(inset);
        modelEnglish.setLayoutParams(en);
        modelMulti.setLayoutParams(multi);
        grid.move(modelKey, 4, 1, both ? 1 : 2, 1);
        boolean narrow = placement != 0;
        grid.move(readKey, narrow ? 5 : 4, 1, narrow ? 1 : 2, 1);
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
        menu.setVisibility(GONE);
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
                icon = R.drawable.ic_stop;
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
                note = speakNote != null || !email ? speakNote : emailNote;
                break;
        }
        sayKey.setBackground(keyBackground(bg, 18));
        sayKey.setColors(fg);
        sayKey.set(icon, label, note);
        sayKey.setBusy(busy);
        sayKey.setContentDescription(note == null ? label : label + ". " + note);
        sayKey.setLevel(listening() ? Math.max(0f, sayKey.level) : -1f);
    }

    private boolean listening() {
        return speakState == SPEAK_LISTENING || speakState == SPEAK_EDIT_LISTENING;
    }

    /** The mic level (0..1) while recording: a glow on the Speak key. */
    void setMicLevel(float level) {
        if (listening()) sayKey.setLevel(level);
    }

    private CharSequence quoted(CharSequence text) {
        if (text == null || text.length() == 0) return null;
        return getResources().getString(R.string.ime_voice_edit_quoted, text);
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
            if (email && "?".equals(mark)) host.type("-");
            else if (email && "!".equals(mark)) host.type("_");
            else host.punctuation(mark);
            if (email) refreshEmail();
        });
        if (".".equals(mark)) {
            // Held: ! ? ; : … ' " -.
            key.setContentDescription(getResources().getString(R.string.ime_dot));
            key.setCornerHint(getResources().getString(R.string.ime_dot_more));
            key.setOnLongClickListener(v -> {
                closeExtras();
                stopRead();
                host.punctuationMenu(v);
                return true;
            });
        }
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
        if (mode == SYMBOLS) return EMOJI;
        return VOICE;
    }

    /** The corner key says where it goes next: ABC, 123, @#€, 😊 or Speak. */
    private String nextLabel() {
        switch (nextOf(layout)) {
            case LETTERS: return getResources().getString(R.string.ime_layout_letters_short);
            case NUMBERS: return getResources().getString(R.string.ime_layout_numbers_short);
            case SYMBOLS: return getResources().getString(R.string.big_layout_symbols_short);
            case EMOJI: return "😊";
            default: return getResources().getString(R.string.big_speak);
        }
    }

    private void updateNextLabel() {
        nextKey.setLabel(nextLabel());
        nextKey.setContentDescription(getResources().getString(R.string.big_next_layout, nextLabel())
                + ". " + getResources().getString(R.string.layout_hold_desc));
        board.invalidate();
    }

    /** Closes the clipboard list: a key was used. */
    private void closeExtras() {
        showClipboard(false);
        host.anyKey();
    }

    // --- Delete: tap a letter, hold to delete word by word ------------------

    /** True while the delete key is the Cancel key (a recording is running). */
    private boolean cancelFace;

    /**
     * While recording (a dictation, or a voice edit's instruction), the delete
     * key becomes Cancel: one tap throws the recording away. Speak still stops
     * it and writes.
     */
    // Removing DeleteHold's touch listener; the click listener serves every activation.
    @SuppressLint("ClickableViewAccessibility")
    void setRecording(boolean recording) {
        if (recording == cancelFace) return;
        cancelFace = recording;
        if (recording) {
            deleteKey.setOnTouchListener(null);
            deleteKey.setPressed(false);
            deleteKey.set(R.drawable.ic_close, getResources().getString(R.string.big_cancel_recording), null);
            deleteKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorErrorContainer), 14));
            deleteKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnErrorContainer));
            deleteKey.setContentDescription(getResources().getString(R.string.ime_cancel_recording));
            deleteKey.setOnClickListener(v -> {
                closeExtras();
                host.cancelRecording();
            });
        } else {
            deleteKey.set(R.drawable.ic_backspace, getResources().getString(R.string.big_delete), null);
            deleteKey.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 14));
            deleteKey.setColors(colorAttr(com.google.android.material.R.attr.colorOnSurface));
            bindDeleteKey(deleteKey);
        }
    }

    private void bindDeleteKey(KeyView key) {
        DeleteHold.attach(key, deleteRepeat, new DeleteHold.Actions() {
            @Override
            public void touched() {
                closeExtras();
                stopRead();
            }

            @Override
            public void letter() {
                host.deleteBackward();
            }

            @Override
            public void word() {
                host.deleteWord();
            }
        });
        key.setContentDescription(getResources().getString(R.string.big_delete_desc));
    }

    // --- Clipboard list -------------------------------------------------------

    private void showClipboard(boolean show) {
        if (show == isClipboardShown()) return;
        if (show) {
            stopRead();
            if (speakState != SPEAK_IDLE) return; // keep the stop key reachable
            fillClipboard();
        }
        askClearClipboard(false);
        clipPanel.setVisibility(show ? VISIBLE : GONE);
        host.clipboardShown(show);
    }

    /** Clear all asks first: "Delete all N items?" with Cancel and Delete, in place of Back. */
    private void askClearClipboard(boolean ask) {
        int count = ClipboardHistory.load(getContext()).size();
        if (count == 0) ask = false;
        clipTitle.setText(ask ? getResources().getQuantityString(R.plurals.clipboard_clear_confirm, count, count)
                : getResources().getString(R.string.big_clip_title));
        clipTitle.setTextColor(colorAttr(ask ? com.google.android.material.R.attr.colorOnSurface
                : com.google.android.material.R.attr.colorOnSurfaceVariant));
        clipBar.setVisibility(ask ? GONE : VISIBLE);
        clipConfirmBar.setVisibility(ask ? VISIBLE : GONE);
    }

    /** The panel for the debug Auto Fix A/B mode (empty until {@link AbPanel} fills it). */
    ScrollView abPanelView() {
        return abScroll;
    }

    LinearLayout abPanelContent() {
        return abContent;
    }

    private void fillClipboard() {
        clipList.removeAllViews();
        List<String> items = ClipboardHistory.load(getContext());
        clipEmpty.setVisibility(items.isEmpty() ? VISIBLE : GONE);
        clipClear.setVisibility(items.isEmpty() ? INVISIBLE : VISIBLE);
        for (String item : items) {
            LinearLayout line = new LinearLayout(getContext());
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
            line.addView(row, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
            // A big ✕ of its own, a gap away from the copy: deletes this copy only.
            KeyView delete = new KeyView(getContext(), 0);
            delete.set(R.drawable.ic_close, null, null);
            delete.setContentDescription(getResources().getString(R.string.clipboard_delete));
            delete.setBackground(keyBackground(colorAttr(com.google.android.material.R.attr.colorSurfaceContainerHigh), 14));
            delete.setColors(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
            delete.setOnClickListener(v -> {
                ClipboardHistory.remove(getContext(), item);
                fillClipboard();
            });
            LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(
                    Math.round(64 * dp), LinearLayout.LayoutParams.MATCH_PARENT);
            deleteParams.setMarginStart(Math.round(10 * dp));
            line.addView(delete, deleteParams);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.bottomMargin = Math.round(6 * dp);
            clipList.addView(line, params);
        }
    }

    // --- Read aloud: the phone's own voice (TextToSpeech), word by word -------

    private final Runnable resetReadKey = this::resetReadKey;

    /** The Read key's name back after a short message ("Nothing to read"). */
    private void resetReadKey() {
        if (!reader.isReading()) styleReadKey(false, R.string.big_read);
    }

    private void read() {
        closeExtras();
        reader.toggle();
    }

    /** Stops reading (any key does). */
    void stopRead() {
        reader.stop();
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
        reader.shutdown();
        handler.removeCallbacksAndMessages(null);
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

        KeyView(Context c, float maxLabelPx) {
            super(c);
            this.maxLabelPx = maxLabelPx;
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            int p = Math.round(4 * dp);
            setPadding(p, p, p, p);
            setClickable(true);
            setFocusable(true);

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

        /** The mic level (0..1) as a glow behind the icon while listening; below 0: none. */
        private float level = -1f;
        private float shownLevel;
        private Paint levelPaint;

        void setLevel(float value) {
            if (value < 0) {
                if (level < 0) return;
                level = -1f;
                shownLevel = 0f;
            } else {
                level = Math.min(1f, value);
                // Up at once, down a little slower: easier to follow than raw jumps.
                shownLevel = level > shownLevel ? level : shownLevel * 0.6f + level * 0.4f;
                if (levelPaint == null) levelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            }
            setWillNotDraw(false);
            invalidate();
        }

        /** A small hint in the top-right corner (the full stop's "!?": it can be held). */
        private String cornerHint;
        private Paint cornerPaint;

        void setCornerHint(String hint) {
            cornerHint = hint;
            if (cornerPaint == null) {
                cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
                cornerPaint.setTypeface(Typeface.DEFAULT_BOLD);
                cornerPaint.setTextAlign(Paint.Align.RIGHT);
                cornerPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11,
                        getResources().getDisplayMetrics()));
                cornerPaint.setColor(colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant));
            }
            setWillNotDraw(false);
            invalidate();
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            if (level >= 0 && icon.getVisibility() == VISIBLE && icon.getWidth() > 0) {
                // Behind the icon: louder,
                // bigger, up to most of the key. The square root makes quiet speech show too.
                float cx = icon.getLeft() + icon.getWidth() / 2f;
                float cy = icon.getTop() + icon.getHeight() / 2f;
                float base = icon.getWidth() * 0.8f;
                float reach = Math.max(base, Math.min(getWidth(), getHeight()) * 0.55f);
                float boost = (float) Math.sqrt(shownLevel);
                float r = base + (reach - base) * boost;
                levelPaint.setColor(label.getCurrentTextColor());
                levelPaint.setAlpha((int) (60 + 110 * boost));
                canvas.drawCircle(cx, cy, r, levelPaint);
                levelPaint.setAlpha((int) (25 + 60 * boost));
                canvas.drawCircle(cx, cy, r * 1.3f, levelPaint);
            }
            super.dispatchDraw(canvas);
            if (cornerHint == null) return;
            canvas.drawText(cornerHint, getWidth() - 7 * dp, 6 * dp - cornerPaint.ascent(), cornerPaint);
        }

        void setColors(int fg) {
            icon.setImageTintList(ColorStateList.valueOf(fg));
            spinner.setIndeterminateTintList(ColorStateList.valueOf(fg));
            label.setTextColor(fg);
            note.setTextColor(fg);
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

        /** Moves a key to another place or size. */
        void move(View v, int col, int row, int cols, int rows) {
            Cell c = (Cell) v.getLayoutParams();
            if (c.col == col && c.row == row && c.cols == cols && c.rows == rows) return;
            v.setLayoutParams(new Cell(col, row, cols, rows));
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
        /** Shift double-tapped: capitals until it is tapped again. */
        private boolean capsLock;
        private long lastShiftTap;
        private String[] accents;
        private RectF[] accentRects;
        private int accent = -1;
        private boolean typedOnPress;
        private final float aim;
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF tmp = new RectF();
        /** Delete held: the word before the cursor, then one more every so often (Settings). */
        private boolean wordsDeleted;
        private final Runnable repeat = new Runnable() {
            @Override
            public void run() {
                wordsDeleted = true;
                host.deleteWord();
                handler.postDelayed(this, deleteRepeat);
            }
        };
        private final Runnable showAccents = this::openAccents;
        /** The space bar held: the settings, and the finger's lift types nothing. */
        private final Runnable openSettings = () -> {
            cancel();
            typedOnPress = false;
            host.openSettings();
        };
        /** The paste key held: the space it replaces, and the finger's lift does nothing. */
        private final Runnable pasteHeld = () -> {
            cancel();
            typedOnPress = false;
            host.type(" ");
        };
        /** The corner key held: the layout menu, and the finger's lift does nothing. */
        private final Runnable layoutMenu = () -> {
            cancel();
            typedOnPress = false;
            openMenu();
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
            capsLock = false;
            cancel();
            layoutKeys();
            invalidate();
        }

        /** Shift set by the text before the cursor (caps lock stays as it is). */
        void autoShift(boolean on) {
            if (capsLock || shift == on) return;
            shift = on;
            invalidate();
        }

        void cancel() {
            handler.removeCallbacks(repeat);
            handler.removeCallbacks(showAccents);
            handler.removeCallbacks(openSettings);
            handler.removeCallbacks(layoutMenu);
            handler.removeCallbacks(pasteHeld);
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
                        // As on the Speak screen: a tap is a letter (on lift), held is word by word.
                        wordsDeleted = false;
                        handler.postDelayed(repeat, DeleteHold.WORD_MS);
                    } else if (!liftToType && !v.equals(K_NEXT) && !v.equals(K_PASTE)
                            && !(layout == LETTERS && (v.equals(".") || v.equals(DOT_COM)))) {
                        // (The corner key, the letters' full stop and .com go on lift
                        // even here: held, they open the menu, the punctuation and
                        // the endings.)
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
                    boolean held = wordsDeleted;
                    cancel();
                    typedOnPress = false;
                    if (shown != null) {
                        if (chosen >= 0) {
                            // The letter typed on press gives way to the accent (or number).
                            if (pressed) host.deleteBackward();
                            String c = shown[chosen];
                            if (".".equals(v)) {
                                if (".".equals(c)) host.punctuation(".");
                                else host.typeMark(c);
                            } else if (DOT_COM.equals(v) || isDigit(c)) {
                                host.type(c);
                            } else {
                                typeLetter(c);
                            }
                        }
                    } else if (v.equals(K_BACK)) {
                        if (!held) host.deleteBackward();
                    } else if (!pressed) {
                        act(v);
                    }
                    performClick();
                    if (email && layout == LETTERS) refreshEmail();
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
            handler.removeCallbacks(layoutMenu);
            if (RustInputMethodService.ACCENTS.containsKey(values[r][k])
                    || (layout == LETTERS && (".".equals(values[r][k]) || DOT_COM.equals(values[r][k])))
                    || digitFor(r, k) != null || plusHold(r, k)) {
                // The phone's long-press time
                // (Settings → Accessibility → Touch & hold delay).
                handler.postDelayed(showAccents, android.view.ViewConfiguration.getLongPressTimeout());
            } else if (K_SPACE.equals(values[r][k])) {
                handler.postDelayed(openSettings, SETTINGS_HOLD_MS);
            } else if (K_PASTE.equals(values[r][k])) {
                handler.postDelayed(pasteHeld, android.view.ViewConfiguration.getLongPressTimeout());
            } else if (K_NEXT.equals(values[r][k])) {
                handler.postDelayed(layoutMenu, android.view.ViewConfiguration.getLongPressTimeout());
            }
            invalidate();
        }

        /**
         * The held key's options, in a row over it: a top-row letter's number
         * first (lit: hold and lift types it), then the plain letter when
         * lifting types, then a vowel's (or c's) accents; the full stop's
         * punctuation; .com's other endings.
         */
        private void openAccents() {
            if (pressedRow < 0) return;
            String base = values[pressedRow][pressedKey];
            String digit = digitFor(pressedRow, pressedKey);
            if (plusHold(pressedRow, pressedKey)) {
                // The number pad's 0: + first and lit, so hold and lift types it; 0 beside it.
                openOptions(liftToType ? new String[]{PLUS, base} : new String[]{PLUS}, 0);
                return;
            }
            String[] marks = ".".equals(base) ? RustInputMethodService.PUNCTUATION
                    : DOT_COM.equals(base) ? java.util.Arrays.copyOfRange(EmailAddresses.ENDINGS, 1,
                            EmailAddresses.ENDINGS.length)
                    : RustInputMethodService.ACCENTS.get(base);
            if (marks == null) marks = new String[0];
            if (marks.length == 0 && digit == null) return;
            List<String> list = new java.util.ArrayList<>();
            if (digit != null) list.add(digit);
            // The plain key, so lifting without sliding can still type it (.com
            // and the full stop act on lift in both modes).
            if (liftToType || DOT_COM.equals(base) || ".".equals(base)) {
                if (digit == null || liftToType) list.add(base);
            }
            list.addAll(java.util.Arrays.asList(marks));
            // The number (or, lifting, the plain key) is lit: lifting without sliding types it.
            openOptions(list.toArray(new String[0]),
                    liftToType || digit != null || DOT_COM.equals(base) || ".".equals(base) ? 0 : -1);
        }

        /** The held key's options {@code opts} in a row over it, {@code lit} lit (-1: none). */
        private void openOptions(String[] opts, int lit) {
            RectF key = rects[pressedRow][pressedKey];
            // A key's width each, narrower when that wouldn't fit (the wide .com key's endings).
            float cw = Math.min(key.width(), getWidth() / (float) opts.length);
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
            accent = lit;
            // A buzz says the accents are there.
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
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
                case K_SHIFT: {
                    // Tap: one capital. Double-tap: capitals until shift is tapped again.
                    long now = SystemClock.uptimeMillis();
                    if (capsLock) {
                        capsLock = false;
                        shift = false;
                    } else if (shift && now - lastShiftTap <= CAPS_LOCK_DOUBLE_TAP_MS) {
                        capsLock = true;
                    } else {
                        shift = !shift;
                    }
                    lastShiftTap = now;
                    invalidate();
                    break;
                }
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
                case K_PASTE:
                    host.pasteOffer();
                    break;
                case K_ENTER:
                    host.pressEnter();
                    break;
                case K_BACK:
                    host.deleteBackward();
                    break;
                default:
                    if (layout == LETTERS && (v.equals(",") || v.equals("."))) host.punctuation(v);
                    else if (DOT_COM.equals(v) || "@".equals(v)) host.type(v);
                    else typeLetter(v);
                    break;
            }
            if (email && layout == LETTERS) refreshEmail();
        }

        private void typeLetter(String v) {
            boolean capital = shift && layout == LETTERS;
            host.type(capital ? v.toUpperCase(locale) : v);
            if (capital && !capsLock) {
                shift = false;
                invalidate();
            }
        }

        private String label(String v) {
            switch (v) {
                case K_SPACE: return getResources().getString(R.string.big_space);
                case K_PASTE: return pasteOffer;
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
                case K_SHIFT: return capsLock ? R.drawable.ic_shift_lock
                        : shift ? R.drawable.ic_shift_on : R.drawable.ic_shift;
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
                    } else if (v.equals(K_NEXT) || v.equals(K_PAGE) || v.equals(K_PASTE)
                            || (v.equals(K_SHIFT) && shift)) {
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
                    int hintColor = pressed ? fg
                            : colorAttr(com.google.android.material.R.attr.colorOnSurfaceVariant);
                    String digit = digitFor(r, k);
                    if (digit != null) drawCornerHint(canvas, tmp, digit, hintColor);
                    else if (plusHold(r, k)) drawCornerHint(canvas, tmp, PLUS, hintColor);
                    else if (layout == LETTERS && v.equals(".")) {
                        drawCornerHint(canvas, tmp, getResources().getString(R.string.ime_dot_more), hintColor);
                    } else if (layout == LETTERS && v.equals(DOT_COM)) {
                        drawCornerHint(canvas, tmp, "…", hintColor);
                    }
                }
            }
            if (accents != null) {
                drawAccents(canvas, radius);
            } else if (liftToType && pressedRow >= 0) {
                drawBubble(canvas, radius);
            }
        }

        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        /**
         * What holding a key gives, small in its top-right corner: a top-row
         * letter's number, the full stop's "!?", .com's "…".
         */
        private void drawCornerHint(Canvas canvas, RectF box, String hint, int color) {
            hintPaint.setTypeface(Typeface.DEFAULT_BOLD);
            hintPaint.setTextAlign(Paint.Align.RIGHT);
            hintPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11,
                    getResources().getDisplayMetrics()));
            hintPaint.setColor(color);
            canvas.drawText(hint, box.right - 5 * dp, box.top + 4 * dp - hintPaint.ascent(), hintPaint);
        }

        /** A top-row letter's number on the letters layout (1 to 0), or null. */
        private String digitFor(int r, int k) {
            if (layout != LETTERS || r != 0 || values == null || k >= DIGITS.length()) return null;
            String v = values[r][k];
            if (v.length() != 1 || !Character.isLetter(v.charAt(0))) return null;
            return String.valueOf(DIGITS.charAt(k));
        }

        /** The number pad's 0: held, it gives + . */
        private boolean plusHold(int r, int k) {
            return layout == NUMBERS && values != null && "0".equals(values[r][k]);
        }

        private boolean isDigit(String s) {
            return s.length() == 1 && Character.isDigit(s.charAt(0));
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
