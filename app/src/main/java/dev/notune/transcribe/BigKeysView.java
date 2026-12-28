package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.List;
import java.util.Objects;

/**
 * Big keys: the keyboard for big fingers and shaky hands. A
 * {@link SpeakScreen}, a {@link KeyBoard} of tall letters, numbers and
 * symbols, and the emoji ({@link EmojiPanel}). One key, always in the
 * bottom-left corner, goes round the layouts; held, it lists them
 * ({@link LayoutMenu}). Over them come the {@link SuggestionBar} or the
 * {@link EmailEndings}, the {@link ClipboardPanel}, and the A/B panel. On a
 * phone held sideways ({@link Sideways}) each of them has a wide, low shape.
 *
 * <p>This view only shows and hides those, and passes on to them what the
 * keyboard service says. The service does the typing, recording and editing
 * (through {@link Host}). Nothing typed or read here is stored, apart from
 * the copies the clipboard list already keeps.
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
        /** The Speak key of another layout: the Speak screen, recording at once. */
        void speakFromKeys();
        void voiceEditKey();
        /** The language key: your next language. */
        void switchLanguage();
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
        /** The language key held (or the corner key, without it): the other keyboard. */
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
        /** True where a quick reply fits: a sentence starts here, in a field for words, with nothing selected. */
        boolean repliesFit();
    }

    private final Host host;
    private final String language;
    private final int height;
    private final KeyStyle style;
    private final long deleteRepeat;
    private final SpeakScreen speak;
    private final KeyBoard board;
    private final EmojiPanel emoji;
    private final EmailEndings endings;
    private final SuggestionBar suggestions;
    private final LayoutMenu menu;
    private final ClipboardPanel clipboard;
    /** The A/B panel (developer mode), over the Speak screen: {@link AbPanel} fills it. */
    private final ScrollView abScroll;
    private final LinearLayout abContent;
    /** "Add to my words?", over the keys (its place depends on the layout). */
    private FixOfferStrip offerStrip;

    private int layout = KeyboardLayouts.VOICE;
    /** In an e-mail address field: addresses, @ . .com keys, and the endings over the letters. */
    private boolean email;
    /** A freshly copied e-mail address, offered first in e-mail fields, and its label; null for none. */
    private String clipEmail;
    private String clipEmailLabel;

    /**
     * @param ctx      a context in the keys' language (see {@link BigKeysPrefs#locale})
     * @param language the language on the language key: its own quick replies
     * @param height  the whole keyboard's height in pixels (Normal or
     *                Large): every layout has the same.
     * @param sideways the phone is held sideways ({@link Sideways})
     */
    BigKeysView(Context ctx, Host host, String language, int height, boolean sideways) {
        super(ctx);
        this.host = host;
        this.language = language;
        this.height = height;
        style = new KeyStyle(ctx, height, sideways);
        deleteRepeat = BigKeysPrefs.deleteRepeatMs(ctx);
        setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
        PanelHost around = new Around();

        // Each over the ones before it.
        speak = new SpeakScreen(ctx, host, around, style, language);
        addPanel(speak, LayoutParams.MATCH_PARENT);
        board = new KeyBoard(ctx, host, around, style, Languages.layout(ctx, language));
        addPanel(board, LayoutParams.MATCH_PARENT);
        endings = new EmailEndings(ctx, host, around, style);
        addPanel(endings, style.px(EmailEndings.HEIGHT));
        suggestions = new SuggestionBar(ctx, host, style);
        addPanel(suggestions, style.px(SuggestionBar.HEIGHT));
        emoji = new EmojiPanel(ctx, host, around, style, height);
        addPanel(emoji, LayoutParams.MATCH_PARENT);
        menu = new LayoutMenu(ctx, host, style);
        addPanel(menu, LayoutParams.MATCH_PARENT);
        clipboard = new ClipboardPanel(ctx, host, style);
        addPanel(clipboard, LayoutParams.MATCH_PARENT);

        abScroll = new ScrollView(ctx);
        abScroll.setBackground(style.shape(KeyStyle.Tone.REPLY, KeyStyle.ROUND_REPLY));
        abScroll.setClickable(true);
        abScroll.setVisibility(GONE);
        abContent = new LinearLayout(ctx);
        abContent.setOrientation(LinearLayout.VERTICAL);
        int abPad = style.px(10);
        abContent.setPadding(abPad, abPad, abPad, abPad);
        abScroll.addView(abContent, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addPanel(abScroll, LayoutParams.MATCH_PARENT);

        speak.setNextLabel(nextLabel());
    }

    private void addPanel(View panel, int height) {
        addView(panel, new LayoutParams(LayoutParams.MATCH_PARENT, height, Gravity.TOP));
    }

    // --- Which panel shows ------------------------------------------------------------

    /** Shows a layout ({@link KeyboardLayouts}): the Speak screen for an unknown one. */
    void show(int wanted) {
        int mode = KeyboardLayouts.shown(wanted, style.sideways);
        boolean voice = mode != KeyboardLayouts.EMOJI && !KeyboardLayouts.isBoard(mode);
        layout = voice ? KeyboardLayouts.VOICE : mode;
        if (!voice) {
            clipboard.close();
            stopRead();
        }
        menu.close();
        speak.show(voice);
        board.show(layout);
        emoji.show(layout == KeyboardLayouts.EMOJI);
        placeOffer();
        refreshEmail();
        speak.setNextLabel(nextLabel());
        refreshAutoCapital();
    }

    /**
     * Over the letters: the e-mail endings in e-mail mode, else the word
     * suggestions while there are some. The board makes room for them, so the
     * keyboard keeps its height. Sideways they have their room already,
     * between the letters' two halves ({@link #onMeasure}).
     */
    private void placeOverBoard() {
        boolean letters = layout == KeyboardLayouts.LETTERS;
        boolean showEndings = letters && email;
        boolean showSuggestions = letters && !email && !suggestions.isEmpty();
        boolean offer = KeyboardLayouts.isBoard(layout) && offerStrip != null
                && offerStrip.getVisibility() == VISIBLE;
        endings.setVisibility(showEndings ? VISIBLE : GONE);
        suggestions.setVisibility(showSuggestions ? VISIBLE : GONE);
        if (style.sideways) return;
        int room = showEndings ? EmailEndings.HEIGHT : showSuggestions || offer ? SuggestionBar.HEIGHT : 0;
        LayoutParams lp = (LayoutParams) board.getLayoutParams();
        if (lp.topMargin == style.px(room)) return;
        lp.topMargin = style.px(room);
        board.setLayoutParams(lp);
    }

    /** Sideways: what goes between the letters' two halves is as wide as their middle, three rows high. */
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (style.sideways) {
            int width = Math.round(MeasureSpec.getSize(widthSpec) * KeyboardLayouts.MIDDLE
                    / (2 * KeyboardLayouts.HALF + KeyboardLayouts.MIDDLE));
            size(endings, width, height * 3 / 4);
            size(suggestions, width, height * 3 / 4);
            if (offerStrip != null) {
                if (layout == KeyboardLayouts.VOICE) size(offerStrip, LayoutParams.MATCH_PARENT, speak.topRowsHeight);
                // No room for it on the numbers and the emoji: it waits.
                else size(offerStrip, width, layout == KeyboardLayouts.LETTERS ? height * 3 / 4 : 0);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private static void size(View v, int width, int height) {
        LayoutParams lp = (LayoutParams) v.getLayoutParams();
        lp.width = width;
        lp.height = height;
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
    }

    /**
     * The "Add to my words?" strip lives over the keys: over the Speak
     * screen's two top rows, or as one row in the suggestion bar's place
     * over the boards (which make room for it). The keyboard never grows.
     * Sideways: over the replies' one row, or between the letters' halves.
     */
    void setOfferStrip(FixOfferStrip strip) {
        offerStrip = strip;
        addPanel(strip, speak.topRowsHeight);
        strip.setOnShown(this::placeOffer);
        placeOffer();
    }

    private void placeOffer() {
        if (offerStrip != null && style.sideways) {
            if (layout == KeyboardLayouts.VOICE) offerStrip.setRow(true);
            else offerStrip.setColumn();
            offerStrip.bringToFront();
            requestLayout();
        } else if (offerStrip != null) {
            boolean voice = layout == KeyboardLayouts.VOICE;
            offerStrip.setRow(!voice);
            LayoutParams lp = (LayoutParams) offerStrip.getLayoutParams();
            int height = voice ? speak.topRowsHeight : style.px(SuggestionBar.HEIGHT);
            if (lp.height != height) {
                lp.height = height;
                offerStrip.setLayoutParams(lp);
            }
            offerStrip.bringToFront();
        }
        placeOverBoard();
    }

    boolean isSideways() {
        return style.sideways;
    }

    boolean isClipboardShown() {
        return clipboard.isOpen();
    }

    /** Refreshes the clipboard list if it is open (a new copy). */
    void clipboardChanged() {
        clipboard.refresh();
    }

    /** The panel for the A/B modes (empty until {@link AbPanel} fills it). */
    ScrollView abPanelView() {
        return abScroll;
    }

    LinearLayout abPanelContent() {
        return abContent;
    }

    /** The keyboard went away: stop reading, close the lists. */
    void onHidden() {
        stopRead();
        clipboard.close();
        menu.close();
        board.cancel();
    }

    private String nextLabel() {
        return LayoutMenu.shortName(getResources(), KeyboardLayouts.next(layout, style.sideways));
    }

    /** What the panels ask of each other. */
    private final class Around implements PanelHost {
        @Override
        public void keyUsed() {
            clipboard.close();
            host.anyKey();
        }

        @Override
        public void stopRead() {
            BigKeysView.this.stopRead();
        }

        @Override
        public void openClipboard() {
            if (clipboard.isOpen()) return;
            stopRead();
            // Not while recording: the stop key stays in reach.
            if (speak.isIdle()) clipboard.open();
        }

        @Override
        public void nextLayout() {
            keyUsed();
            host.switchLayout(KeyboardLayouts.next(layout, style.sideways));
        }

        @Override
        public String nextLabel() {
            return BigKeysView.this.nextLabel();
        }

        @Override
        public void openMenu() {
            keyUsed();
            stopRead();
            board.cancel();
            menu.open(layout);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }

        @Override
        public void optionsShown(boolean on) {
            if (!style.sideways) return;
            // The words between the letters' halves are over the board.
            for (View v : new View[]{suggestions, endings, offerStrip}) if (v != null) v.setAlpha(on ? 0f : 1f);
        }

        @Override
        public void bindDelete(KeyView key) {
            DeleteHold.attach(key, deleteRepeat, new DeleteHold.Actions() {
                @Override
                public void touched() {
                    keyUsed();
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
            key.setContentDescription(getContext().getString(R.string.big_delete_desc));
        }

        @Override
        public void refreshEmail() {
            BigKeysView.this.refreshEmail();
        }
    }

    // --- The field: an e-mail address, a phone number, something copied -----------------

    /**
     * An e-mail address field (or not): the reply keys show the user's and
     * remembered addresses, the emoji keys @ . .com .fr, ? and ! become - and
     * _, Speak says "Say the address", and the letters get @ . .com and the
     * endings strip. Everything stays in its place.
     */
    void setEmailMode(boolean on) {
        email = on;
        if (on) endings.loadAddresses();
        speak.setEmailMode(on, clipEmail, clipEmailLabel);
        board.setEmailMode(on);
        placeOverBoard();
        refreshEmail();
        refreshAutoCapital();
    }

    /**
     * A freshly copied e-mail address to offer first in e-mail fields (the
     * Speak screen's first address key, the first key over the letters),
     * shown as {@code label}; null for none.
     */
    void setClipEmail(String address, String label) {
        if (Objects.equals(clipEmail, address) && Objects.equals(clipEmailLabel, label)) return;
        clipEmail = address;
        clipEmailLabel = label;
        if (email) setEmailMode(true);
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
        String text = EmailEndings.checkText(getContext(), check);
        speak.setEmailNote(text != null ? text : getContext().getString(R.string.email_say));
        if (layout == KeyboardLayouts.LETTERS) endings.show(before, check, clipEmail, clipEmailLabel);
    }

    /** A phone number field (or not): the number pad's comma becomes + there. */
    void setPhoneMode(boolean on) {
        board.setPhoneMode(on);
    }

    /**
     * A freshly copied code to offer ({@code label}, such as "📋 482 913" or
     * "📋 ***"), or none (null): the number pad's space key becomes a key
     * that pastes it (held, it still types a space).
     */
    void setPasteOffer(String label) {
        board.setPasteOffer(label);
    }

    /** Letters: shift on by itself at the start of the text and of each sentence. */
    void refreshAutoCapital() {
        if (layout == KeyboardLayouts.LETTERS) board.autoShift(host.autoCapital());
    }

    // --- Suggestions --------------------------------------------------------------------

    /**
     * The word suggestions for what's being typed on the letters, best first
     * ({@code fixes}: those that fix a slip, marked with a line under them).
     * An empty list hides the bar; sideways, the quick replies have its place
     * where a sentence starts.
     */
    void setSuggestions(List<String> words, List<Boolean> fixes) {
        suggestions.set(words, fixes);
        if (style.sideways && words.isEmpty() && layout == KeyboardLayouts.LETTERS && host.repliesFit()) {
            suggestions.setReplies(BigKeysPrefs.replies(getContext(), language));
        }
        placeOverBoard();
    }

    /**
     * The Speak screen's reply keys: suggestions mid-sentence (best first:
     * the five reply keys, then a 6th beside Read without the language key), the
     * quick replies again for an empty list. In e-mail mode they keep the
     * addresses. {@code fixes}: other words for a misheard one.
     */
    void setSpeakSuggestions(List<String> words, List<Boolean> fixes) {
        speak.setSuggestions(words, fixes);
    }

    // --- The Speak screen's keys ----------------------------------------------------------

    /** The Speak key's state ({@link SpeakScreen#IDLE}…), and a line under it (a status, an error). */
    void setSpeak(int state, CharSequence note) {
        speak.setSpeak(state, note);
    }

    /** What is selected in the text, shortened, or null: the Speak key says that it will be replaced. */
    void setReplaces(CharSequence text) {
        speak.setReplaces(text);
    }

    void setSpeakEnabled(boolean enabled) {
        speak.setSpeakEnabled(enabled);
    }

    /** The mic level (0..1) while recording: a glow on the Speak key. */
    void setMicLevel(float level) {
        speak.setMicLevel(level);
    }

    /** The instruction being applied, shown while the voice edit runs. */
    void setEditInstruction(CharSequence instruction) {
        speak.setEditInstruction(instruction);
    }

    /** "✔ Edited «…»" on the Speak key for a few seconds. */
    void showEdited(CharSequence instruction) {
        speak.showEdited(instruction);
    }

    /** The Edit key: shown with a language model; on while it listens. */
    void setEditKey(boolean available, boolean listening, boolean enabled) {
        speak.setEditKey(available, listening, enabled);
    }

    /**
     * Auto Fix: shown while a language model is imported, a spinner while it
     * works, greyed out while it can't be used (recording, a clean text…).
     */
    void setFixKey(boolean available, boolean busy, boolean enabled) {
        speak.setFixKey(available, busy, enabled);
    }

    /**
     * The language key in the 6th reply's place while you have more than one
     * language: {@code label} ("FR") on it, {@code name} ("French") for
     * TalkBack. Greyed out once a recording is being transcribed.
     */
    void setLanguageKey(boolean offered, String label, String name, boolean enabled) {
        speak.setLanguageKey(offered, label, name, enabled);
    }

    /**
     * While recording (a dictation, or a voice edit's instruction), the delete
     * key becomes Cancel: one tap throws the recording away. Speak still stops
     * it and writes.
     */
    void setRecording(boolean recording) {
        speak.setRecording(recording);
    }

    /** The send key's name: the editor's action (Send, Search, Go, Next) or Enter. */
    void setEnterLabel(int label) {
        speak.setEnterLabel(label);
    }

    /** Stops reading aloud (any key does). */
    void stopRead() {
        speak.stopRead();
    }
}
