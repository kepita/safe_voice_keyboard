package dev.notune.transcribe;

import android.annotation.SuppressLint;
import androidx.core.view.WindowInsetsCompat;
import android.inputmethodservice.InputMethodService;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.content.Context;
import android.content.pm.PackageManager;
import android.view.MotionEvent;
import android.view.inputmethod.EditorInfo;
import android.content.res.ColorStateList;
import android.view.ContextThemeWrapper;
import android.os.SystemClock;
import java.io.File;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;

public class RustInputMethodService extends InputMethodService {
    
    private static final String TAG = "OfflineVoiceInput";

    static {
        try {
            System.loadLibrary("c++_shared");
            System.loadLibrary("android_transcribe_app");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "Failed to load native libraries", e);
        }
    }

    private TextView statusView;
    private View recordContainer;
    private android.widget.ImageView micIcon;
    private View backspaceButton;
    private View spaceButton;
    private View enterButton;
    // "Add a fixed word": the dictated text of this field, the language of
    // the voice model that made it, and the dictated letters being replaced
    // by typed ones (both cleared when the word ends or the edit stops being
    // a fix). Kept in memory only, never stored or counted.
    private final StringBuilder dictated = new StringBuilder();
    private boolean dictatedEnglish;
    private final StringBuilder fixRemoved = new StringBuilder();
    private final StringBuilder fixTyped = new StringBuilder();
    private long fixLastEdit;
    /**
     * The text around the cursor right after the fix's last edit, so the
     * word can still be read after the cursor moved or the app emptied the
     * field (its own Send button). Null until an edit's selection update.
     */
    private String fixSnapBefore;
    private String fixSnapAfter;
    /** The strip above the keys that offers to add a fixed word. */
    private FixOfferStrip fixStrip;

    /** The compact keyboard's Read key (shown as on while reading). */
    private View readKey;
    /** The compact keyboard's voice for the Read key; made on first use. */
    private ReadAloud reader;
    /** Number pad shown in place of the record area (123 key, number fields). */
    /** The number pad, letters, symbols or emoji, in place of the voice keys. */
    private LinearLayout panel;
    private int layoutMode = LAYOUT_VOICE;
    /** Letters: the next letter is a capital. */
    private boolean shiftOn = false;
    /** Shift double-tapped: capitals until shift is tapped again. */
    private boolean capsLock = false;
    private long lastShiftTap = 0;
    private View.OnTouchListener backspaceTouch;
    private View.OnTouchListener spaceTouch;
    private android.widget.PopupWindow punctuationPopup;
    private View inputView;
    private MicLevelView micLevelView;
    private View recordCircle;
    /** Spins around the record button while a request is being processed. */
    private View recordProgress;
    /** The record button's tap target (the middle column of the record area). */
    private View recordTarget;
    /** What a voice edit understood, across the top of the keys. */
    private VoiceEditPanel voiceEditPanel;
    /** Big keys, in place of the usual keys while that setting is on; null otherwise. */
    private BigKeysView bigKeys;
    /** The Big keys settings the view was built with (rebuilt when they change). */
    private long bigKeysStamp;
    /** The voice model the Big keys were built for (their language follows it). */
    private boolean bigKeysEnglish;
    /** The Big keys' language; null while they are off. */
    private Locale bigKeysLocale;
    /** Auto Fix A/B (debug mode): both answers over the keys. */
    private AbPanel abPanel;
    /** What the A/B panel's picks do, for the compact keyboard's panel and Big keys' own. */
    private final AbPanel.Listener abListener = new AbPanel.Listener() {
        @Override
        public void onPick(boolean b) {
            applyAb(b);
        }

        @Override
        public void onClose() {
            closeAb();
        }
    };
    /** The A/B Auto Fix shown in {@link #abPanel}, or null. */
    private AbRun currentAb;
    // Discards the running recording; only visible while recording.
    private View cancelButton;
    private View cleanupButton;
    private boolean cleanupRunning = false;
    /**
     * Recent clean-up results (trimmed, newest last), kept in memory only:
     * while the text the clean-up key would work on is one of them, it's
     * already clean and the key is greyed out.
     */
    private final java.util.ArrayDeque<String> cleanedTexts = new java.util.ArrayDeque<>();
    private static final int CLEANED_MEMORY = 20;
    private boolean alreadyClean = false;
    private final Runnable checkAlreadyClean = this::refreshAlreadyClean;
    private View voiceEditButton;
    /** Set while the current recording is a voice edit instruction, not a dictation. */
    private boolean voiceEditPending = false;
    /** The voice edit's target: the selection, or the whole field's text. */
    private String voiceEditOriginal;
    private boolean voiceEditSelection;
    /** The text before the voice edit's selection ("" for the whole field). */
    private String voiceEditBefore = "";
    private boolean voiceEditDropFullStop;
    private boolean voiceEditRunning = false;
    /** A finished dictation is with the language model (release builds' clean-up). */
    private boolean dictationCleaning = false;
    // Clipboard list panel (shown in place of the record area).
    private View clipboardPanel;
    private LinearLayout clipboardList;
    private View clipboardEmpty;
    private View clipboardScroll;
    // Adds whatever is copied while this keyboard is active to the list.
    private final android.content.ClipboardManager.OnPrimaryClipChangedListener clipListener =
            this::captureClipboard;
    // When the running recording started (elapsedRealtime), for the timer.
    private long recordingStartedAt = 0;
    // Updates the recording time under the record button once a second.
    private final Runnable recordingTimer = new Runnable() {
        @Override
        public void run() {
            updateRecordingTime();
            if (isRecording) mainHandler.postDelayed(this, 1000);
        }
    };
    /** English / international model key (shown while an English model is installed). */
    private TextView modelKey;
    // Night flag the current input view was inflated with, so it can be rebuilt
    // if the theme preference changes while this process stays alive.
    private boolean viewIsNight = false;
    private Handler mainHandler;
    private boolean isRecording = false;
    private boolean pendingSwitchBack = false;
    private String lastStatus = "Initializing...";
    // Key repeat settings
    private static final long REPEAT_INITIAL_DELAY = 400; // ms before repeat starts
    private static final long REPEAT_INTERVAL = 50; // ms between repeats
    private Runnable backspaceRepeatRunnable;
    private Runnable spaceHoldRunnable;
    /** The space bar was held long enough to open the settings: its lift types nothing. */
    private boolean spaceHeld;
    /** Holding the space bar this long opens the settings. */
    private static final long SPACE_HOLD_MS = 800;
    private final AudioFocusPauser audioPauser = new AudioFocusPauser();
    private boolean pauseAudioActive = false;
    // Whether an editor is currently focused/started for input. Tracked via
    // onStartInput/onFinishInput because getCurrentInputConnection() returns a
    // non-null no-op connection when nothing is focused, so commitText would be
    // silently dropped.
    private boolean inputActive = false;
    // Whether the keyboard window is currently on screen. Some frameworks
    // (notably OEM builds) call onWindowShown again for events that don't
    // follow an onWindowHidden, e.g. tapping the text area to move the
    // cursor while the keyboard stays visible. Auto-record must only fire on
    // a genuine hidden -> shown transition, or a cursor tap starts a
    // recording the user never asked for.
    private boolean windowVisible = false;
    // Transcribed text waiting to be committed because no editor was focused
    // when transcription finished. This happens on long transcribes where the
    // target field (e.g. a web field in Firefox/Gemini) drops focus while we
    // process audio. Flushed from onStartInputView once a field is focused
    // again so the text is never lost.
    private String pendingCommitText = null;
    // App the current/last recording was started in. With "record in
    // background", the user may switch apps before the transcription is done;
    // the text must then only go into that app, never into whatever field
    // happens to be focused next (e.g. a different chat).
    private String recordingPackage = null;
    // Usage metrics (on the phone only, never text): what becomes of dictations.
    private OutcomeTracker outcomes;
    // When the last recording stopped (elapsedRealtime), for its timings.
    private long recordingStoppedAt = 0;
    // A stopped dictation (not a voice edit instruction) awaits its transcript.
    private boolean dictationInFlight = false;
    // The metrics event of the dictation being delivered, or held in pendingCommitText.
    private Metrics.Event dictationEvent = null;
    private Metrics.Event pendingCommitEvent = null;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        outcomes = new OutcomeTracker(this);
        Log.d(TAG, "Service onCreate");
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm != null) cm.addPrimaryClipChangedListener(clipListener);
        try {
            initNative(this, ModelStore.startWithEnglish(this));
        } catch (Throwable t) {
            // Native may be unavailable (e.g. wrong-ABI emulator); don't crash the IME.
            Log.e(TAG, "Error in initNative", t);
        }
    }

    // InflateParams: an input view has no parent at inflate time.
    // ClickableViewAccessibility: backspace/space handle touch for key repeat,
    // and their click listeners already serve non-touch activation (TalkBack,
    // Switch Access); calling performClick from touch would act twice.
    @SuppressLint({"InflateParams", "ClickableViewAccessibility"})
    @Override
    public View onCreateInputView() {
        Log.d(TAG, "onCreateInputView");
        try {
            // The IME is a non-AppCompat Service, so AppCompat's delegate can't
            // theme it. Build a context that is night-aware (per the saved
            // preference), wears the Material 3 theme, and picks up Material
            // You dynamic color — matching the app.
            Context night = ThemePrefs.wrapForNight(this, ThemePrefs.getMode(this));
            viewIsNight = ThemePrefs.isNight(night);
            Context themed = themed(night);
            View view = LayoutInflater.from(themed).inflate(R.layout.ime_layout, null);
            inputView = view;
            voiceEditPanel = new VoiceEditPanel(view);
            abPanel = new AbPanel(view, abListener);
            ((TouchWatchLayout) view).setTouchListener(e -> {
                voiceEditPanel.onKeyboardTouch(e);
                abPanel.onKeyboardTouch(e);
            });

            // Keep the keys above the navigation bar: pad the bottom by its
            // height. When the keyboard starts cold, Android 16 can size the
            // window from a layout pass that ran before these insets arrived and
            // keep that size, cutting off the bottom row; lay out again once the
            // padding changes so the window grows to fit it.
            view.setOnApplyWindowInsetsListener((v, insets) -> {
                int paddingBottom = v.getPaddingTop() + WindowInsetsCompat.toWindowInsetsCompat(insets, v)
                        .getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                if (v.getPaddingBottom() != paddingBottom) {
                    v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), paddingBottom);
                    v.post(v::requestLayout);
                }
                return insets;
            });

            statusView = view.findViewById(R.id.ime_status_text);
            recordContainer = view.findViewById(R.id.ime_record_container);
            micIcon = view.findViewById(R.id.ime_mic_icon);
            micLevelView = view.findViewById(R.id.ime_mic_level);
            recordCircle = view.findViewById(R.id.ime_record_circle);
            recordProgress = view.findViewById(R.id.ime_record_progress);
            recordTarget = view.findViewById(R.id.ime_record_target);
            cancelButton = view.findViewById(R.id.ime_cancel);
            cancelButton.setOnClickListener(v -> cancelCapture());
            cleanupButton = view.findViewById(R.id.ime_cleanup);
            cleanupButton.setOnClickListener(v -> cleanUpField());
            voiceEditButton = view.findViewById(R.id.ime_voice_edit);
            voiceEditButton.setOnClickListener(v -> onVoiceEditKey());
            clipboardPanel = view.findViewById(R.id.ime_clipboard_panel);
            clipboardList = view.findViewById(R.id.ime_clipboard_list);
            clipboardEmpty = view.findViewById(R.id.ime_clipboard_empty);
            clipboardScroll = view.findViewById(R.id.ime_clipboard_scroll);
            view.findViewById(R.id.ime_clipboard).setOnClickListener(v -> {
                Metrics.Layout from = shownLayout();
                showClipboardPanel(clipboardPanel.getVisibility() != View.VISIBLE);
                Metrics.recordSwitch(this, from, shownLayout(), Metrics.SwitchedBy.KEY);
            });
            // "Clear all" asks first, in place of the panel's header.
            view.findViewById(R.id.ime_clipboard_clear).setOnClickListener(v ->
                    showClearConfirm(true));
            view.findViewById(R.id.ime_clipboard_confirm_cancel).setOnClickListener(v ->
                    showClearConfirm(false));
            view.findViewById(R.id.ime_clipboard_confirm_delete).setOnClickListener(v -> {
                ClipboardHistory.clear(this);
                refreshClipboardList();
                showClearConfirm(false);
            });
            view.findViewById(R.id.ime_paste).setOnClickListener(v -> pasteClipboard());
            view.findViewById(R.id.ime_undo).setOnClickListener(v -> sendUndoRedo(false));
            view.findViewById(R.id.ime_redo).setOnClickListener(v -> sendUndoRedo(true));
            readKey = view.findViewById(R.id.ime_read);
            readKey.setOnClickListener(v -> toggleReading());
            if (reader != null) reader.stop(); // a rebuilt view starts idle
            view.findViewById(R.id.ime_select_all).setOnClickListener(v -> selectAll());
            backspaceButton = view.findViewById(R.id.ime_backspace);
            spaceButton = view.findViewById(R.id.ime_space);
            enterButton = view.findViewById(R.id.ime_enter);
            modelKey = view.findViewById(R.id.ime_model_key);
            modelKey.setOnClickListener(v -> switchModel());
            // Held, it leaves for the other keyboard.
            modelKey.setOnLongClickListener(v -> {
                onSwitchKeyboardKey();
                return true;
            });
            refreshModelKey();

            // Key repeat runnable for backspace
            backspaceRepeatRunnable = new Runnable() {
                @Override
                public void run() {
                    deleteBackward();
                    mainHandler.postDelayed(this, REPEAT_INTERVAL);
                }
            };

            // Space held: the app's settings (and no space).
            spaceHoldRunnable = () -> {
                spaceHeld = true;
                openSettings();
            };

            // Touch drives the key repeat; the click listeners serve
            // activation without touch (TalkBack, Switch Access, Voice Access),
            // which calls performClick and never sends touch events.
            backspaceTouch = (v, event) -> {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        deleteBackward();
                        mainHandler.postDelayed(backspaceRepeatRunnable, REPEAT_INITIAL_DELAY);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(backspaceRepeatRunnable);
                        return true;
                }
                return false;
            };
            // As on Big keys: tap a letter, hold the last word, keep holding
            // to clear the text. (The panels' backspace keys repeat.)
            DeleteHold.attach(backspaceButton, new DeleteHold.Actions() {
                @Override
                public void touched() {
                    stopReading();
                }

                @Override
                public void letter() {
                    deleteBackward();
                }

                @Override
                public void word() {
                    deleteLastWord();
                }

                @Override
                public void all() {
                    clearText();
                }
            });
            backspaceButton.setContentDescription(getString(R.string.big_delete_desc));


            // Tap: a space, when the finger lifts. Hold: the settings.
            spaceTouch = (v, event) -> {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        spaceHeld = false;
                        v.setPressed(true);
                        mainHandler.postDelayed(spaceHoldRunnable, SPACE_HOLD_MS);
                        return true;
                    case MotionEvent.ACTION_UP:
                        mainHandler.removeCallbacks(spaceHoldRunnable);
                        v.setPressed(false);
                        if (!spaceHeld) insertSpace();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        mainHandler.removeCallbacks(spaceHoldRunnable);
                        v.setPressed(false);
                        return true;
                }
                return false;
            };
            spaceButton.setOnTouchListener(spaceTouch);
            spaceButton.setContentDescription(getString(R.string.big_space_desc));
            spaceButton.setOnClickListener(v -> insertSpace());

            // The other layouts: one key, bottom left, goes round them
            // (letters first); held, all of them and another keyboard.
            panel = view.findViewById(R.id.ime_panel);
            setUpBigKeys((LinearLayout) view, night);
            if (bigKeys == null) applyCompactHeight(view);
            setUpFixStrip((LinearLayout) view);
            View layoutSwitch = view.findViewById(R.id.ime_layout_switch);
            layoutSwitch.setOnClickListener(v -> switchLayout(nextLayout(LAYOUT_VOICE)));
            layoutSwitch.setOnLongClickListener(v -> {
                showLayoutMenu(v);
                return true;
            });
            layoutSwitch.setContentDescription(getString(R.string.ime_layout_letters)
                    + ". " + getString(R.string.layout_hold_desc));
            view.findViewById(R.id.ime_comma).setOnClickListener(v -> typePunctuation(","));
            bindDotKey(view.findViewById(R.id.ime_dot));
            showLayout(layoutMode);

            enterButton.setOnClickListener(v -> pressEnter());

            recordTarget.setOnClickListener(v -> {
                if (!recordTarget.isEnabled()) return;

                // Check microphone permission
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED) {
                    if (statusView != null) {
                        statusView.setText(getString(R.string.two_lines,
                                getString(R.string.ime_need_mic), getString(R.string.ime_need_mic_hint)));
                    }
                    return;
                }

                if (!isRecording && !ModelStore.hasAnyModel(this)) {
                    updateUiState();
                    return;
                }

                if (isRecording) {
                    finishCapture();
                } else {
                    if (isPauseAudioEnabled()) {
                        audioPauser.request(this);
                        pauseAudioActive = true;
                    }
                    rememberRecordingApp();
                    beginRecording();
                    updateRecordButtonUI(true);
                }
            });

            updateUiState();
            if (statusView != null) {
                // Big keys show the status on their Speak key.
                statusView.addTextChangedListener(new android.text.TextWatcher() {
                    @Override
                    public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

                    @Override
                    public void onTextChanged(CharSequence s, int start, int before, int count) { }

                    @Override
                    public void afterTextChanged(android.text.Editable s) {
                        refreshBigKeys();
                    }
                });
            }
            // A rebuilt view (theme change) during a recording keeps showing it.
            if (isRecording) {
                updateRecordButtonUI(true);
            } else {
                tintRecordButton(false);
            }
            return view;
        } catch (Exception e) {
            Log.e(TAG, "Error in onCreateInputView", e);
            TextView errorView = new TextView(this);
            errorView.setText(getString(R.string.ime_load_error, String.valueOf(e.getMessage())));
            return errorView;
        }
    }

    private void deleteBackward() {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            fixBeforeDelete(ic);
            if (outcomes.isTracking()) {
                // Only whether a selection or a space is deleted; the text isn't kept.
                CharSequence selected = ic.getSelectedText(0);
                CharSequence before = ic.getTextBeforeCursor(1, 0);
                outcomes.onDelete(selected != null && selected.length() > 0,
                        before != null && before.length() == 1
                                && Character.isWhitespace(before.charAt(0)));
            }
            ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL));
            ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL));
        }
    }

    // --- Add a fixed word ----------------------------------------------------------

    /** True when the field has no text around the cursor at all. */
    private boolean fieldEmpty() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return false;
        CharSequence b = ic.getTextBeforeCursor(1, 0);
        CharSequence a = ic.getTextAfterCursor(1, 0);
        return (b == null || b.length() == 0) && (a == null || a.length() == 0);
    }

    /** The word that ends right before the cursor. */
    private static final java.util.regex.Pattern WORD_END =
            java.util.regex.Pattern.compile("[\\p{L}\\p{N}'’-]+$");
    /** The word that starts right after the cursor. */
    private static final java.util.regex.Pattern WORD_START =
            java.util.regex.Pattern.compile("^[\\p{L}\\p{N}'’-]+");

    /** A selection change this long after the last key was the user moving the cursor. */
    private static final long FIX_KEY_QUIET_MS = 500;
    /** How much dictated text of the field is kept to recognise a fix. */
    private static final int DICTATED_MAX = 4000;

    private void noteDictation(String text) {
        dictated.append(text);
        if (dictated.length() > DICTATED_MAX) dictated.delete(0, dictated.length() - DICTATED_MAX);
        dictatedEnglish = ModelStore.startWithEnglish(this);
        fixReset();
    }

    private void fixReset() {
        fixRemoved.setLength(0);
        fixTyped.setLength(0);
        fixSnapBefore = null;
        fixSnapAfter = null;
    }

    /** A fix is under way: dictated text was removed (and maybe letters typed). */
    private boolean fixPending() {
        return fixRemoved.length() > 0;
    }

    /** Keeps the text around the cursor as it is right after the fix's last edit. */
    private void fixSnapshot() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence b = ic.getTextBeforeCursor(200, 0);
        CharSequence a = ic.getTextAfterCursor(64, 0);
        fixSnapBefore = b == null ? "" : b.toString();
        fixSnapAfter = a == null ? "" : a.toString();
    }

    /** True if this text, with at least one letter, was dictated into the field. */
    private boolean isDictated(String text) {
        return dictated.length() > 0 && text.matches("(?s).*\\p{L}.*")
                && dictated.toString().toLowerCase(Locale.ROOT).contains(text.toLowerCase(Locale.ROOT));
    }

    /** Dictated text about to be replaced (a selection, a deleted word): the fix starts here. */
    private void fixStartOver(String removed) {
        fixReset();
        if (isDictated(removed)) fixRemoved.append(removed);
    }

    /** A character (or a selection) is deleted: dictated letters go to the fix, typed ones come off it. */
    private void fixBeforeDelete(InputConnection ic) {
        fixLastEdit = SystemClock.uptimeMillis();
        if (dictated.length() == 0) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            fixStartOver(selected.toString());
            return;
        }
        if (fixTyped.length() > 0) {
            fixTyped.setLength(fixTyped.length() - 1);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        if (before == null || before.length() == 0) return;
        String candidate = before + fixRemoved.toString();
        if (fixRemoved.length() == 0 ? isDictated(candidate)
                : dictated.toString().toLowerCase(Locale.ROOT).contains(candidate.toLowerCase(Locale.ROOT))) {
            fixRemoved.insert(0, before);
        } else {
            fixReset();
        }
    }

    /** A key typed: a letter adds to the fix; anything else (space, mark, emoji, phrase) ends the word. */
    private void fixBeforeType(InputConnection ic, String text) {
        int cp = text.isEmpty() ? 0 : text.codePointAt(0);
        boolean letter = text.codePointCount(0, text.length()) == 1
                && (Character.isLetterOrDigit(cp) || cp == '\'' || cp == '\u2019' || cp == '-');
        if (!letter) {
            finishFixWord(-1);
            return;
        }
        fixLastEdit = SystemClock.uptimeMillis();
        if (dictated.length() == 0) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) fixStartOver(selected.toString());
        if (fixRemoved.length() > 0) fixTyped.append(text);
    }

    /**
     * The word typed over dictated text is finished (a space, a mark, Send,
     * the cursor moving away): offer it, if {@link FixedWords#decide} says so,
     * in the language of the voice model that misheard it. {@code at} is
     * where the fix was made when the cursor has moved away since, else -1.
     */
    private void finishFixWord(int at) {
        if (fixRemoved.length() == 0) {
            fixReset();
            return;
        }
        String typed = fixTyped.toString();
        String heard = fixRemoved.toString();
        String snapBefore = fixSnapBefore;
        String snapAfter = fixSnapAfter;
        fixReset();
        if (fixStrip == null) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String before = "";
        String after = "";
        if (at < 0) {
            CharSequence b = ic.getTextBeforeCursor(200, 0);
            CharSequence a = ic.getTextAfterCursor(64, 0);
            before = b == null ? "" : b.toString();
            after = a == null ? "" : a.toString();
        } else if (snapBefore != null) {
            // The cursor moved, or the field was emptied: the text as the fix left it.
            before = snapBefore;
            after = snapAfter;
        } else {
            android.view.inputmethod.ExtractedText et =
                    ic.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(), 0);
            int i = et == null || et.text == null ? -1 : at - et.startOffset;
            if (i >= 0 && i <= et.text.length()) {
                before = et.text.subSequence(Math.max(0, i - 200), i).toString();
                after = et.text.subSequence(i, Math.min(et.text.length(), i + 64)).toString();
            }
        }
        String[] fixed = fixedWord(before, after, typed, heard, dictated.toString());
        if (fixed == null) return;
        String word = fixed[0];
        // Typed with a capital inside a sentence: a name, even if it is a common word (Marc, Rose).
        boolean nameLike = false;
        if (Character.isUpperCase(word.codePointAt(0))) {
            String start = fixed[2];
            nameLike = !before.endsWith(start)
                    || !atSentenceStart(before.substring(0, before.length() - start.length()));
        }
        String language = dictatedEnglish ? Dictionary.ENGLISH : BigKeysPrefs.multiLanguage(this);
        FixedWords.Offer offer = FixedWords.decide(this, word, fixed[1], language, nameLike);
        if (offer != null) fixStrip.show(offer);
    }

    /**
     * The fixed word and how it was heard, from the text around the place
     * of the fix ({@code before} and {@code after} it), what was typed there
     * and the dictated text removed there. Only part of a word retyped or
     * deleted ("Gooi|lande" → "Gooiland", "Revolute" → "Revolut") is about
     * the whole word, and how the whole word was heard. A fix made only by
     * deleting counts when the whole heard word was dictated as a word of
     * its own, so a deleted "um" doesn't join the word next to it. Returns
     * {word, heard, the word's part before the place of the fix} or null.
     */
    static String[] fixedWord(String before, String after, String typed, String heard,
                              String dictated) {
        if (heard.isEmpty()) return null;
        String prefix = "";
        String suffix = "";
        if (before.endsWith(typed) && !Character.isWhitespace(heard.charAt(0))) {
            java.util.regex.Matcher m = WORD_END.matcher(before);
            if (m.find() && m.group().length() > typed.length()) {
                prefix = m.group().substring(0, m.group().length() - typed.length());
            }
        }
        if (!Character.isWhitespace(heard.charAt(heard.length() - 1))
                && (typed.isEmpty() || !Character.isWhitespace(typed.charAt(typed.length() - 1)))) {
            java.util.regex.Matcher m = WORD_START.matcher(after);
            if (m.find()) suffix = m.group();
        }
        String word = (prefix + typed.trim() + suffix).trim();
        String heardWord = prefix + heard + suffix;
        if (word.isEmpty()) return null;
        if (typed.isEmpty()) {
            if (heard.matches("(?s).*\\s.*") || prefix.isEmpty() && suffix.isEmpty()) return null;
            java.util.regex.Pattern whole = java.util.regex.Pattern.compile(
                    "(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(heardWord) + "(?![\\p{L}\\p{N}])",
                    java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
            if (!whole.matcher(dictated).find()) return null;
        }
        return new String[]{word, heardWord, prefix + typed};
    }

    /** The offer strip, above the keys (Big keys: big, in their language). */
    private void setUpFixStrip(LinearLayout root) {
        Context ctx = bigKeys != null ? bigKeys.getContext() : root.getContext();
        fixStrip = new FixOfferStrip(ctx, bigKeys != null, new FixOfferStrip.Listener() {
            @Override
            public void onAdd(FixedWords.Offer offer) {
                if (FixedWords.addToDictionary(RustInputMethodService.this, offer.word, offer.heard, offer.language)) {
                    fixStrip.showAdded(offer);
                } else {
                    fixStrip.hide();
                }
            }

            @Override
            public void onNo(FixedWords.Offer offer) {
                // A word already in the dictionary stays offered for its other spellings.
                if (offer.known) return;
                FixedWords.exclude(RustInputMethodService.this, offer.word, offer.heard, offer.language);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(6 * getResources().getDisplayMetrics().density);
        root.addView(fixStrip, 0, lp);
    }

    /** The last word before the cursor, with the spaces around it; or the selection. */
    private void deleteLastWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            beginHoldDelete(ic);
            deleteBackward();
            endHoldDelete(ic);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(200, 0);
        if (before == null || before.length() == 0) return;
        java.util.regex.Matcher m = LAST_WORD.matcher(before);
        if (m.find()) {
            beginHoldDelete(ic);
            // A dictated word deleted whole: what's typed next may be its fix.
            fixStartOver(before.subSequence(m.start(), before.length()).toString().trim());
            outcomes.onDelete(false, false);
            ic.deleteSurroundingText(before.length() - m.start(), 0);
            endHoldDelete(ic);
        }
    }

    // --- Undo for holding delete ------------------------------------------------

    /**
     * Holding delete (a word, then everything) as one step the keyboard can
     * undo itself: many apps leave text removed by an input method out of
     * their own undo history, so Undo (Ctrl+Z) alone couldn't bring it back.
     */
    private static final class HoldUndo {
        /** The field before the hold, and its cursor. */
        String text;
        int cursor;
        /** The field after it, and its cursor: Undo only acts while it is still so. */
        String after;
        int afterCursor;
        long at;
    }

    private HoldUndo holdUndo;
    /** True once {@link #holdUndo} was undone: Redo deletes it again. */
    private boolean holdUndone;
    /** Steps of one hold (a word at 0.5 s, everything at 1.5 s) count as one. */
    private static final long HOLD_STEP_MS = 2500;

    /** The field's whole text and the cursor in it, or null. */
    private static Object[] fieldText(InputConnection ic) {
        CharSequence before = ic.getTextBeforeCursor(100000, 0);
        CharSequence selected = ic.getSelectedText(0);
        CharSequence after = ic.getTextAfterCursor(100000, 0);
        // Over this much text, the field can't be read whole: the editor's undo only.
        if (before == null || after == null || before.length() >= 100000 || after.length() >= 100000) {
            return null;
        }
        String b = before.toString();
        return new Object[]{b + (selected == null ? "" : selected) + after, b.length()};
    }

    /** Before a hold step deletes: keeps the field, unless this hold already kept it. */
    private void beginHoldDelete(InputConnection ic) {
        Object[] now = fieldText(ic);
        if (now == null) {
            holdUndo = null;
            return;
        }
        boolean sameHold = holdUndo != null && !holdUndone
                && SystemClock.uptimeMillis() - holdUndo.at < HOLD_STEP_MS && now[0].equals(holdUndo.after);
        if (sameHold) return;
        holdUndo = new HoldUndo();
        holdUndo.text = (String) now[0];
        holdUndo.cursor = (Integer) now[1];
        holdUndone = false;
    }

    /** After a hold step deleted: what the field is now. */
    private void endHoldDelete(InputConnection ic) {
        if (holdUndo == null) return;
        Object[] now = fieldText(ic);
        if (now == null) {
            holdUndo = null;
            return;
        }
        holdUndo.after = (String) now[0];
        holdUndo.afterCursor = (Integer) now[1];
        holdUndo.at = SystemClock.uptimeMillis();
    }

    /**
     * Undo right after holding delete (nothing changed since) puts the text
     * back; Redo right after that deletes it again. False when it doesn't
     * apply: the editor's own undo takes over.
     */
    private boolean undoHoldDelete(InputConnection ic, boolean redo) {
        if (holdUndo == null || holdUndo.after == null || holdUndone != redo) return false;
        Object[] now = fieldText(ic);
        if (now == null || !now[0].equals(redo ? holdUndo.text : holdUndo.after)) {
            holdUndo = null;
            return false;
        }
        fixReset();
        replaceField(ic, redo ? holdUndo.after : holdUndo.text,
                redo ? holdUndo.afterCursor : holdUndo.cursor);
        holdUndone = !redo;
        return true;
    }

    /** Puts {@code text} in place of the field's whole text, with the cursor at {@code cursor}. */
    private static void replaceField(InputConnection ic, String text, int cursor) {
        CharSequence before = ic.getTextBeforeCursor(100000, 0);
        CharSequence selected = ic.getSelectedText(0);
        CharSequence after = ic.getTextAfterCursor(100000, 0);
        ic.beginBatchEdit();
        if (selected != null && selected.length() > 0) ic.commitText("", 1);
        ic.deleteSurroundingText(before == null ? 0 : before.length(), after == null ? 0 : after.length());
        ic.commitText(text, 1);
        int at = Math.max(0, Math.min(cursor, text.length()));
        ic.setSelection(at, at);
        ic.endBatchEdit();
    }

    private static final java.util.regex.Pattern LAST_WORD =
            java.util.regex.Pattern.compile("\\s*\\S+\\s*$");

    /** Empties the field: the text before, selected and after the cursor. */
    private void clearText() {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(100000, 0);
        CharSequence selected = ic.getSelectedText(0);
        CharSequence after = ic.getTextAfterCursor(100000, 0);
        boolean any = (before != null && before.length() > 0) || (selected != null && selected.length() > 0)
                || (after != null && after.length() > 0);
        if (!any) return;
        beginHoldDelete(ic);
        outcomes.onDelete(true, false);
        ic.beginBatchEdit();
        if (selected != null && selected.length() > 0) ic.commitText("", 1);
        ic.deleteSurroundingText(before == null ? 0 : before.length(), after == null ? 0 : after.length());
        ic.endBatchEdit();
        endHoldDelete(ic);
    }

    /**
     * The compact keyboard's Read key: reads the field aloud in the voice
     * model's language (English with EN, the MULTI language otherwise), or
     * stops reading.
     */
    private void toggleReading() {
        if (reader == null) {
            reader = new ReadAloud(this, Locale.ENGLISH, this::getCurrentInputConnection,
                    new ReadAloud.Listener() {
                        @Override
                        public void onReading(boolean reading) {
                            if (readKey != null) readKey.setSelected(reading);
                        }

                        @Override
                        public void onMessage(int text) {
                            if (statusView != null && !isRecording) statusView.setText(text);
                        }
                    });
        }
        if (!reader.isReading()) {
            reader.setLocale(BigKeysPrefs.locale(this, ModelStore.startWithEnglish(this)));
        }
        reader.toggle();
    }

    /** Any typing or action stops reading aloud, on both keyboards. */
    private void stopReading() {
        if (reader != null) reader.stop();
        if (bigKeys != null) bigKeys.stopRead();
    }

    /**
     * Selects all of the field's text through the editor's own action;
     * editors without one get the selection set from the extracted text.
     */
    private void selectAll() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (ic.performContextMenuAction(android.R.id.selectAll)) return;
        android.view.inputmethod.ExtractedText et =
                ic.getExtractedText(new android.view.inputmethod.ExtractedTextRequest(), 0);
        if (et != null && et.text != null) {
            ic.setSelection(0, et.text.length());
        }
    }

    private void insertSpace() {
        stopReading();
        finishFixWord(-1);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            outcomes.onEdit(Metrics.Edit.KEY);
            ic.commitText(" ", 1);
        }
    }

    /**
     * Stops capture and hands the audio to transcription. Audio focus is
     * released right away, so paused media can resume while the (possibly
     * long) transcription runs.
     */
    private void finishCapture() {
        stopRecording();
        releaseAudioFocus();
        updateRecordButtonUI(false);
    }

    private void releaseAudioFocus() {
        if (pauseAudioActive) {
            audioPauser.abandon(this);
            pauseAudioActive = false;
        }
    }

    /**
     * Leaves the voice keyboard. There is no previous keyboard when ours was
     * picked in the system settings (common on Android TV) or after the input
     * method history was reset; then fall back to the next enabled keyboard,
     * and finally to the system picker, so the button never does nothing.
     */
    /**
     * The enter key: the editor's action (Go, Search, Send, Next), or a new
     * line where there's none or the editor asks for new lines.
     */
    private void pressEnter() {
        stopReading();
        finishFixWord(-1);
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            android.view.inputmethod.EditorInfo editorInfo = getCurrentInputEditorInfo();
            if (editorInfo == null) {
                outcomes.onEdit(Metrics.Edit.KEY);
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
                return;
            }
            int imeOptions = editorInfo.imeOptions;
            int action = imeOptions & android.view.inputmethod.EditorInfo.IME_MASK_ACTION;
            boolean noEnterAction = (imeOptions & android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;

            // If the editor flags IME_FLAG_NO_ENTER_ACTION (e.g. multi-line fields in
            // messaging apps like Signal), or if there's no meaningful action, insert a
            // newline. Otherwise perform the editor action (Go, Search, Send, etc.).
            if (!noEnterAction && (
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH ||
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                    action == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT)) {
                outcomes.onSubmit(action == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                        ? Metrics.Via.NEXT : Metrics.Via.ENTER);
                ic.performEditorAction(action);
            } else {
                // A new line in a multi-line field is an edit; Enter in a
                // single-line field submits it (Done, or the app's own action).
                boolean multiLine = (editorInfo.inputType
                        & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
                if (multiLine) {
                    outcomes.onEdit(Metrics.Edit.KEY);
                } else {
                    outcomes.onSubmit(Metrics.Via.ENTER);
                }
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
            }
        }
    }

    /** The switch-keyboard key, or EN / MULTI held: a recording is written first. */
    private void onSwitchKeyboardKey() {
        if (isRecording) {
            pendingSwitchBack = true;
            finishCapture();
        } else {
            switchAwayFromVoiceKeyboard();
        }
    }

    private void switchAwayFromVoiceKeyboard() {
        // Only that it happened: never which keyboard.
        Metrics.recordSwitch(this, shownLayout(), Metrics.Layout.OTHER_KEYBOARD, Metrics.SwitchedBy.KEY);
        if (switchToLastKeyboard() || switchToNextKeyboard()) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showInputMethodPicker();
    }

    // InputMethodService#switchToPreviousInputMethod / #switchToNextInputMethod
    // only exist since API 28; older versions take the window token.
    @SuppressWarnings("deprecation")
    private boolean switchToLastKeyboard() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return switchToPreviousInputMethod();
            }
            IBinder token = imeWindowToken();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            return token != null && imm != null && imm.switchToLastInputMethod(token);
        } catch (RuntimeException e) {
            Log.w(TAG, "switching to the previous keyboard failed", e);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean switchToNextKeyboard() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return switchToNextInputMethod(false);
            }
            IBinder token = imeWindowToken();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            return token != null && imm != null && imm.switchToNextInputMethod(token, false);
        } catch (RuntimeException e) {
            Log.w(TAG, "switching to the next keyboard failed", e);
            return false;
        }
    }

    private IBinder imeWindowToken() {
        android.app.Dialog window = getWindow();
        if (window == null || window.getWindow() == null) return null;
        return window.getWindow().getAttributes().token;
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        boolean wasVisible = windowVisible;
        windowVisible = true;
        if (isRecording) {
            // A background recording is still running (record-in-background
            // setting): restore the recording UI.
            updateRecordButtonUI(true);
            return;
        }
        if (wasVisible) {
            // Not a real hidden -> shown transition (e.g. a cursor tap in the
            // text area); never auto-start a recording from here.
            return;
        }
        warmUpModel();
        if (new File(getFilesDir(), "auto_record").exists()
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED) {
            autoRecordWhenVisible(AUTO_RECORD_VISIBILITY_TRIES);
        }
    }

    /** How often auto-record re-checks that the keyboard became visible (100 ms apart). */
    private static final int AUTO_RECORD_VISIBILITY_TRIES = 6;

    /**
     * Starts the auto-record only once the keyboard can actually be seen.
     * When another keyboard hands over (e.g. FUTO's mic key) and this keyboard
     * starts cold, Android can report the window as shown before the view is
     * laid out and visible; recording then would run with no way to see or
     * stop it. So wait for a real, laid-out view, nudging the layout (the same
     * fix as for the cold-start insets), and skip auto-record if it never
     * shows: tapping the record button still works once it does.
     */
    private void autoRecordWhenVisible(int triesLeft) {
        View view = inputView;
        if (view == null) return;
        view.postDelayed(() -> {
            if (!windowVisible || isRecording) return;
            View current = inputView;
            if (current != null && isInputViewShown() && current.isShown()
                    && current.getHeight() > 0) {
                startAutoRecording();
            } else if (triesLeft > 1) {
                if (current != null) {
                    current.requestApplyInsets();
                    current.requestLayout();
                }
                autoRecordWhenVisible(triesLeft - 1);
            } else {
                Log.w(TAG, "keyboard view not visible; auto-record skipped");
            }
        }, triesLeft == AUTO_RECORD_VISIBILITY_TRIES ? 0 : 100);
    }

    private void startAutoRecording() {
        if (isPauseAudioEnabled()) {
            audioPauser.request(this);
            pauseAudioActive = true;
        }
        rememberRecordingApp();
        beginRecording();
        updateRecordButtonUI(true);
    }

    /**
     * Always show the keyboard view. By default Android hides an IME's view
     * (while still reporting the window as shown) when it believes a
     * hardware keyboard is present, which can also be the case for a moment
     * while the keyboard starts cold. A voice keyboard has nothing to offer
     * without its view.
     */
    @Override
    public boolean onEvaluateInputViewShown() {
        super.onEvaluateInputViewShown();
        return true;
    }

    /**
     * Starts loading the selected model as soon as the keyboard appears, so it
     * has a head start on the recording: after a dictation with the other
     * model it was unloaded, and loading takes a few seconds. Does nothing if
     * it is loaded or loading already. Skipped while a dictation is still
     * being transcribed, so a load doesn't slow that down; the recording
     * start loads it then anyway.
     */
    private void warmUpModel() {
        if (lastStatus.contains("Transcribing") || lastStatus.contains("Processing")
                || !ModelStore.hasAnyModel(this)) {
            return;
        }
        try {
            setModelChoice(ModelStore.startWithEnglish(this));
        } catch (Throwable t) {
            Log.w(TAG, "warm-up failed", t);
        }
    }

    /**
     * Starts capture with the model choice currently saved (it may have been
     * changed in the app since the switch was last shown).
     */
    private void beginRecording() {
        stopReading();
        finishFixWord(-1);
        // In case it was freed since the keyboard opened (idle for 5 minutes).
        LlmEngine.warmUp(this);
        refreshModelKey();
        setModelChoice(ModelStore.startWithEnglish(this));
        startRecording();
    }

    private void rememberRecordingApp() {
        EditorInfo info = getCurrentInputEditorInfo();
        recordingPackage = info != null ? info.packageName : null;
        // Called right before every recording start, while the keyboard is
        // on screen: the only moment Android lets us start the microphone
        // foreground service that keeps capturing after an app switch.
        if (!isStopOnHideEnabled()) {
            BackgroundRecordingService.start(this);
        }
    }

    /**
     * Whether the focused field belongs to the app the dictation was recorded
     * in. Unknown on either side counts as the same app (the old behaviour),
     * so a missing package name never loses text.
     */
    private boolean isRecordingApp() {
        if (recordingPackage == null) return true;
        EditorInfo info = getCurrentInputEditorInfo();
        return info == null || info.packageName == null
                || recordingPackage.equals(info.packageName);
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        windowVisible = false;
        stopReading();
        fixReset();
        if (fixStrip != null) fixStrip.hide();
        showClipboardPanel(false);
        if (bigKeys != null) bigKeys.onHidden();
        if (voiceEditPanel != null) voiceEditPanel.hide();
        if (abPanel != null) abPanel.hide();
        dismissPunctuation();
        if (isRecording) {
            if (isStopOnHideEnabled()) {
                // Opt-in behavior: discard the recording when the keyboard hides.
                if (voiceEditPending) {
                    recordVoiceEditEnd(Metrics.Result.CANCELLED, false, voiceEditOriginal);
                } else {
                    recordDictationEnd(Metrics.Result.CANCELLED, false);
                }
                voiceEditPending = false;
                try {
                    cancelRecording();
                } catch (Throwable t) {
                    Log.w(TAG, "cancelRecording failed, falling back to stopRecording", t);
                    try { stopRecording(); } catch (Throwable ignored) { }
                }
                updateRecordButtonUI(false);
                dictationInFlight = false;
            } else {
                // Default: keep recording in the background. The transcription
                // is committed on return (or held in pendingCommitText).
                return;
            }
        }
        releaseAudioFocus();
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        // Another field: its dictations are its own.
        if (!restarting) {
            dictated.setLength(0);
            fixReset();
            if (fixStrip != null) fixStrip.hide();
        }
        inputActive = isTextEditor(attribute);
        // An app that empties its field after sending may restart the input
        // instead of reporting a selection change.
        if (restarting && attribute != null && attribute.initialSelStart == 0
                && attribute.initialSelEnd == 0) {
            // Sent with the app's own button: a fixed word just before still counts.
            if (fixPending()) finishFixWord(0);
            checkFieldEmptied();
        }
    }

    /**
     * Since Android 11 the keyboard also gets onStartInput for windows without
     * any text field (e.g. the launcher after pressing Home, or a browser
     * between page focus changes), with a placeholder EditorInfo. Text
     * committed there is silently lost, so it doesn't count as an editor.
     * Terminal-style views that really use TYPE_NULL still have a view id.
     */
    private static boolean isTextEditor(EditorInfo info) {
        return info != null && !(info.inputType == android.text.InputType.TYPE_NULL
                && info.initialSelStart < 0 && info.fieldId == 0);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        inputActive = true;
        // A language model may have been imported since the keyboard was built.
        updateCleanupKey();
        // Load the language model now, so the clean-up after a dictation
        // doesn't wait for it.
        LlmEngine.warmUp(this);
        // Rebuild the keyboard if the theme preference changed while this
        // (long-lived) keyboard service stayed alive, so it matches the app
        // setting.
        // Also when Big keys was turned on or off, or its settings changed.
        // Big keys also follow the voice model's language, which may have been
        // switched in the app.
        if (inputView != null
                && (ThemePrefs.isNight(ThemePrefs.wrapForNight(this, ThemePrefs.getMode(this))) != viewIsNight
                        || BigKeysPrefs.isEnabled(this) != (bigKeys != null)
                        // (The keyboard height setting applies to both keyboards.)
                        || BigKeysPrefs.stamp(this) != bigKeysStamp
                        || (bigKeys != null && ModelStore.startWithEnglish(this) != bigKeysEnglish))) {
            rebuildInputView();
        }
        // The English model may have been added or removed in the app.
        if (!isRecording) refreshModelKey();
        // Another field, or the same one again: is its text already clean?
        if (mainHandler != null) {
            mainHandler.removeCallbacks(checkAlreadyClean);
            mainHandler.post(checkAlreadyClean);
        }
        // Number and phone fields start on the number pad, fields that ask
        // for letters (the dictionary's) on letters, others on voice.
        if (!restarting && !isRecording) {
            int inputClass = info == null ? 0 : info.inputType & EditorInfo.TYPE_MASK_CLASS;
            int layout = inputClass == EditorInfo.TYPE_CLASS_NUMBER
                    || inputClass == EditorInfo.TYPE_CLASS_PHONE ? LAYOUT_NUMBERS
                    : info != null && OPEN_ON_LETTERS.equals(info.privateImeOptions) ? LAYOUT_LETTERS
                    : bigKeys != null && !BigKeysPrefs.startOnSpeak(this) ? LAYOUT_LETTERS
                    : LAYOUT_VOICE;
            switchLayout(layout, Metrics.SwitchedBy.AUTO);
        }
        if (bigKeys != null) bigKeys.setEnterLabel(bigEnterLabel(info));
        // A field is focused and the input connection is live again — commit any
        // text that finished transcribing while nothing was focused.
        flushPendingText();
        // Whatever was copied while another keyboard was in use is only
        // readable now that this one is active: add it to the list.
        captureClipboard();
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        inputActive = false;
        // The field was left: whatever dictations were open there weren't sent from the keyboard.
        outcomes.onLeave();
    }

    private void updateRecordButtonUI(boolean recording) {
        boolean wasRecording = isRecording;
        isRecording = recording;
        // Keep the screen awake while recording so it never sleeps mid-capture
        // and cuts the recording short. Cleared automatically once we stop.
        if (inputView != null) {
            inputView.setKeepScreenOn(recording);
        }
        tintRecordButton(recording);
        if (cancelButton != null) {
            cancelButton.setVisibility(recording ? View.VISIBLE : View.GONE);
        }
        updateCleanupKey();
        mainHandler.removeCallbacks(recordingTimer);
        if (statusView != null) {
            // Red status while recording, like the button; normal otherwise.
            statusView.setTextColor(MaterialColors.getColor(statusView, recording
                    ? androidx.appcompat.R.attr.colorError
                    : com.google.android.material.R.attr.colorOnSurfaceVariant));
        }
        if (recording) {
            // The record area (with its stop button) must be visible.
            Metrics.Layout from = shownLayout();
            showClipboardPanel(false);
            showLayout(LAYOUT_VOICE);
            Metrics.recordSwitch(this, from, shownLayout(), Metrics.SwitchedBy.AUTO);
            // Restoring the UI of a recording that kept running in the
            // background must not restart its timer.
            if (!wasRecording) recordingStartedAt = SystemClock.elapsedRealtime();
            recordingTimer.run();
        } else {
            if (wasRecording) {
                recordingStoppedAt = SystemClock.elapsedRealtime();
                // A dictation now waits for its transcript (cancelling clears it).
                dictationInFlight = !voiceEditPending;
            }
            // Capture is over (stopped, cancelled or failed): the mic no
            // longer needs keeping open, stop the service.
            BackgroundRecordingService.stop(this);
            statusView.setText(R.string.voice_processing);
            if (micLevelView != null) micLevelView.setLevel(0f);
        }
    }

    /**
     * The round record button: idle = primary container with a mic ("tap to
     * record"); recording = red (error color) with a stop square ("tap to
     * stop"), and a red mic-level glow, so a running recording can't be
     * mistaken for an idle keyboard.
     */
    private void tintRecordButton(boolean recording) {
        int circleAttr = recording
                ? androidx.appcompat.R.attr.colorError
                : com.google.android.material.R.attr.colorPrimaryContainer;
        int iconAttr = recording
                ? com.google.android.material.R.attr.colorOnError
                : com.google.android.material.R.attr.colorOnPrimaryContainer;
        if (recordCircle != null) {
            recordCircle.setBackgroundTintList(ColorStateList.valueOf(
                    MaterialColors.getColor(recordCircle, circleAttr)));
        }
        if (micIcon != null) {
            micIcon.setImageResource(recording ? R.drawable.ic_stop : R.drawable.ic_mic);
            micIcon.setColorFilter(MaterialColors.getColor(micIcon, iconAttr));
        }
        if (micLevelView != null) {
            micLevelView.setColor(MaterialColors.getColor(micLevelView, recording
                    ? androidx.appcompat.R.attr.colorError
                    : androidx.appcompat.R.attr.colorPrimary));
        }
    }

    /**
     * Switches between the English and the international model. Allowed
     * until the recording stops: the model selected then transcribes it.
     */
    private void switchModel() {
        boolean english = !ModelStore.useEnglish(this);
        ModelStore.setUseEnglish(this, english);
        try {
            setModelChoice(english);
        } catch (Throwable t) {
            Log.e(TAG, "setModelChoice failed", t);
        }
        refreshModelKey();
        // Big keys speak the model's language: redraw them in it.
        // (Posted: the key that was tapped belongs to the view being replaced.)
        if (bigKeys != null && ModelStore.startWithEnglish(this) != bigKeysEnglish) {
            mainHandler.post(() -> {
                if (bigKeys != null && ModelStore.startWithEnglish(this) != bigKeysEnglish) rebuildInputView();
            });
        }
    }

    /** Builds the keyboard's view again (theme, Big keys settings or language changed). */
    private void rebuildInputView() {
        View rebuilt = onCreateInputView();
        setInputView(rebuilt);
        // The window already dispatched its insets to the old view; ask
        // for a new pass so the replacement gets its navigation-bar
        // padding (otherwise the bottom key row is cut off).
        rebuilt.requestApplyInsets();
    }

    /**
     * The keyboard's look: Material 3, with Material You dynamic color, on a
     * night-aware context.
     */
    private static Context themed(Context night) {
        return DynamicColors.wrapContextIfAvailable(new ContextThemeWrapper(night, R.style.AppTheme));
    }

    /**
     * The model key shows the current model: "EN" or "MULTI" (international).
     * Text, not a globe: the switch-keyboard key already has the globe.
     */
    private void refreshModelKey() {
        if (modelKey == null) return;
        boolean offered = ModelStore.hasEnglishModel(this);
        modelKey.setVisibility(offered ? View.VISIBLE : View.GONE);
        boolean english = offered && ModelStore.useEnglish(this);
        modelKey.setText(english
                ? R.string.ime_model_english_short : R.string.ime_model_international_short);
        modelKey.setContentDescription(getString(english
                ? R.string.model_choice_english : R.string.model_choice_international)
                + ". " + getString(R.string.ime_model_hold_desc));
        refreshBigKeys();
    }

    /**
     * "● 0:07" under the record button while recording (the red stop button
     * says the rest); for a voice edit, "● 0:07 · Say how to change the text…".
     */
    private void updateRecordingTime() {
        if (statusView == null || !isRecording) return;
        long secs = Math.max(0, (SystemClock.elapsedRealtime() - recordingStartedAt) / 1000);
        String time = String.format(Locale.ROOT, "● %d:%02d", secs / 60, secs % 60);
        statusView.setText(voiceEditPending
                ? time + " · " + getString(R.string.ime_voice_edit_listening) : time);
    }

    // --- Other layouts: number pad, letters, symbols, emoji ------------------

    /**
     * privateImeOptions of a field that should open on the letters layout:
     * the dictionary's fields, where words are typed in their exact spelling.
     */
    static final String OPEN_ON_LETTERS = "dev.notune.transcribe.openOnLetters";

    /**
     * privateImeOptions of a field whose dictations are inserted as
     * transcribed, without the dictionary: its "Also heard as" field, where
     * a dictation shows how the speech model writes a word.
     */
    static final String RAW_DICTATION = "dev.notune.transcribe.rawDictation";

    static final int LAYOUT_VOICE = 0;
    static final int LAYOUT_NUMBERS = 1;
    static final int LAYOUT_LETTERS = 2;
    static final int LAYOUT_SYMBOLS = 3;
    static final int LAYOUT_EMOJI = 4;

    // Keys that aren't characters. "@n" after one sets its width (default 1).
    /** The layout key: goes round the layouts; held, all of them. */
    private static final String KEY_NEXT = "{next}";
    private static final String KEY_SHIFT = "{shift}";
    private static final String KEY_SPACE = "{space}";
    private static final String KEY_BACKSPACE = "{back}";
    private static final String KEY_ENTER = "{enter}";
    /** Full stop; held, the punctuation popup. */
    private static final String KEY_DOT = "{dot}";
    /** Empty room (half a key at each end of the letters' middle row). */
    private static final String KEY_GAP = "{gap}";

    /**
     * The number pad: 1 to 9 in a 3 × 3 block like a dial pad, 0 under 8,
     * delete, space and comma down the right; the layout key bottom left,
     * as on every layout. All keys one width, so the columns line up.
     */
    private static final String[][] NUMBER_KEYS = {
            {"1", "2", "3", KEY_BACKSPACE},
            {"4", "5", "6", KEY_SPACE},
            {"7", "8", "9", ","},
            {KEY_NEXT, "0", ".", KEY_ENTER},
    };

    private static final String[][] LETTER_KEYS = {
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {KEY_GAP + "@0.5", "a", "s", "d", "f", "g", "h", "j", "k", "l", KEY_GAP + "@0.5"},
            {KEY_SHIFT + "@1.5", "z", "x", "c", "v", "b", "n", "m", KEY_BACKSPACE + "@1.5"},
            {KEY_NEXT + "@1.5", ",", KEY_SPACE + "@5", KEY_DOT, KEY_ENTER + "@1.5"},
    };

    private static final String[][] SYMBOL_KEYS = {
            {"~", "@", "#", "€", "$", "%", "&", "*", "(", ")"},
            {"-", "+", "=", "/", "\\", "_", "<", ">", "[", "]"},
            {"'", "\"", ":", ";", "!", "?", "|", KEY_BACKSPACE + "@1.5"},
            {KEY_NEXT + "@1.5", ",", KEY_SPACE + "@5", ".", KEY_ENTER + "@1.5"},
    };

    private static final String[] EMOJI_BOTTOM_KEYS = {
            KEY_NEXT + "@1.5", KEY_SPACE + "@5", KEY_BACKSPACE + "@1.5", KEY_ENTER + "@1.5",
    };

    /** The emoji category shown on the emoji layout. */
    private int emojiCategory;

    /** The order the layout key goes round: voice, letters, numbers, symbols, emoji. */
    static int nextLayout(int mode) {
        switch (mode) {
            case LAYOUT_VOICE: return LAYOUT_LETTERS;
            case LAYOUT_LETTERS: return LAYOUT_NUMBERS;
            case LAYOUT_NUMBERS: return LAYOUT_SYMBOLS;
            case LAYOUT_SYMBOLS: return LAYOUT_EMOJI;
            default: return LAYOUT_VOICE;
        }
    }

    /** The layouts of the hold strip, in its order, then ⌨ (another keyboard). */
    private static final int[] STRIP_LAYOUTS = {LAYOUT_VOICE, LAYOUT_LETTERS, LAYOUT_NUMBERS, LAYOUT_SYMBOLS, LAYOUT_EMOJI};

    /**
     * The layout key held: a strip above it with every layout (🎤 ABC 123
     * #+= 😊, the one shown lit) and ⌨ another keyboard, like the accents.
     */
    private void showLayoutMenu(View anchor) {
        String[] marks = {"🎤", getString(R.string.ime_layout_letters_short),
                getString(R.string.ime_layout_numbers_short), getString(R.string.ime_layout_symbols_short),
                "😊", "⌨"};
        int current = 0;
        for (int i = 0; i < STRIP_LAYOUTS.length; i++) {
            if (STRIP_LAYOUTS[i] == layoutMode) current = i;
        }
        showMarks(anchor, marks, R.string.layout_hold_desc, false, current, mark -> {
            for (int i = 0; i < STRIP_LAYOUTS.length; i++) {
                if (marks[i].equals(mark)) {
                    switchLayout(STRIP_LAYOUTS[i]);
                    return;
                }
            }
            onSwitchKeyboardKey();
        });
    }

    /** What the full stop's long press offers. */
    static final String[] PUNCTUATION = {"!", "?", ";", ":", "…", "'", "\"", "-"};
    /** Marks of the hold strip that get a space after them, like the full stop. */
    static final String SPACED_MARKS = "!?;:…";

    /** What a vowel's (or c's) long press offers on the letters keyboards (French, Dutch, German…). */
    static final java.util.Map<String, String[]> ACCENTS = new java.util.HashMap<>();
    static {
        ACCENTS.put("a", new String[] {"à", "â", "ä", "á", "æ"});
        ACCENTS.put("e", new String[] {"é", "è", "ê", "ë"});
        ACCENTS.put("i", new String[] {"î", "ï", "í", "ì"});
        ACCENTS.put("o", new String[] {"ô", "ö", "ó", "ò", "œ"});
        ACCENTS.put("u", new String[] {"ù", "û", "ü", "ú"});
        ACCENTS.put("c", new String[] {"ç"});
    }

    /** Two taps on shift within this many milliseconds lock capitals. */
    private static final long CAPS_LOCK_DOUBLE_TAP_MS = 400;

    /** A layout key was tapped. */
    private void switchLayout(int mode) {
        switchLayout(mode, Metrics.SwitchedBy.KEY);
    }

    /** Shows a layout, and counts the switch if what's shown changed. */
    private void switchLayout(int mode, Metrics.SwitchedBy by) {
        stopReading();
        Metrics.Layout from = shownLayout();
        showLayout(mode);
        Metrics.recordSwitch(this, from, shownLayout(), by);
    }

    /** What the keyboard shows now, for the metrics. */
    private Metrics.Layout shownLayout() {
        if (clipboardPanel != null && clipboardPanel.getVisibility() == View.VISIBLE
                && layoutMode == LAYOUT_VOICE) {
            return Metrics.Layout.CLIPBOARD;
        }
        if (bigKeys != null && bigKeys.isClipboardShown() && layoutMode == LAYOUT_VOICE) {
            return Metrics.Layout.CLIPBOARD;
        }
        switch (layoutMode) {
            case LAYOUT_NUMBERS: return Metrics.Layout.NUMBERS;
            case LAYOUT_LETTERS: return Metrics.Layout.LETTERS;
            case LAYOUT_SYMBOLS: return Metrics.Layout.SYMBOLS;
            case LAYOUT_EMOJI: return Metrics.Layout.EMOJI;
            default: return Metrics.Layout.VOICE;
        }
    }

    /**
     * Shows a layout in place of the voice keys (the record area and the
     * bottom row), or the voice keys again. Recording always shows the
     * voice keys: the stop button must stay reachable.
     */
    private void showLayout(int mode) {
        if (panel == null || panel.getParent() == null) return;
        if (isRecording) mode = LAYOUT_VOICE;
        if (mode != LAYOUT_LETTERS) {
            shiftOn = false;
            capsLock = false;
        }
        if (mode != LAYOUT_VOICE) showClipboardPanel(false);
        dismissPunctuation();
        if (bigKeys != null) {
            layoutMode = mode;
            bigKeys.show(mode);
            return;
        }
        layoutMode = mode;
        boolean voice = mode == LAYOUT_VOICE;
        if (!voice) buildPanel(mode);
        View root = (View) panel.getParent();
        panel.setVisibility(voice ? View.GONE : View.VISIBLE);
        root.findViewById(R.id.ime_main_area).setVisibility(voice ? View.VISIBLE : View.GONE);
        root.findViewById(R.id.ime_bottom_row).setVisibility(voice ? View.VISIBLE : View.GONE);
    }

    /** Fills the panel with a layout's keys: rows sharing its height. */
    private void buildPanel(int mode) {
        dismissPunctuation(); // its key is about to go
        panel.removeAllViews();
        float dp = getResources().getDisplayMetrics().density;
        if (mode == LAYOUT_EMOJI) {
            buildEmojiPanel(dp);
            return;
        }
        String[][] rows = mode == LAYOUT_NUMBERS ? NUMBER_KEYS
                : mode == LAYOUT_SYMBOLS ? SYMBOL_KEYS : LETTER_KEYS;
        // The number pad has big keys; letters and symbols are tighter.
        int hGap = Math.round((mode == LAYOUT_NUMBERS ? 8 : 5) * dp);
        int textStyle = mode == LAYOUT_NUMBERS
                ? com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall
                : com.google.android.material.R.style.TextAppearance_Material3_TitleLarge;
        for (int r = 0; r < rows.length; r++) {
            LinearLayout.LayoutParams rowParams =
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            if (r > 0) rowParams.topMargin = Math.round(8 * dp);
            panel.addView(buildRow(rows[r], hGap, textStyle), rowParams);
        }
    }

    /** Emoji: a scrolling grid, with a row of keys below it. */
    /** The emoji layout: a tab per category above the category's emoji, eight a row. */
    private void buildEmojiPanel(float dp) {
        Context ctx = panel.getContext();
        LinearLayout tabs = new LinearLayout(ctx);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        for (int t = 0; t < EmojiData.ICONS.length; t++) {
            final int category = t;
            TextView tab = new TextView(ctx);
            tab.setText(EmojiData.ICONS[t]);
            tab.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
            tab.setGravity(android.view.Gravity.CENTER);
            tab.setBackgroundResource(R.drawable.bg_ime_key_toggle);
            tab.setSelected(t == emojiCategory);
            tab.setContentDescription(getString(EmojiData.NAMES[t]));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                emojiCategory = category;
                buildPanel(LAYOUT_EMOJI);
            });
            LinearLayout.LayoutParams tabParams = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            if (t > 0) tabParams.setMarginStart(Math.round(2 * dp));
            tabs.addView(tab, tabParams);
        }
        panel.addView(tabs, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(36 * dp)));
        android.widget.ScrollView scroll = new android.widget.ScrollView(ctx);
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(grid);
        String[] emoji = EmojiData.EMOJI[emojiCategory];
        int perRow = 8;
        int cellHeight = Math.round(44 * dp);
        for (int i = 0; i < emoji.length; i += perRow) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < perRow; c++) {
                TextView cell = new TextView(ctx);
                LinearLayout.LayoutParams cellParams =
                        new LinearLayout.LayoutParams(0, cellHeight, 1f);
                if (i + c < emoji.length) {
                    String e = emoji[i + c];
                    cell.setText(e);
                    cell.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 24);
                    cell.setGravity(android.view.Gravity.CENTER);
                    cell.setBackgroundResource(android.R.drawable.list_selector_background);
                    cell.setOnClickListener(v -> commitKey(e));
                }
                row.addView(cell, cellParams);
            }
            grid.addView(row);
        }
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = Math.round(4 * dp);
        panel.addView(scroll, scrollParams);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(44 * dp));
        rowParams.topMargin = Math.round(8 * dp);
        panel.addView(buildRow(EMOJI_BOTTOM_KEYS, Math.round(5 * dp),
                com.google.android.material.R.style.TextAppearance_Material3_TitleLarge), rowParams);
    }

    /** One row of keys; "key@2" is a key twice as wide as the others. */
    @SuppressLint("ClickableViewAccessibility")
    private LinearLayout buildRow(String[] keys, int hGap, int textStyle) {
        Context ctx = panel.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int iconColor = MaterialColors.getColor(panel,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        boolean first = true;
        for (String spec : keys) {
            String key = spec;
            float weight = 1f;
            int at = spec.lastIndexOf('@');
            if (spec.startsWith("{") && at > 0) {
                key = spec.substring(0, at);
                weight = Float.parseFloat(spec.substring(at + 1));
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
            if (key.equals(KEY_GAP)) {
                row.addView(new View(ctx), params);
                continue;
            }
            if (!first) params.setMarginStart(hGap);
            first = false;
            row.addView(createKey(ctx, key, textStyle, iconColor), params);
        }
        return row;
    }

    /** A key of the panel: an icon, a label (ABC, 123, #+=) or a character. */
    @SuppressLint("ClickableViewAccessibility")
    private View createKey(Context ctx, String key, int textStyle, int iconColor) {
        int icon = 0;
        int description = 0;
        String label = null;
        switch (key) {
            case KEY_NEXT: {
                // Named after where it goes next: ABC, 123, #+=, the emoji or the mic.
                int target = nextLayout(layoutMode);
                if (target == LAYOUT_VOICE) {
                    icon = R.drawable.ic_mic;
                    description = R.string.ime_layout_voice;
                } else if (target == LAYOUT_EMOJI) {
                    icon = R.drawable.ic_emoji;
                    description = R.string.ime_layout_emoji;
                } else {
                    label = getString(target == LAYOUT_LETTERS ? R.string.ime_layout_letters_short
                            : target == LAYOUT_NUMBERS ? R.string.ime_layout_numbers_short
                            : R.string.ime_layout_symbols_short);
                    description = target == LAYOUT_LETTERS ? R.string.ime_layout_letters
                            : target == LAYOUT_NUMBERS ? R.string.ime_layout_numbers : R.string.ime_layout_symbols;
                }
                break;
            }
            case KEY_SPACE: icon = R.drawable.ic_space; description = R.string.big_space_desc; break;
            case KEY_BACKSPACE: icon = R.drawable.ic_backspace; description = R.string.ime_backspace; break;
            case KEY_ENTER: icon = R.drawable.ic_enter; description = R.string.ime_enter; break;
            case KEY_SHIFT:
                icon = capsLock ? R.drawable.ic_shift_lock
                        : shiftOn ? R.drawable.ic_shift_on : R.drawable.ic_shift;
                description = capsLock ? R.string.ime_caps_lock : R.string.ime_shift;
                break;
            default: break;
        }
        View view;
        if (key.equals(KEY_DOT)) {
            view = createDotKey(ctx, textStyle);
        } else if (icon != 0) {
            android.widget.ImageView image = new android.widget.ImageView(ctx);
            image.setImageResource(icon);
            image.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            image.setContentDescription(getString(description));
            image.setImageTintList(ColorStateList.valueOf(iconColor));
            view = image;
        } else {
            TextView text = new TextView(ctx);
            text.setGravity(android.view.Gravity.CENTER);
            if (label != null) {
                text.setText(label);
                text.setContentDescription(getString(description));
                text.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge);
                text.setTextColor(iconColor);
            } else {
                boolean letter = key.length() == 1 && Character.isLetter(key.charAt(0));
                text.setText(letter && shiftOn ? key.toUpperCase(Locale.ROOT) : key);
                text.setTextAppearance(textStyle);
                text.setTextColor(MaterialColors.getColor(text,
                        com.google.android.material.R.attr.colorOnSurface));
            }
            view = text;
        }
        switch (key) {
            case KEY_NEXT:
                view.setOnClickListener(v -> switchLayout(nextLayout(layoutMode)));
                view.setOnLongClickListener(v -> {
                    showLayoutMenu(v);
                    return true;
                });
                view.setContentDescription(getString(description) + ". " + getString(R.string.layout_hold_desc));
                break;
            case KEY_SHIFT:
                view.setOnClickListener(v -> {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (capsLock) {
                        // A tap ends caps lock.
                        capsLock = false;
                        shiftOn = false;
                    } else if (shiftOn && now - lastShiftTap <= CAPS_LOCK_DOUBLE_TAP_MS) {
                        // Second tap of a double tap: lock capitals.
                        capsLock = true;
                    } else {
                        shiftOn = !shiftOn;
                    }
                    lastShiftTap = now;
                    buildPanel(LAYOUT_LETTERS);
                });
                break;
            case KEY_SPACE:
                view.setOnTouchListener(spaceTouch);
                view.setOnClickListener(v -> insertSpace());
                break;
            case KEY_BACKSPACE:
                view.setOnTouchListener(backspaceTouch);
                view.setOnClickListener(v -> deleteBackward());
                break;
            case KEY_ENTER: view.setOnClickListener(v -> pressEnter()); break;
            case KEY_DOT: break; // bound in createDotKey
            default:
                // The letters' comma behaves like the full stop key (a space after it).
                view.setOnClickListener(v -> {
                    if (",".equals(key) && layoutMode == LAYOUT_LETTERS) typePunctuation(",");
                    else typeLetter(key);
                });
                String[] accents = layoutMode == LAYOUT_LETTERS ? ACCENTS.get(key) : null;
                if (accents != null) {
                    view.setOnLongClickListener(v -> {
                        boolean capital = shiftOn;
                        String[] shown = new String[accents.length];
                        for (int i = 0; i < accents.length; i++) {
                            shown[i] = capital ? accents[i].toUpperCase(Locale.ROOT) : accents[i];
                        }
                        showMarks(v, shown, R.string.ime_accents, false, this::typeLetter);
                        return true;
                    });
                }
                break;
        }
        view.setBackgroundResource(R.drawable.bg_ime_key);
        if (key.equals(KEY_ENTER)) {
            // Enter stands out, as on other keyboards.
            view.setBackgroundTintList(ColorStateList.valueOf(MaterialColors.getColor(view,
                    com.google.android.material.R.attr.colorPrimaryContainer)));
            ((android.widget.ImageView) view).setImageTintList(ColorStateList.valueOf(
                    MaterialColors.getColor(view,
                            com.google.android.material.R.attr.colorOnPrimaryContainer)));
        }
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    /** The full stop with its "!?" mark (hold for more punctuation). */
    private View createDotKey(Context ctx, int textStyle) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(ctx);
        TextView dot = new TextView(ctx);
        dot.setText(R.string.ime_dot_label);
        dot.setTextAppearance(textStyle);
        dot.setTextColor(MaterialColors.getColor(frame, com.google.android.material.R.attr.colorOnSurface));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(dot, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.view.Gravity.CENTER));
        TextView more = new TextView(ctx);
        more.setText(R.string.ime_dot_more);
        more.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9);
        more.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        more.setTextColor(MaterialColors.getColor(frame,
                com.google.android.material.R.attr.colorOnSurfaceVariant));
        more.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        float dp = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout.LayoutParams moreParams = new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.END);
        moreParams.topMargin = Math.round(2 * dp);
        moreParams.setMarginEnd(Math.round(4 * dp));
        frame.addView(more, moreParams);
        bindDotKey(frame);
        return frame;
    }

    /** Marker file: keep the full stop that ends a dictation (off by default). */
    static final String FINAL_FULL_STOP = "final_full_stop";
    /** Marker file: the full stop and comma keys type a bare mark (the space after it is on by default). */
    static final String FULL_STOP_SPACE_OFF = "full_stop_space_off";

    /**
     * The full stop and comma keys (voice and letters layouts): the mark with
     * a space after it. A single space right before the cursor goes first
     * (the one after a dictation, or after the previous mark), so "word" +
     * . + . + . types "word... " and "word" + , types "word, ". If a space
     * (or a new line) already follows the cursor, only the mark goes in. Web
     * addresses, e-mail and password fields get the bare mark, and so does
     * every field with the setting turned off.
     */
    private void typePunctuation(String mark) {
        finishFixWord(-1);
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (plainPunctuationField() || new java.io.File(getFilesDir(), FULL_STOP_SPACE_OFF).exists()) {
            commitKey(mark);
            return;
        }
        outcomes.onEdit(Metrics.Edit.KEY);
        ic.beginBatchEdit();
        CharSequence selected = ic.getSelectedText(0);
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        if ((selected == null || selected.length() == 0) && before != null && before.length() == 2
                && before.charAt(1) == ' ' && !Character.isWhitespace(before.charAt(0))) {
            ic.deleteSurroundingText(1, 0);
        }
        // No second space when one already follows the cursor ("word| next").
        CharSequence after = ic.getTextAfterCursor(1, 0);
        boolean spaceAfter = after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0));
        ic.commitText(spaceAfter ? mark : mark + " ", 1);
        ic.endBatchEdit();
    }

    /** True for fields where a full stop is part of the text: web addresses, e-mail, passwords. */
    private boolean plainPunctuationField() {
        EditorInfo info = getCurrentInputEditorInfo();
        if (info == null) return false;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return true;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_URI
                || variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD;
    }

    /**
     * Tap: a full stop. Hold: ! ? ; : and more, above the key. ! ? ; : and …
     * are spaced like the full stop; ' " and - go in bare, since they sit
     * inside words or open a quote. (The space before is removed in every
     * language for now, French included, until there is a language setting.)
     */
    private void bindDotKey(View key) {
        key.setContentDescription(getString(R.string.ime_dot));
        key.setOnClickListener(v -> typePunctuation("."));
        key.setOnLongClickListener(v -> {
            showMarks(v, PUNCTUATION, R.string.ime_punctuation, true, this::typeMark);
            return true;
        });
    }

    /** A mark from the full stop's strip: ! ? ; : … spaced like the full stop, ' " - bare. */
    private void typeMark(String mark) {
        if (mark.length() == 1 && SPACED_MARKS.contains(mark)) {
            // On Big keys, French gets its narrow space before ? and !.
            if (bigKeys != null) typeBigMark(mark);
            else typePunctuation(mark);
        } else {
            commitKey(mark);
        }
    }

    /**
     * Types a key of the panel; on the letters keyboard, shift makes it a
     * capital, for one letter unless caps lock is on.
     */
    private void typeLetter(String key) {
        boolean capital = shiftOn && layoutMode == LAYOUT_LETTERS;
        commitKey(capital ? key.toUpperCase(Locale.ROOT) : key);
        if (capital && !capsLock) {
            shiftOn = false;
            buildPanel(LAYOUT_LETTERS);
        }
    }

    /**
     * A strip of characters right above a key (punctuation on the full stop,
     * accents on a vowel): tapping one types it. The strip lines up with the
     * key's right edge, or is centred on it.
     */
    private void showMarks(View anchor, String[] marks, int description, boolean alignRight,
                           java.util.function.Consumer<String> pick) {
        showMarks(anchor, marks, description, alignRight, 0, pick);
    }

    /** As above, with the mark at {@code highlight} lit (the default, or the current layout). */
    private void showMarks(View anchor, String[] marks, int description, boolean alignRight,
                           int highlight, java.util.function.Consumer<String> pick) {
        showMarks(anchor, marks, description, alignRight, highlight, 1f, pick);
    }

    /** As above, {@code size} times as big (Big keys: 1.4). */
    private void showMarks(View anchor, String[] marks, int description, boolean alignRight,
                           int highlight, float size, java.util.function.Consumer<String> pick) {
        dismissPunctuation();
        Context ctx = anchor.getContext();
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int pad = Math.round(4 * dp);
        bar.setPadding(pad, pad, pad, pad);
        // Light accent strip with dark bold marks, so it stands out from the
        // keys it covers (the dark-on-dark version was hard to read).
        int onAccent = MaterialColors.getColor(anchor,
                com.google.android.material.R.attr.colorOnPrimaryContainer);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(16 * dp);
        bg.setColor(MaterialColors.getColor(anchor,
                com.google.android.material.R.attr.colorPrimaryContainer));
        bg.setStroke(Math.max(1, Math.round(dp)), MaterialColors.getColor(anchor,
                com.google.android.material.R.attr.colorOutline));
        bar.setBackground(bg);
        bar.setContentDescription(getString(description));
        android.util.TypedValue ripple = new android.util.TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        for (int i = 0; i < marks.length; i++) {
            String mark = marks[i];
            TextView key = new TextView(ctx);
            key.setText(mark);
            key.setGravity(android.view.Gravity.CENTER);
            // Words such as ABC or #+= get a smaller size and a wider key.
            boolean word = mark.length() >= 3;
            key.setTextAppearance(word
                    ? com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
                    : com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall);
            key.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            if (size != 1f) key.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, key.getTextSize() * size);
            key.setTextColor(onAccent);
            if (word) key.setPadding(Math.round(8 * dp), 0, Math.round(8 * dp), 0);
            if (i == highlight) {
                // The default (or current) mark: a soft highlight.
                android.graphics.drawable.GradientDrawable first =
                        new android.graphics.drawable.GradientDrawable();
                first.setCornerRadius(12 * dp);
                first.setColor((onAccent & 0x00FFFFFF) | 0x1F000000);
                key.setBackground(first);
            }
            if (ripple.resourceId != 0) key.setForeground(
                    androidx.appcompat.content.res.AppCompatResources.getDrawable(ctx, ripple.resourceId));
            key.setClickable(true);
            key.setFocusable(true);
            key.setOnClickListener(v -> {
                dismissPunctuation();
                pick.accept(mark);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    word ? LinearLayout.LayoutParams.WRAP_CONTENT : Math.round(38 * dp * size),
                    Math.round(52 * dp * size));
            if (word) key.setMinWidth(Math.round(44 * dp));
            if (i > 0) params.setMarginStart(Math.round(2 * dp));
            bar.addView(key, params);
        }
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        punctuationPopup = new android.widget.PopupWindow(bar,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        punctuationPopup.setOutsideTouchable(true);
        punctuationPopup.setElevation(10 * dp);
        punctuationPopup.setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        // Just above the key, right edges lined up or centred on it (the
        // window keeps it on screen).
        int x = alignRight ? anchor.getWidth() - bar.getMeasuredWidth()
                : (anchor.getWidth() - bar.getMeasuredWidth()) / 2;
        int y = -(anchor.getHeight() + bar.getMeasuredHeight() + Math.round(6 * dp));
        punctuationPopup.showAsDropDown(anchor, x, y);
    }

    private void dismissPunctuation() {
        if (punctuationPopup != null) {
            punctuationPopup.dismiss();
            punctuationPopup = null;
        }
    }

    /** Types a character (or an emoji) at the cursor. */
    private void commitKey(String text) {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        fixBeforeType(ic, text);
        outcomes.onEdit(Metrics.Edit.KEY);
        ic.commitText(text, 1);
    }

    // --- Big keys ---------------------------------------------------------------

    /**
     * With Big keys on: its view in place of the usual keys (which stay, hidden,
     * so everything that updates them keeps working), as tall as the setting.
     */
    private void setUpBigKeys(LinearLayout root, Context night) {
        bigKeys = null;
        bigKeysLocale = null;
        bigKeysStamp = BigKeysPrefs.stamp(this);
        if (!BigKeysPrefs.isEnabled(this)) return;
        // Their words follow the voice model: English for EN, French (or the
        // chosen language) for MULTI.
        bigKeysEnglish = ModelStore.startWithEnglish(this);
        bigKeysLocale = BigKeysPrefs.locale(this, bigKeysEnglish);
        Context keys = themed(BigKeysPrefs.localized(night, bigKeysLocale));
        float dp = getResources().getDisplayMetrics().density;
        int pad = Math.round(6 * dp);
        root.setPadding(pad, pad, pad, pad);
        int screen = getResources().getDisplayMetrics().heightPixels;
        float share = BigKeysPrefs.heightPercent(this) / 100f;
        int height = Math.round(Math.max(screen * share - 2 * pad, 220 * dp));
        bigKeys = new BigKeysView(keys, new BigKeysHost(), bigKeysEnglish, height);
        bigKeys.setEnterLabel(bigEnterLabel(getCurrentInputEditorInfo()));
        root.addView(bigKeys);
        // The compact panel is hidden with the rest of that keyboard: A/B shows over the speak screen.
        abPanel = new AbPanel(bigKeys.abPanelView(), bigKeys.abPanelContent(), true, abListener);
        root.findViewById(R.id.ime_main_area).setVisibility(View.GONE);
        root.findViewById(R.id.ime_bottom_row).setVisibility(View.GONE);
        panel.setVisibility(View.GONE);
    }

    /**
     * The standard keyboard at the Settings height (percent of the screen):
     * only ever taller than its usual 248 dp of keys. Its rows' heights and
     * spacing grow together (keys 40 dp tall at the usual size); widths stay,
     * so nothing crowds the record button.
     */
    private void applyCompactHeight(View root) {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        float dp = m.density;
        float base = 248 * dp;
        float target = m.heightPixels * BigKeysPrefs.heightPercent(this) / 100f - 2 * 16 * dp;
        if (target <= base) return;
        float scale = target / base;
        View main = root.findViewById(R.id.ime_main_area);
        main.getLayoutParams().height = Math.round(196 * dp * scale);
        scaleKeyRows(main, scale, dp);
        View bottom = root.findViewById(R.id.ime_bottom_row);
        bottom.setPadding(bottom.getPaddingLeft(), Math.round(bottom.getPaddingTop() * scale),
                bottom.getPaddingRight(), bottom.getPaddingBottom());
        scaleKeyRows(bottom, scale, dp);
        panel.getLayoutParams().height = Math.round(248 * dp * scale);
    }

    /** Scales the 40 dp key heights and the 52 / 104 dp row offsets under {@code v}. */
    private static void scaleKeyRows(View v, float scale, float dp) {
        android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null && lp.height == Math.round(40 * dp)) lp.height = Math.round(40 * dp * scale);
        if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
            android.view.ViewGroup.MarginLayoutParams mlp = (android.view.ViewGroup.MarginLayoutParams) lp;
            if (mlp.topMargin == Math.round(52 * dp) || mlp.topMargin == Math.round(104 * dp)) {
                mlp.topMargin = Math.round(mlp.topMargin * scale);
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) scaleKeyRows(g.getChildAt(i), scale, dp);
        }
    }

    /** What the Big keys show: the Speak and Edit keys' states, EN / MULTI. */
    private void refreshBigKeys() {
        if (bigKeys == null) return;
        int state;
        if (isRecording) {
            state = voiceEditPending ? BigKeysView.SPEAK_EDIT_LISTENING : BigKeysView.SPEAK_LISTENING;
        } else if (voiceEditRunning) {
            state = BigKeysView.SPEAK_EDITING;
        } else if (dictationBusy() || cleanupRunning) {
            state = BigKeysView.SPEAK_WRITING;
        } else {
            state = BigKeysView.SPEAK_IDLE;
        }
        CharSequence note = null;
        if (state == BigKeysView.SPEAK_IDLE && statusView != null) {
            // A message worth reading (an error, nothing heard, no model…);
            // not the usual "Tap to record".
            String status = statusView.getText().toString();
            if (!status.isEmpty() && !status.equals(getString(R.string.ime_tap_to_record))
                    && !status.equals(getString(R.string.voice_processing))) {
                note = bigNote(status);
            }
        }
        bigKeys.setSpeak(state, note);
        // While recording, Big keys' delete key is Cancel.
        bigKeys.setRecording(isRecording);
        bigKeys.setSpeakEnabled(recordTarget == null || recordTarget.isEnabled());
        boolean editBusy = voiceEditRunning || dictationBusy() || (isRecording && !voiceEditPending);
        bigKeys.setEditKey(LlmStore.hasModel(this), isRecording && voiceEditPending, !editBusy);
        bigKeys.setFixKey(LlmStore.hasModel(this), cleanupRunning,
                !(isRecording || cleanupRunning || dictationBusy() || alreadyClean));
        boolean offered = ModelStore.hasEnglishModel(this);
        bigKeys.setModel(offered, offered && ModelStore.useEnglish(this),
                modelKey == null || modelKey.isEnabled());
    }

    /** Messages that can show under the Big keys' Speak key. */
    private static final int[] BIG_NOTES = {
            R.string.voice_no_speech, R.string.ime_recording_discarded, R.string.ime_paste_empty,
            R.string.ime_need_mic, R.string.ime_voice_edit_nothing, R.string.ime_voice_edit_failed,
            R.string.ime_cleanup_changed, R.string.ime_cleanup_too_long,
            R.string.ime_cleanup_nothing, R.string.ime_cleanup_failed,
    };

    /**
     * A status message (in the phone's language) in the Big keys' language.
     * Others, such as the engine's own errors, are shown as they are.
     */
    private String bigNote(String status) {
        android.content.res.Resources keys = bigKeys.getResources();
        for (int id : BIG_NOTES) {
            if (status.equals(getString(id))) return keys.getString(id);
        }
        if (status.equals(getString(R.string.two_lines, getString(R.string.ime_need_mic),
                getString(R.string.ime_need_mic_hint)))) {
            return keys.getString(R.string.two_lines, keys.getString(R.string.ime_need_mic),
                    keys.getString(R.string.ime_need_mic_hint));
        }
        if (status.equals(getString(R.string.two_lines, getString(R.string.no_model_title),
                getString(R.string.ime_no_model_hint)))) {
            return keys.getString(R.string.two_lines, keys.getString(R.string.no_model_title),
                    keys.getString(R.string.ime_no_model_hint));
        }
        return status;
    }

    /** The Big keys send key's name: the editor's action, or Enter. */
    private static int bigEnterLabel(EditorInfo info) {
        if (info == null || (info.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0) {
            return R.string.big_enter;
        }
        switch (info.imeOptions & EditorInfo.IME_MASK_ACTION) {
            case EditorInfo.IME_ACTION_SEND: return R.string.big_send;
            case EditorInfo.IME_ACTION_SEARCH: return R.string.big_search;
            case EditorInfo.IME_ACTION_GO: return R.string.big_go;
            case EditorInfo.IME_ACTION_NEXT: return R.string.big_next;
            default: return R.string.big_enter;
        }
    }

    /**
     * , . ? ! of the Big keys, spaced like the full stop key. On a French
     * phone ? and ! get the narrow no-break space before them ("Oui ?").
     */
    private void typeBigMark(String mark) {
        boolean french = bigKeysLocale != null && "fr".equals(bigKeysLocale.getLanguage());
        if (!french || !("?".equals(mark) || "!".equals(mark)) || plainPunctuationField()) {
            typePunctuation(mark);
            return;
        }
        finishFixWord(-1);
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        outcomes.onEdit(Metrics.Edit.KEY);
        ic.beginBatchEdit();
        CharSequence selected = ic.getSelectedText(0);
        CharSequence before = ic.getTextBeforeCursor(8, 0);
        boolean wordBefore = false;
        if (before != null && before.length() > 0) {
            int spaces = 0;
            while (spaces < before.length() && isSpace(before.charAt(before.length() - 1 - spaces))) spaces++;
            wordBefore = spaces < before.length();
            if (wordBefore && spaces > 0 && (selected == null || selected.length() == 0)) {
                ic.deleteSurroundingText(spaces, 0);
            }
        }
        CharSequence after = ic.getTextAfterCursor(1, 0);
        boolean spaceAfter = new java.io.File(getFilesDir(), FULL_STOP_SPACE_OFF).exists()
                || (after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0)));
        ic.commitText((wordBefore ? "\u202F" : "") + mark + (spaceAfter ? "" : " "), 1);
        ic.endBatchEdit();
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\u00A0' || c == '\u202F';
    }

    /** What the Big keys ask of the keyboard. */
    private final class BigKeysHost implements BigKeysView.Host {
        @Override
        public InputConnection ic() {
            return getCurrentInputConnection();
        }

        @Override
        public void type(String text) {
            commitKey(text);
        }

        @Override
        public void insertReply(String reply) {
            insertQuickReply(reply);
        }

        @Override
        public void deleteBackward() {
            RustInputMethodService.this.deleteBackward();
        }

        @Override
        public void deleteWord() {
            deleteLastWord();
        }

        @Override
        public void clearText() {
            RustInputMethodService.this.clearText();
        }

        @Override
        public void pressEnter() {
            RustInputMethodService.this.pressEnter();
        }

        @Override
        public void undoRedo(boolean redo) {
            sendUndoRedo(redo);
        }

        @Override
        public void paste() {
            pasteClipboard();
        }

        @Override
        public void insertClip(String text) {
            InputConnection ic = getCurrentInputConnection();
            if (ic == null) return;
            outcomes.onEdit(Metrics.Edit.PASTE);
            sealUndoStep(ic);
            ic.commitText(text, 1);
            sealUndoStep(ic);
        }

        @Override
        public void punctuation(String mark) {
            typeBigMark(mark);
        }

        @Override
        public void speakKey() {
            // The same as the round record button: start, or stop and write.
            if (recordTarget != null) recordTarget.performClick();
        }

        @Override
        public void voiceEditKey() {
            onVoiceEditKey();
        }

        @Override
        public void switchModel() {
            RustInputMethodService.this.switchModel();
        }

        @Override
        public void switchLayout(int mode) {
            RustInputMethodService.this.switchLayout(mode);
        }

        @Override
        public void clipboardShown(boolean shown) {
            Metrics.recordSwitch(RustInputMethodService.this,
                    shown ? Metrics.Layout.VOICE : Metrics.Layout.CLIPBOARD,
                    shown ? Metrics.Layout.CLIPBOARD : Metrics.Layout.VOICE, Metrics.SwitchedBy.KEY);
        }

        @Override
        public void anyKey() {
            dismissPunctuation();
        }

        @Override
        public void openSettings() {
            RustInputMethodService.this.openSettings();
        }

        @Override
        public void switchKeyboard() {
            onSwitchKeyboardKey();
        }

        @Override
        public void autoFix() {
            cleanUpField();
        }

        @Override
        public void selectAll() {
            RustInputMethodService.this.selectAll();
        }

        @Override
        public void cancelRecording() {
            cancelCapture();
        }

        @Override
        public void punctuationMenu(View anchor) {
            showMarks(anchor, PUNCTUATION, R.string.ime_punctuation, true, 0, 1.4f,
                    RustInputMethodService.this::typeMark);
        }

        @Override
        public void typeMark(String mark) {
            RustInputMethodService.this.typeMark(mark);
        }
    }

    // --- Clipboard, paste, settings -----------------------------------------

    /**
     * Adds the current clipboard text to the clipboard list (sensitive clips
     * such as passwords are skipped). Only the active keyboard may read the
     * clipboard, so this runs when the keyboard starts input and on every
     * change while it is active.
     */
    private void captureClipboard() {
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm == null) return;
        try {
            if (ClipboardHistory.add(this, cm.getPrimaryClip())) {
                if (clipboardPanel != null && clipboardPanel.getVisibility() == View.VISIBLE) {
                    refreshClipboardList();
                }
                if (bigKeys != null) bigKeys.clipboardChanged();
            }
        } catch (RuntimeException e) {
            // Clipboard access denied (not the active keyboard) or a bad clip.
            Log.w(TAG, "Could not read the clipboard", e);
        }
    }

    /** Pastes the clipboard through the editor's own paste action. */
    private void pasteClipboard() {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) {
            if (statusView != null && !isRecording) statusView.setText(R.string.ime_paste_empty);
            return;
        }
        outcomes.onEdit(Metrics.Edit.PASTE);
        sealUndoStep(ic);
        if (ic.performContextMenuAction(android.R.id.paste)) {
            sealUndoStep(ic);
        } else {
            // Editors without a paste action: insert the text directly.
            try {
                android.content.ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence text = clip.getItemAt(0).coerceToText(this);
                    if (text != null) {
                        sealUndoStep(ic);
                        ic.commitText(text, 1);
                        sealUndoStep(ic);
                    }
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Paste failed", e);
            }
        }
    }

    /**
     * Undo (Ctrl+Z) or redo (Ctrl+Shift+Z) in the editor. Sent as key
     * shortcuts, which EditText, WebView/Chrome and Compose text fields all
     * understand; an editor without an undo history ignores them.
     */
    private void sendUndoRedo(boolean redo) {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        outcomes.onUndo(redo);
        if (undoHoldDelete(ic, redo)) return;
        int meta = android.view.KeyEvent.META_CTRL_ON | android.view.KeyEvent.META_CTRL_LEFT_ON;
        if (redo) meta |= android.view.KeyEvent.META_SHIFT_ON | android.view.KeyEvent.META_SHIFT_LEFT_ON;
        long now = SystemClock.uptimeMillis();
        int flags = android.view.KeyEvent.FLAG_SOFT_KEYBOARD | android.view.KeyEvent.FLAG_KEEP_TOUCH_MODE;
        ic.sendKeyEvent(new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN,
                android.view.KeyEvent.KEYCODE_Z, 0, meta,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
        ic.sendKeyEvent(new android.view.KeyEvent(now, SystemClock.uptimeMillis(),
                android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_Z, 0, meta,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags));
    }

    private void openSettings() {
        try {
            startActivity(new android.content.Intent(this, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(TAG, "Could not open the app", e);
        }
    }

    /** Shows the clipboard list instead of the record area, or back. */
    /**
     * Swaps the clipboard panel's header for the "Delete all N items?"
     * question (Cancel / Delete), or back. Nothing to ask with an empty list.
     */
    private void showClearConfirm(boolean ask) {
        if (inputView == null) return;
        View header = inputView.findViewById(R.id.ime_clipboard_header);
        View confirm = inputView.findViewById(R.id.ime_clipboard_confirm);
        if (header == null || confirm == null) return;
        int count = ClipboardHistory.load(this).size();
        if (ask && count == 0) ask = false;
        if (ask) {
            ((TextView) inputView.findViewById(R.id.ime_clipboard_confirm_text)).setText(
                    getResources().getQuantityString(R.plurals.clipboard_clear_confirm, count, count));
        }
        header.setVisibility(ask ? View.GONE : View.VISIBLE);
        confirm.setVisibility(ask ? View.VISIBLE : View.GONE);
    }

    private void showClipboardPanel(boolean show) {
        if (clipboardPanel == null || recordContainer == null) return;
        // Opening or closing the panel never keeps a pending "Delete all?".
        showClearConfirm(false);
        if (show && isRecording) return; // keep the stop button reachable
        if (show) refreshClipboardList();
        clipboardPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        recordContainer.setVisibility(show ? View.GONE : View.VISIBLE);
        // The clipboard key shows as switched on while its list is open.
        if (inputView != null) {
            View key = inputView.findViewById(R.id.ime_clipboard);
            if (key != null) key.setSelected(show);
        }
    }

    private void refreshClipboardList() {
        if (clipboardList == null) return;
        clipboardList.removeAllViews();
        java.util.List<String> items = ClipboardHistory.load(this);
        clipboardEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        clipboardScroll.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        LayoutInflater inflater = LayoutInflater.from(clipboardList.getContext());
        for (String item : items) {
            View row = inflater.inflate(R.layout.item_clipboard, clipboardList, false);
            TextView text = row.findViewById(R.id.clip_text);
            text.setText(item);
            text.setOnClickListener(v -> {
                InputConnection ic = getCurrentInputConnection();
                if (ic != null) {
                    outcomes.onEdit(Metrics.Edit.PASTE);
                    sealUndoStep(ic);
                    ic.commitText(item, 1);
                    sealUndoStep(ic);
                }
                showClipboardPanel(false);
            });
            row.findViewById(R.id.clip_delete).setOnClickListener(v -> {
                ClipboardHistory.remove(this, item);
                refreshClipboardList();
            });
            clipboardList.addView(row);
        }
    }

    /**
     * Discards the running recording: nothing is transcribed or inserted, and
     * the keyboard is ready for the next one.
     */
    private void cancelCapture() {
        if (!isRecording) return;
        if (voiceEditPending) {
            recordVoiceEditEnd(Metrics.Result.CANCELLED, false, voiceEditOriginal);
        } else {
            recordDictationEnd(Metrics.Result.CANCELLED, false);
        }
        try {
            cancelRecording();
        } catch (Throwable t) {
            Log.w(TAG, "cancelRecording failed", t);
        }
        releaseAudioFocus();
        pendingSwitchBack = false;
        voiceEditPending = false;
        updateRecordButtonUI(false);
        dictationInFlight = false;
        if (statusView != null) statusView.setText(R.string.ime_recording_discarded);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (outcomes != null) outcomes.onLeave();
        if (mainHandler != null) mainHandler.removeCallbacks(recordingTimer);
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm != null) cm.removePrimaryClipChangedListener(clipListener);
        BackgroundRecordingService.stop(this);
        cleanupNative(this);
        releaseAudioFocus();
        if (reader != null) reader.shutdown();
    }

    // Native methods
    private native void initNative(RustInputMethodService service, boolean useEnglish);
    private native void cleanupNative(RustInputMethodService self);
    private native void startRecording();
    private native void stopRecording();
    private native void cancelRecording();
    private native void setModelChoice(boolean useEnglish);

    // Called from Rust
    public void onStatusUpdate(String status) {
        mainHandler.post(() -> {
            Log.d(TAG, "Status: " + status);
            lastStatus = status;
            updateUiState();
            if (pendingSwitchBack && status.startsWith("Error")) {
                pendingSwitchBack = false;
                switchAwayFromVoiceKeyboard();
            }
            if (status != null && status.startsWith("Error")) {
                if (dictationInFlight) {
                    dictationInFlight = false;
                    recordDictationEnd(Metrics.Result.ERROR, true);
                }
                releaseAudioFocus();
                BackgroundRecordingService.stop(this);
            }
        });
    }

    /**
     * A finished dictation hasn't reached the field yet: it is waiting to be
     * transcribed, being transcribed, or being cleaned up. The voice edit and
     * clean-up keys wait for it: they read the field's text when tapped, and
     * the dictation's transcript must not be taken as the edit instruction.
     */
    private boolean dictationBusy() {
        if (dictationCleaning) return true;
        if (isRecording) return false;
        return lastStatus.contains("Waiting") || lastStatus.contains("Transcribing")
                || lastStatus.contains("Processing");
    }

    private void updateUiState() {
        updateCleanupKey();
        boolean isLoading = lastStatus.contains("Loading") || lastStatus.contains("Initializing");
        boolean isWaiting = lastStatus.contains("Waiting");
        boolean isTranscribing = lastStatus.contains("Transcribing") || lastStatus.contains("Processing");
        boolean isError = lastStatus.startsWith("Error");
        boolean isReady = lastStatus.equals("Ready");
        boolean noModel = !isRecording && !ModelStore.hasAnyModel(this);

        // Don't show internal loading states to the user
        if (statusView != null && !isRecording) {
            if (isError && !lastStatus.equals(ModelStore.NO_MODEL_STATUS)) {
                statusView.setText(lastStatus);
            } else if (isTranscribing || isWaiting) {
                statusView.setText(R.string.voice_processing);
            } else if (lastStatus.equals("Canceled")) {
                statusView.setText(R.string.ime_recording_discarded);
            } else if (noModel) {
                statusView.setText(getString(R.string.two_lines,
                        getString(R.string.no_model_title), getString(R.string.ime_no_model_hint)));
            } else {
                statusView.setText(R.string.ime_tap_to_record);
            }
        }

        // Disable the button only while busy. After an error it stays usable:
        // most errors are transient (no audio, storage was full while
        // extracting the model, mic busy), and the next attempt retries.
        // Never while recording: the button is how the user stops, and a
        // model still loading in the background must not block that.
        if (recordTarget != null) {
            boolean disable = !isRecording && (isTranscribing || isWaiting);
            recordTarget.setEnabled(!disable);
            // Dim the record button only: the keys around it keep working.
            float alpha = disable ? 0.5f : 1.0f;
            if (recordCircle != null) recordCircle.setAlpha(alpha);
            if (micIcon != null) micIcon.setAlpha(alpha);
        }

        // The model can be switched until the recording stops; once the
        // audio is being transcribed, the choice is final.
        if (modelKey != null) {
            boolean enabled = isRecording || !(isTranscribing || isWaiting);
            modelKey.setEnabled(enabled);
            modelKey.setAlpha(enabled ? 1f : 0.5f);
        }
        refreshBigKeys();
    }

    // Called from Rust
    public void onTextTranscribed(String transcribed) {
        mainHandler.post(() -> {
            dictationInFlight = false;
            // The user's dictionary first, for the switch position that transcribed it.
            EditorInfo editor = getCurrentInputEditorInfo();
            boolean raw = editor != null && RAW_DICTATION.equals(editor.privateImeOptions);
            Dictionary.Fixed fixed = raw ? new Dictionary.Fixed(transcribed, 0)
                    : Dictionary.apply(this, transcribed, Dictionary.englishNow(this));
            String text = fixed.text;
            if (voiceEditPending) {
                // The recording was an instruction for the voice edit key.
                voiceEditPending = false;
                applyVoiceEdit(text);
                return;
            }
            if (text == null || text.trim().isEmpty()) {
                // Nothing recognized — don't insert a stray space.
                recordDictationEnd(Metrics.Result.EMPTY, true);
                updateRecordButtonUI(false);
                if (statusView != null) statusView.setText(R.string.voice_no_speech);
                releaseAudioFocus();
                if (pendingSwitchBack) {
                    pendingSwitchBack = false;
                    switchAwayFromVoiceKeyboard();
                }
                return;
            }
            dictationEvent = dictationEvent(Metrics.Result.INSERTED, true)
                    .put("auto_fix", LlmStore.isCleanupEnabled(this))
                    .put("dict_fixes", fixed.fixes);
            if (LlmStore.isCleanupEnabled(this)) {
                // Let the language model clean the text up first; on failure
                // or timeout it comes back unchanged.
                if (statusView != null) statusView.setText(R.string.voice_cleaning);
                dictationCleaning = true;
                updateCleanupKey();
                LlmEngine.cleanUpDictation(this, text, this::deliverDictation);
            } else {
                deliverDictation(text);
            }
        });
    }

    // --- Clean-up key ---------------------------------------------------------

    /** Longest text the clean-up key sends to the language model at once. */
    private static final int CLEANUP_MAX_CHARS = 6000;

    /**
     * Shown while a language model is imported, like the voice edit key.
     * Greyed out while recording, while busy, and while the text it would
     * clean up is already a clean-up result. Also updates the voice edit key
     * and the record button's loader.
     */
    private void updateCleanupKey() {
        updateVoiceEditKey();
        updateRecordProgress();
        if (cleanupButton == null) return;
        cleanupButton.setVisibility(LlmStore.hasModel(this) ? View.VISIBLE : View.GONE);
        boolean busy = isRecording || cleanupRunning || dictationBusy() || alreadyClean;
        cleanupButton.setEnabled(!busy);
        cleanupButton.setAlpha(busy ? 0.4f : 1f);
        refreshBigKeys();
    }

    /**
     * The loader around the record button: on while a transcription, a
     * clean-up or a voice edit is being processed (not while recording).
     */
    private void updateRecordProgress() {
        if (recordProgress == null) return;
        boolean processing = !isRecording && (dictationBusy() || cleanupRunning || voiceEditRunning);
        recordProgress.setVisibility(processing ? View.VISIBLE : View.GONE);
    }

    /**
     * Cleans up the selected text, or the whole text of the field when
     * nothing is selected, and puts the result in its place. If the text
     * changed while the model worked, it is left as it is.
     */
    private void cleanUpField() {
        if (isRecording || cleanupRunning || dictationBusy() || alreadyClean) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        final boolean selection = selected != null && selected.length() > 0;
        final String original;
        if (selection) {
            original = selected.toString();
        } else {
            android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                    new android.view.inputmethod.ExtractedTextRequest(), 0);
            original = et != null && et.text != null ? et.text.toString() : "";
        }
        if (original.trim().isEmpty()) {
            recordNotRun(Metrics.Type.AUTO_FIX, Metrics.Result.NOTHING, original);
            if (statusView != null) statusView.setText(R.string.ime_cleanup_nothing);
            return;
        }
        if (original.length() > CLEANUP_MAX_CHARS) {
            recordNotRun(Metrics.Type.AUTO_FIX, Metrics.Result.TOO_LONG, original);
            if (statusView != null) statusView.setText(R.string.ime_cleanup_too_long);
            return;
        }
        final boolean dropFullStop = dropsFinalFullStop(ic, selection, original);
        final String before = textBeforeSelection(ic, selection);
        if (LlmEngine.isAbMode(this) && abPanel != null) {
            startAb(new AbRun(selection, original, before, dropFullStop));
            return;
        }
        cleanupRunning = true;
        updateCleanupKey();
        if (statusView != null) statusView.setText(R.string.voice_cleaning);
        long fixStarted = SystemClock.elapsedRealtime();
        LlmEngine.cleanUp(this, original, (result, error) -> {
            cleanupRunning = false;
            updateCleanupKey();
            Metrics.Event fix = new Metrics.Event(Metrics.Type.AUTO_FIX).length(original)
                    .put("secs", (SystemClock.elapsedRealtime() - fixStarted) / 1000.0)
                    .llm(result);
            String cleaned = result != null ? result.text : null;
            // Any answer goes in: the model decides, and Undo brings the text
            // back. Only a failure, an empty answer or one about the
            // instructions instead of the text leaves it as it is.
            if (error != null || cleaned == null || cleaned.trim().isEmpty()
                    || LlmEngine.echoesInstructions(LlmEngine.prompt(this), original, cleaned)) {
                Metrics.record(this, fix.put("result", error != null
                        ? Metrics.Result.FAILED : Metrics.Result.REJECTED));
                if (statusView != null) statusView.setText(R.string.ime_cleanup_failed);
                return;
            }
            fix.put("out_chars", cleaned.trim().length());
            String fixed = continueSentence(before,
                    dropFullStop ? dropFinalFullStop(cleaned).trim() : cleaned.trim(),
                    this::capitalizedDictionaryWords);
            InputConnection now = getCurrentInputConnection();
            if (now == null || !replaceIfUnchanged(now, selection, original, fixed)) {
                Metrics.record(this, fix.put("result", Metrics.Result.CHANGED));
                if (statusView != null) statusView.setText(R.string.ime_cleanup_changed);
                return;
            }
            outcomes.onEdit(Metrics.Edit.AUTO_FIX);
            fix.put("result", fixed.equals(original.trim())
                    ? Metrics.Result.UNCHANGED : Metrics.Result.APPLIED);
            // Followed until sent or left: was it sent with no other edits?
            outcomes.start(fix);
            rememberCleaned(fixed);
            if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
        });
    }

    // --- Auto Fix A/B (debug mode) -----------------------------------------------------

    /** One A/B Auto Fix: what it works on, and the two answers as they arrive. */
    private static final class AbRun {
        final boolean selection;
        final String original;
        final String before;
        final boolean dropFullStop;
        /**
         * A's and B's final texts, as they would go into the field (null until
         * done, or without an answer), and model times.
         */
        final String[] answers = new String[2];
        final double[] secs = {Double.NaN, Double.NaN};
        final boolean[] done = new boolean[2];
        double loadSecs;
        AtomicBoolean stop;
        /** Both final texts are the same: shown as one card. */
        boolean same;

        AbRun(boolean selection, String original, String before, boolean dropFullStop) {
            this.selection = selection;
            this.original = original;
            this.before = before;
            this.dropFullStop = dropFullStop;
        }

        /** The final text is the field's text as it is: nothing would change. */
        boolean noChange(String text) {
            return text != null && text.equals(original.trim());
        }

        /** The event, with both times so far: never any text. */
        Metrics.Event event(Metrics.Pick pick) {
            Metrics.Event e = new Metrics.Event(Metrics.Type.AB_FIX).length(original)
                    .put("picked", pick).put("load_s", loadSecs);
            if (!Double.isNaN(secs[0])) e.put("a_s", secs[0]);
            if (!Double.isNaN(secs[1])) e.put("b_s", secs[1]);
            if (answers[0] != null) e.put("a_out_chars", answers[0].trim().length());
            if (answers[1] != null) e.put("b_out_chars", answers[1].trim().length());
            return e;
        }
    }

    /** Runs A then B on the text and shows each answer in the panel as it arrives. */
    private void startAb(AbRun run) {
        if (currentAb != null) closeAb();
        currentAb = run;
        cleanupRunning = true;
        updateCleanupKey();
        if (statusView != null) statusView.setText(R.string.voice_cleaning);
        abPanel.show();
        run.stop = LlmEngine.cleanUpAb(this, run.original, (b, result, error) -> {
            if (currentAb != run) return;
            int i = b ? 1 : 0;
            String answer = error == null && result != null ? result.text : null;
            run.done[i] = true;
            // The card shows, and compares, the text that would go in: the
            // same finishing as a normal Auto Fix.
            run.answers[i] = answer == null || answer.trim().isEmpty() ? null
                    : continueSentence(run.before,
                            run.dropFullStop ? dropFinalFullStop(answer).trim() : answer.trim(),
                            this::capitalizedDictionaryWords);
            if (result != null) {
                run.secs[i] = LlmEngine.modelSecs(result);
                run.loadSecs += result.loadSecs;
            }
            abPanel.setResult(b, run.answers[i], run.secs[i], run.noChange(run.answers[i]));
            if (!b) return;
            abFinished();
            if (run.answers[0] == null || !run.answers[0].equals(run.answers[1])) return;
            if (run.noChange(run.answers[0])) {
                // Nothing to pick: the run ends here, whatever closes the panel.
                currentAb = null;
                abPanel.showNoEdit(run.secs[0], run.secs[1]);
                Metrics.record(this, run.event(Metrics.Pick.NO_EDIT)
                        .put("result", Metrics.Result.UNCHANGED));
                rememberCleaned(run.answers[0]);
            } else {
                run.same = true;
                abPanel.showSame(run.secs[0], run.secs[1]);
            }
        });
    }

    /** The model is done with the A/B run (both answers, a pick or a close). */
    private void abFinished() {
        cleanupRunning = false;
        updateCleanupKey();
        if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
    }

    /** Stops what's left of the run: B, if it's still being written. */
    private void stopAb(AbRun run) {
        run.stop.set(true);
        if (!run.done[1]) LlmEngine.cancel();
    }

    /** A card was tapped: its answer goes in, if the text hasn't changed meanwhile. */
    private void applyAb(boolean b) {
        AbRun run = currentAb;
        if (run == null) return;
        currentAb = null;
        stopAb(run);
        abFinished();
        // Already finished when it arrived: it goes in as the card shows it.
        String fixed = run.answers[b ? 1 : 0];
        Metrics.Event event = run.event(run.same ? Metrics.Pick.SAME
                : b ? Metrics.Pick.B : Metrics.Pick.A);
        if (run.noChange(fixed)) {
            // "No change" picked: the field keeps its text, untouched.
            Metrics.record(this, event.put("result", Metrics.Result.UNCHANGED));
            rememberCleaned(fixed);
            abPanel.showKept(b);
            return;
        }
        InputConnection now = getCurrentInputConnection();
        if (now == null || !replaceIfUnchanged(now, run.selection, run.original, fixed)) {
            Metrics.record(this, event.put("result", Metrics.Result.CHANGED));
            abPanel.showChanged();
            return;
        }
        outcomes.onEdit(Metrics.Edit.AUTO_FIX);
        event.put("result", fixed.equals(run.original.trim())
                ? Metrics.Result.UNCHANGED : Metrics.Result.APPLIED);
        outcomes.start(event);
        rememberCleaned(fixed);
        abPanel.showApplied(b, run.same);
    }

    /** The panel closed without a pick: nothing changes; the event says "neither". */
    private void closeAb() {
        AbRun run = currentAb;
        if (run == null) return;
        currentAb = null;
        stopAb(run);
        abFinished();
        Metrics.record(this, run.event(Metrics.Pick.NEITHER));
    }

    /** Remembers a clean-up result; the key stays greyed out while it's the text. */
    private void rememberCleaned(String cleaned) {
        cleanedTexts.remove(cleaned);
        cleanedTexts.addLast(cleaned);
        while (cleanedTexts.size() > CLEANED_MEMORY) cleanedTexts.removeFirst();
        alreadyClean = true;
        updateCleanupKey();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                candidatesStart, candidatesEnd);
        if (fixPending()) {
            if (SystemClock.uptimeMillis() - fixLastEdit > FIX_KEY_QUIET_MS) {
                // The cursor moved without a key (a tap elsewhere): the fixed word is finished.
                finishFixWord(oldSelStart);
            } else if (newSelStart == 0 && newSelEnd == 0 && fieldEmpty()) {
                // The app sent the text with its own button and emptied the field.
                finishFixWord(oldSelStart);
            } else if (newSelStart == newSelEnd) {
                // The fix's own edit: keep the text as it now is.
                fixSnapshot();
            }
        }
        // The cursor at the very start may mean the app emptied the field after sending.
        if (newSelStart == 0 && newSelEnd == 0 && outcomes.isTracking()) checkFieldEmptied();
        // The text or the selection changed: is it (still, or again) clean?
        // Checked once things settle, not on every keystroke.
        if (cleanedTexts.isEmpty() || mainHandler == null) return;
        mainHandler.removeCallbacks(checkAlreadyClean);
        mainHandler.postDelayed(checkAlreadyClean, 150);
    }

    /**
     * Greys out the clean-up key while the text it would clean up (the
     * selection, or else the whole field) is a remembered clean-up result,
     * e.g. right after a clean-up, or after undoing back to it.
     */
    private void refreshAlreadyClean() {
        boolean clean = false;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && !cleanedTexts.isEmpty()) {
            CharSequence target = ic.getSelectedText(0);
            if (target == null || target.length() == 0) {
                android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                        new android.view.inputmethod.ExtractedTextRequest(), 0);
                target = et != null ? et.text : null;
            }
            if (target != null) {
                String text = target.toString().trim();
                clean = !text.isEmpty() && cleanedTexts.contains(text);
            }
        }
        if (clean != alreadyClean) {
            alreadyClean = clean;
            updateCleanupKey();
        }
    }

    // --- Voice edit key ---------------------------------------------------------

    /**
     * Shown while a language model is imported; selected while it listens.
     * Greyed out while a dictation records (but not while its own
     * instruction records: it stops it) and while busy.
     */
    private void updateVoiceEditKey() {
        if (voiceEditButton == null) return;
        voiceEditButton.setVisibility(LlmStore.hasModel(this) ? View.VISIBLE : View.GONE);
        voiceEditButton.setSelected(voiceEditPending);
        boolean busy = voiceEditRunning || dictationBusy() || (isRecording && !voiceEditPending);
        voiceEditButton.setEnabled(!busy);
        voiceEditButton.setAlpha(busy ? 0.4f : 1f);
    }

    /**
     * Starts recording a spoken instruction for the field's text (or the
     * selection), or stops it when it is already recording.
     */
    private void onVoiceEditKey() {
        if (voiceEditRunning) return;
        if (isRecording) {
            if (voiceEditPending) finishCapture();
            return;
        }
        if (dictationBusy()) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            if (statusView != null) statusView.setText(R.string.ime_need_mic);
            return;
        }
        if (!ModelStore.hasAnyModel(this)) {
            updateUiState();
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        voiceEditSelection = selected != null && selected.length() > 0;
        if (voiceEditSelection) {
            voiceEditOriginal = selected.toString();
        } else {
            android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                    new android.view.inputmethod.ExtractedTextRequest(), 0);
            voiceEditOriginal = et != null && et.text != null ? et.text.toString() : "";
        }
        voiceEditBefore = textBeforeSelection(ic, voiceEditSelection);
        voiceEditDropFullStop = dropsFinalFullStop(ic, voiceEditSelection, voiceEditOriginal);
        if (voiceEditOriginal.trim().isEmpty()) {
            recordNotRun(Metrics.Type.VOICE_EDIT, Metrics.Result.NOTHING, voiceEditOriginal);
            if (statusView != null) statusView.setText(R.string.ime_voice_edit_nothing);
            return;
        }
        if (voiceEditOriginal.length() > CLEANUP_MAX_CHARS) {
            recordNotRun(Metrics.Type.VOICE_EDIT, Metrics.Result.TOO_LONG, voiceEditOriginal);
            if (statusView != null) statusView.setText(R.string.ime_cleanup_too_long);
            return;
        }
        voiceEditPending = true;
        if (isPauseAudioEnabled()) {
            audioPauser.request(this);
            pauseAudioActive = true;
        }
        rememberRecordingApp();
        beginRecording();
        updateRecordButtonUI(true);
    }

    /** Applies a transcribed instruction to the text captured when the key was tapped. */
    private void applyVoiceEdit(String instruction) {
        releaseAudioFocus();
        updateRecordButtonUI(false);
        String original = voiceEditOriginal;
        boolean selection = voiceEditSelection;
        String before = voiceEditBefore;
        boolean dropFullStop = voiceEditDropFullStop;
        voiceEditOriginal = null;
        if (instruction == null || instruction.trim().isEmpty() || original == null) {
            recordVoiceEditEnd(Metrics.Result.EMPTY, true, original);
            if (statusView != null) statusView.setText(R.string.voice_no_speech);
            return;
        }
        // The instruction's recording and transcription; the model's part follows.
        Metrics.Event edit = recordingEvent(Metrics.Type.VOICE_EDIT, Metrics.Result.APPLIED, true)
                .length(original)
                .put("instr_words", Metrics.words(instruction))
                .put("nth", outcomes.voiceEditsSoFar() + 1);
        voiceEditRunning = true;
        updateCleanupKey();
        if (statusView != null) statusView.setText(R.string.ime_voice_edit_running);
        if (voiceEditPanel != null) voiceEditPanel.showEditing(instruction);
        if (bigKeys != null) bigKeys.setEditInstruction(instruction);
        long editStarted = SystemClock.elapsedRealtime();
        LlmEngine.edit(this, original, instruction.trim(), (result, error) -> {
            voiceEditRunning = false;
            updateCleanupKey();
            edit.put("secs", (SystemClock.elapsedRealtime() - editStarted) / 1000.0).llm(result);
            String edited = result != null ? result.text : null;
            if (error != null || !LlmEngine.isPlausibleEdit(original, edited)) {
                Metrics.record(this, edit.put("result",
                        error != null ? Metrics.Result.FAILED : Metrics.Result.REJECTED));
                if (statusView != null) statusView.setText(R.string.ime_voice_edit_failed);
                if (voiceEditPanel != null) voiceEditPanel.showFailed(R.string.ime_voice_edit_failed);
                return;
            }
            edit.put("out_chars", edited.trim().length());
            // Like Auto Fix: no final full stop unless asked for, and a
            // selection that continues a sentence keeps its lower-case start.
            String fixed = continueSentence(before,
                    dropFullStop ? dropFinalFullStop(edited).trim() : edited.trim(),
                    this::capitalizedDictionaryWords);
            InputConnection now = getCurrentInputConnection();
            if (now == null || !replaceIfUnchanged(now, selection, original, fixed)) {
                Metrics.record(this, edit.put("result", Metrics.Result.CHANGED));
                if (statusView != null) statusView.setText(R.string.ime_cleanup_changed);
                if (voiceEditPanel != null) voiceEditPanel.showFailed(R.string.ime_cleanup_changed);
                return;
            }
            outcomes.onEdit(Metrics.Edit.VOICE_EDIT);
            if (fixed.equals(original.trim())) edit.put("result", Metrics.Result.UNCHANGED);
            // Followed until sent or left: was the first voice edit enough?
            outcomes.start(edit);
            if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
            if (voiceEditPanel != null) voiceEditPanel.showApplied(instruction);
            if (bigKeys != null) bigKeys.showEdited(instruction);
        });
    }

    /**
     * Whether an Auto Fix or voice edit answer goes in without the model's
     * final full stop: like a dictation, unless the setting asks for it, the
     * text already ended with one, or more text follows the selection (the
     * full stop ends a sentence there).
     */
    private boolean dropsFinalFullStop(InputConnection ic, boolean selection, String original) {
        boolean atEnd = !selection;
        if (selection) {
            CharSequence after = ic.getTextAfterCursor(64, 0);
            atEnd = after == null || after.toString().trim().isEmpty();
        }
        return atEnd && !original.trim().endsWith(".")
                && !new java.io.File(getFilesDir(), FINAL_FULL_STOP).exists();
    }

    /** The text before the selection, for {@link #continueSentence}; "" for the whole field. */
    private static String textBeforeSelection(InputConnection ic, boolean selection) {
        if (!selection) return "";
        CharSequence before = ic.getTextBeforeCursor(100, 0);
        return before == null ? "" : before.toString();
    }

    /** Puts {@code cleaned} in place of {@code original} if it is still there unchanged. */
    private boolean replaceIfUnchanged(InputConnection ic, boolean selection,
                                       String original, String cleaned) {
        if (selection) {
            CharSequence selected = ic.getSelectedText(0);
            if (selected == null || !original.contentEquals(selected)) return false;
            sealUndoStep(ic);
            boolean ok = ic.commitText(cleaned, 1);
            sealUndoStep(ic);
            return ok;
        }
        android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                new android.view.inputmethod.ExtractedTextRequest(), 0);
        if (et == null || et.text == null || !original.contentEquals(et.text)) return false;
        sealUndoStep(ic);
        ic.beginBatchEdit();
        ic.setSelection(0, et.text.length());
        boolean ok = ic.commitText(cleaned, 1);
        ic.endBatchEdit();
        sealUndoStep(ic);
        return ok;
    }

    /** Inserts a finished dictation (after the optional clean-up), on the main thread. */
    private void deliverDictation(String text) {
        dictationCleaning = false;
        updateCleanupKey();
        // The full stop that ends a dictation is left out unless asked for:
        // the full stop key adds it ("Hello world" + . = "Hello world. ").
        if (!new java.io.File(getFilesDir(), FINAL_FULL_STOP).exists()) text = dropFinalFullStop(text);
        String committed = text + " ";
        Metrics.Event event = dictationEvent != null ? dictationEvent
                : dictationEvent(Metrics.Result.INSERTED, false);
        dictationEvent = null;
        event.length(text);
        InputConnection ic = getCurrentInputConnection();
        if (inputActive && ic != null && isRecordingApp()) {
            outcomes.start(event, commitTranscribedText(ic, committed));
        } else {
            // No editor is focused right now (common on long transcribes where
            // a web field in Firefox/Gemini dropped focus while we processed
            // audio), or the focused field is in another app than the one
            // the dictation was for. Defer the text until a field of that
            // app is focused again instead of losing it or typing it into
            // the wrong app.
            pendingCommitText = committed;
            pendingCommitEvent = event;
        }
        // A new recording may have started during the clean-up: leave its UI alone.
        if (isRecording) return;
        releaseAudioFocus();
        updateRecordButtonUI(false);
        if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
        if (pendingSwitchBack) {
            pendingSwitchBack = false;
            switchAwayFromVoiceKeyboard();
        }
    }

    /** "Hello world." → "Hello world"; an ellipsis, "?" or "!" stays. */
    static String dropFinalFullStop(String text) {
        String t = text.replaceAll("\\s+$", "");
        if (t.endsWith(".") && !t.endsWith("..")) return t.substring(0, t.length() - 1);
        return text;
    }

    // Commits transcribed text into the active input connection.
    /** Inserts a dictation's text; returns how many characters went in. */
    private int commitTranscribedText(InputConnection ic, String committed) {
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        char last = before != null && before.length() > 0 ? before.charAt(before.length() - 1) : 0;
        EditorInfo editor = getCurrentInputEditorInfo();
        if (editor != null && RAW_DICTATION.equals(editor.privateImeOptions)) {
            // A list of spellings (the dictionary's "Also heard as"): one per
            // dictation, without the space or the punctuation after it, and
            // after a comma if the field already has one ("hoy land, goy land").
            committed = committed.trim().replaceAll("[.!?…]+$", "");
            // Spaces right before the cursor (typed, or left by an older
            // version) don't count: "hoy land " + "goy land" is two spellings.
            CharSequence tail = ic.getTextBeforeCursor(100, 0);
            String text = tail == null ? "" : tail.toString();
            String trimmed = text.replaceAll("\\s+$", "");
            int spaces = text.length() - trimmed.length();
            if (!trimmed.isEmpty() && !trimmed.endsWith(",")) {
                if (spaces > 0) ic.deleteSurroundingText(spaces, 0);
                committed = ", " + committed;
            } else if (trimmed.endsWith(",") && spaces == 0) {
                committed = " " + committed;
            }
        } else {
            // A dictation that continues a sentence starts in lower case
            // ("Hello world" + "How are you" = "Hello world how are you").
            CharSequence tail = ic.getTextBeforeCursor(100, 0);
            committed = continueSentence(tail == null ? "" : tail.toString(), committed,
                    this::capitalizedDictionaryWords);
            if (last != 0 && !Character.isWhitespace(last)) {
                // Keep the dictation apart from a word right before the cursor
                // ("hello wor" + "Weather" must not become "hello worWeather").
                committed = " " + committed;
            }
        }
        sealUndoStep(ic);
        ic.commitText(committed, 1);
        sealUndoStep(ic);
        if (editor == null || !RAW_DICTATION.equals(editor.privateImeOptions)) noteDictation(committed);
        return committed.length();
    }

    /** Closing marks that may follow a sentence's end: "Yes." or (see below.) */
    private static final String CLOSING = ")]}\"'”’»";

    /**
     * The dictation with its first letter in lower case when the text before
     * it ({@code before}) doesn't end a sentence: not empty, no new line after
     * it, and not ending with . ! ? or … (closing quotes and brackets aside).
     * The first word keeps its capital when it is "I" (I'm, I'll…), has
     * another capital (PDF, iPhone), or begins one of {@code keep}'s keys
     * (the user's dictionary words that start with a capital: Coolblue,
     * New York), read only when needed.
     */
    static String continueSentence(String before, String dictation,
                                   java.util.function.Supplier<java.util.Set<String>> keep) {
        String trimmed = before.replaceAll("\\s+$", "");
        if (trimmed.isEmpty() || before.substring(trimmed.length()).indexOf('\n') >= 0) return dictation;
        int end = trimmed.length();
        while (end > 0 && CLOSING.indexOf(trimmed.charAt(end - 1)) >= 0) end--;
        if (end == 0) return dictation;
        char mark = trimmed.charAt(end - 1);
        if (mark == '.' || mark == '!' || mark == '?' || mark == '…') return dictation;
        // The first word, after any opening quote or bracket.
        int start = 0;
        while (start < dictation.length() && !Character.isLetter(dictation.codePointAt(start))) {
            start += Character.charCount(dictation.codePointAt(start));
        }
        if (start >= dictation.length()) return dictation;
        int stop = start;
        while (stop < dictation.length() && !Character.isWhitespace(dictation.charAt(stop))) stop++;
        String word = dictation.substring(start, stop);
        int first = word.codePointAt(0);
        if (!Character.isUpperCase(first)) return dictation;
        if (word.equals("I") || word.startsWith("I'") || word.startsWith("I’")) return dictation;
        String rest = word.substring(Character.charCount(first));
        for (int i = 0; i < rest.length(); i++) {
            if (Character.isUpperCase(rest.charAt(i))) return dictation;
        }
        // A dictionary word, of one word or more ("Coolblue", "New York").
        String wordKey = Dictionary.key(word);
        String textKey = Dictionary.key(dictation.substring(start, Math.min(dictation.length(), start + 80)));
        for (String k : keep.get()) {
            if (k.startsWith(wordKey) && textKey.startsWith(k)) return dictation;
        }
        return dictation.substring(0, start)
                + new String(Character.toChars(Character.toLowerCase(first)))
                + dictation.substring(start + Character.charCount(first));
    }

    /**
     * A Big keys quick reply, cased for where it goes: a capital at the start
     * of a sentence ("Merci"), none inside one ("Oui merci"), the same rule as
     * a dictation that continues a sentence (I, PDF and dictionary words keep
     * theirs). After a space, unless it starts the text.
     */
    private void insertQuickReply(String reply) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence got = ic.getTextBeforeCursor(200, 0);
        String before = got == null ? "" : got.toString();
        String text = atSentenceStart(before) ? capitalizeFirst(reply)
                : continueSentence(before, reply, this::capitalizedDictionaryWords);
        boolean spaced = before.isEmpty() || Character.isWhitespace(before.charAt(before.length() - 1));
        commitKey(spaced ? text : " " + text);
    }

    /**
     * True if text typed after {@code before} starts a sentence: nothing
     * before it, a new line, or . ! ? … (closing quotes and brackets aside).
     */
    static boolean atSentenceStart(String before) {
        String trimmed = before.replaceAll("\\s+$", "");
        if (trimmed.isEmpty() || before.substring(trimmed.length()).indexOf('\n') >= 0) return true;
        int end = trimmed.length();
        while (end > 0 && CLOSING.indexOf(trimmed.charAt(end - 1)) >= 0) end--;
        if (end == 0) return true;
        char mark = trimmed.charAt(end - 1);
        return mark == '.' || mark == '!' || mark == '?' || mark == '…';
    }

    /** The first letter (after any opening quote or bracket) in capitals. */
    static String capitalizeFirst(String text) {
        int start = 0;
        while (start < text.length() && !Character.isLetter(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        if (start >= text.length()) return text;
        int first = text.codePointAt(start);
        return text.substring(0, start) + new String(Character.toChars(Character.toTitleCase(first)))
                + text.substring(start + Character.charCount(first));
    }

    /** Keys of the dictionary's words that start with a capital (Coolblue, Gooiland). */
    private java.util.Set<String> capitalizedDictionaryWords() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Dictionary.Word w : Dictionary.load(this).words) {
            if (w.word != null && !w.word.isEmpty() && Character.isUpperCase(w.word.codePointAt(0))) {
                keys.add(Dictionary.key(w.word));
            }
        }
        return keys;
    }

    /**
     * Ends the editor's current undo step, so that what the keyboard inserts
     * next (a dictation, a paste, a voice edit) undoes on its own. Android's
     * text fields merge an insertion that starts where the previous one ended
     * into the same undo step, so back-to-back dictations would otherwise
     * undo all at once. A correction report freezes the last step; an empty
     * one highlights nothing. Editors that don't support it ignore it.
     */
    private static void sealUndoStep(InputConnection ic) {
        try {
            ic.commitCorrection(new android.view.inputmethod.CorrectionInfo(0, "", ""));
        } catch (RuntimeException e) {
            Log.w(TAG, "commitCorrection failed", e);
        }
    }

    // --- Usage metrics --------------------------------------------------------

    private Metrics.Event dictationEvent(Metrics.Result result, boolean transcribed) {
        return recordingEvent(Metrics.Type.DICTATION, result, transcribed);
    }

    /**
     * The metrics event of a step that recorded the voice (a dictation, or a
     * voice edit's instruction): its result, the recording's length, the
     * speech model, and (once transcribed) the wait from stop to text.
     */
    private Metrics.Event recordingEvent(Metrics.Type type, Metrics.Result result, boolean transcribed) {
        Metrics.Event e = new Metrics.Event(type)
                .put("result", result)
                .speechModel(this);
        long stopped = recordingStoppedAt > 0 ? recordingStoppedAt : SystemClock.elapsedRealtime();
        if (recordingStartedAt > 0 && stopped >= recordingStartedAt) {
            e.put("rec_s", (stopped - recordingStartedAt) / 1000.0);
        }
        if (transcribed && recordingStoppedAt > 0) {
            e.put("wait_s", (SystemClock.elapsedRealtime() - recordingStoppedAt) / 1000.0);
        }
        return e;
    }

    /** Records a dictation that ended without text (nothing heard, cancelled, error). */
    private void recordDictationEnd(Metrics.Result result, boolean transcribed) {
        if (result == Metrics.Result.CANCELLED) {
            // Still recording: it stops now.
            recordingStoppedAt = SystemClock.elapsedRealtime();
        }
        Metrics.record(this, dictationEvent(result, transcribed).put("chars", 0).put("words", 0));
    }

    /**
     * Records a voice edit that ended before the model ran (cancelled, nothing
     * heard): the length of the text it was for, never the text.
     */
    private void recordVoiceEditEnd(Metrics.Result result, boolean transcribed, String target) {
        if (result == Metrics.Result.CANCELLED) recordingStoppedAt = SystemClock.elapsedRealtime();
        Metrics.record(this, recordingEvent(Metrics.Type.VOICE_EDIT, result, transcribed)
                .length(target).put("nth", outcomes.voiceEditsSoFar() + 1));
    }

    /** Records an Auto Fix or voice edit that didn't reach the model (no text, too long). */
    private void recordNotRun(Metrics.Type type, Metrics.Result result, String text) {
        Metrics.Event e = new Metrics.Event(type).put("result", result).length(text);
        if (type == Metrics.Type.VOICE_EDIT) e.put("nth", outcomes.voiceEditsSoFar() + 1);
        Metrics.record(this, e);
    }

    /**
     * The field may have just emptied itself: an app clears its field after
     * sending (its own send button). Counts as a submit when the keyboard
     * didn't empty it.
     */
    private void checkFieldEmptied() {
        if (!outcomes.emptiedByApp()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        // null means the field can't be read (not that it's empty).
        if (before != null && before.length() == 0 && after != null && after.length() == 0) {
            outcomes.onSubmit(Metrics.Via.FIELD_CLEARED);
        }
    }

    // Commits text that finished transcribing while no field was focused. Called
    // from onStartInputView when an editor (and a live input connection) is
    // available again.
    private void flushPendingText() {
        if (pendingCommitText == null) return;
        // Only into the app it was dictated for; keep holding it otherwise.
        if (!isRecordingApp()) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            int inserted = commitTranscribedText(ic, pendingCommitText);
            pendingCommitText = null;
            if (pendingCommitEvent != null) outcomes.start(pendingCommitEvent, inserted);
            pendingCommitEvent = null;
        }
    }
    public void onAudioLevel(float level) {
        mainHandler.post(() -> {
            if (micLevelView != null) micLevelView.setLevel(level);
            if (bigKeys != null) bigKeys.setMicLevel(level);
        });
    }

    private boolean isPauseAudioEnabled() {
        return !new File(getFilesDir(), SettingsMigration.PAUSE_AUDIO_OFF).exists();
    }

    /** "Record in background" is default ON; the marker file is the opt-out. */
    private boolean isStopOnHideEnabled() {
        return new File(getFilesDir(), "stop_on_hide").exists();
    }
}
