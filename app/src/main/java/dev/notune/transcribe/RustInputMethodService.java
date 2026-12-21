package dev.notune.transcribe;

import android.annotation.SuppressLint;
import androidx.core.view.WindowInsetsCompat;
import android.inputmethodservice.InputMethodService;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.content.Context;
import android.content.pm.PackageManager;
import android.view.inputmethod.EditorInfo;
import android.view.ContextThemeWrapper;
import android.os.SystemClock;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    // "Add a fixed word": the dictated text of this field, the language it
    // was dictated in, and the dictated letters being replaced
    // by typed ones (both cleared when the word ends or the edit stops being
    // a fix). Kept in memory only, never stored or counted.
    private final TypingFix fix = new TypingFix();
    private String dictatedLanguage = "en";
    /** The strip above the keys that offers to add a fixed word. */
    private FixOfferStrip fixStrip;

    private int layoutMode = LAYOUT_VOICE;
    /** The Speak key can start a recording (not while a dictation is being transcribed). */
    private boolean speakEnabled = true;
    /** The language key can be switched (until the recording's transcription starts). */
    private boolean modelSwitchEnabled = true;
    private android.widget.PopupWindow punctuationPopup;
    private View inputView;
    /** The keyboard (Big keys); null only while the view isn't built. */
    private BigKeysView bigKeys;
    /** The Big keys settings the view was built with (rebuilt when they change). */
    private long bigKeysStamp;
    /** Your languages as the view was built (their letters may change in the app). */
    private long languagesStamp;
    /** The language on the language key when the Big keys were built (their words are in it). */
    private String bigKeysLanguage = "en";
    /** The Big keys' language. */
    private Locale bigKeysLocale;
    /** Auto Fix A/B (debug mode): both answers over the keys. */
    private AbPanel abPanel;
    /** What the A/B panel's picks do. */
    private final AbPanel.Listener abListener = new AbPanel.Listener() {
        @Override
        public void onPick(boolean b) {
            if (currentTab != null) pickTab(b);
            else applyAb(b);
        }

        @Override
        public void onClose() {
            if (currentTab != null) closeTab();
            else closeAb();
        }
    };
    /** The transcription A/B shown in {@link #abPanel}, or null. */
    private TabRun currentTab;
    /** This recording isn't compared (a voice edit…): B's text, when it comes, is ignored. */
    private boolean tabIgnoreB;
    /** The A/B Auto Fix shown in {@link #abPanel}, or null. */
    private AbRun currentAb;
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
    // Adds whatever is copied while this keyboard is active to the list.
    private final android.content.ClipboardManager.OnPrimaryClipChangedListener clipListener =
            this::captureClipboard;
    // When the running recording started (elapsedRealtime), for the timer.
    private long recordingStartedAt = 0;
    // Updates the recording time in the status once a second.
    private final Runnable recordingTimer = new Runnable() {
        @Override
        public void run() {
            updateRecordingTime();
            if (isRecording) mainHandler.postDelayed(this, 1000);
        }
    };
    // Night flag the current input view was inflated with, so it can be rebuilt
    // if the theme preference changes while this process stays alive.
    private boolean viewIsNight = false;
    private Handler mainHandler;
    private boolean isRecording = false;
    private boolean pendingSwitchBack = false;
    private String lastStatus = "Initializing...";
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
            Languages.apply(this);
            initNative(this);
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
            ((TouchWatchLayout) view).setTouchListener(e -> {
                if (abPanel != null) abPanel.onKeyboardTouch(e);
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

            // The status (tap to speak, processing, errors…) is kept in a text
            // view that isn't shown: the Speak key shows it (see bigNote).
            statusView = new TextView(themed);
            setUpBigKeys((LinearLayout) view, night);
            setUpFixStrip((LinearLayout) view);
            showLayout(layoutMode);

            updateUiState();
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
            // A rebuilt view (theme change) during a recording keeps showing it.
            if (isRecording) updateRecordButtonUI(true);
            return view;
        } catch (Exception e) {
            Log.e(TAG, "Error in onCreateInputView", e);
            TextView errorView = new TextView(this);
            errorView.setText(getString(R.string.ime_load_error, String.valueOf(e.getMessage())));
            return errorView;
        }
    }

    /** The Speak key: starts a recording, or stops the running one. */
    private void onSpeakKey() {
        if (!speakEnabled && !isRecording) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            statusView.setText(getString(R.string.two_lines,
                    getString(R.string.ime_need_mic), getString(R.string.ime_need_mic_hint)));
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
    }

    private void deleteBackward() {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic != null && spaceFix != null) {
            // Delete right after the space bar fixed a word: the word as typed comes back.
            String[] undo = spaceFix;
            spaceFix = null;
            CharSequence before = ic.getTextBeforeCursor(undo[1].length() + 1, 0);
            if (before != null && before.toString().equals(undo[1] + " ")) {
                historyBefore(ic, EditHistory.Kind.STEP);
                ic.deleteSurroundingText(undo[1].length() + 1, 0);
                ic.commitText(undo[0], 1);
                historyAfter(ic, EditHistory.Kind.STEP);
                return;
            }
        }
        if (ic != null) {
            historyBefore(ic, EditHistory.Kind.DELETE);
            deleteKey(ic);
            historyAfter(ic, EditHistory.Kind.DELETE);
        }
    }

    /** One Delete key press: the letter before the cursor, or the selection. */
    private void deleteKey(InputConnection ic) {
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

    // --- Add a fixed word ----------------------------------------------------------

    /** True when the field has no text around the cursor at all. */
    private boolean fieldEmpty() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return false;
        CharSequence b = ic.getTextBeforeCursor(1, 0);
        CharSequence a = ic.getTextAfterCursor(1, 0);
        return (b == null || b.length() == 0) && (a == null || a.length() == 0);
    }

    private void noteDictation(String text) {
        fix.noteDictation(text);
        dictatedLanguage = Languages.current(this);
    }

    private void fixReset() {
        fix.reset();
    }

    /** A fix is under way: dictated text was removed (and maybe letters typed). */
    private boolean fixPending() {
        return fix.pending();
    }

    /** A character (or a selection) is deleted: dictated letters go to the fix, typed ones come off it. */
    private void fixBeforeDelete(InputConnection ic) {
        fix.beforeDelete(TextField.of(ic), SystemClock.uptimeMillis());
    }

    /**
     * A key typed: a letter adds to the fix; anything else (space, mark,
     * emoji, phrase) ends the word, which may then be offered for the
     * dictionary: a fix of dictated text, or a new word typed on the keys.
     */
    private void fixBeforeType(InputConnection ic, String text) {
        if (fix.beforeType(TextField.of(ic), text, SystemClock.uptimeMillis())) {
            String typedWord = fix.takeTypedWord();
            learnFinishedWord(ic);
            // The space (or mark) goes in at the cursor, so what follows it is another word.
            if (!finishFixWord(-1, true)) offerTypedWord(ic, typedWord);
        }
    }

    /** A mark typed at the cursor ends the word: learned, and offered as after a space. */
    private void endWordForMark() {
        InputConnection ic = getCurrentInputConnection();
        String typedWord = fix.endTypedWord();
        learnFinishedWord(ic);
        if (!finishFixWord(-1, true) && ic != null) offerTypedWord(ic, typedWord);
    }

    /**
     * A word typed letter by letter was just finished ({@code typedWord},
     * still right before the cursor): offered for the dictionary if the
     * word list and your words don't have it (see {@link FixedWords#typedWord}).
     */
    private void offerTypedWord(InputConnection ic, String typedWord) {
        if (typedWord == null || typedWord.isEmpty() || fixStrip == null || !suggestionsWanted()) return;
        EditorInfo info = getCurrentInputEditorInfo();
        if (info == null || RAW_DICTATION.equals(info.privateImeOptions) || isWebAddressField(info)
                || (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
            return;
        }
        if (!typedWord.equals(wordBeforeCursor(ic))) return;
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        String before = b == null ? "" : b.toString();
        offerWord(typedWord, contextWords(before.substring(0, Math.max(0, before.length() - typedWord.length()))),
                false);
    }

    /**
     * Offers {@code word} for My words if the word list and your words don't
     * have it ({@link FixedWords#typedWord}); {@code chosen}: picked as typed
     * on the bar's left key, so even if it looks like a slip.
     */
    private void offerWord(String word, String[] context, boolean chosen) {
        String language = suggestLanguage();
        WordSuggest data = language == null ? null : WordSuggest.get(this, language);
        LearnedWords learned = LearnedWords.peek(this);
        if (data == null || learned == null || fixStrip == null) return;
        String typedWord = word;
        String dictionaryLanguage = bigKeysLanguage;
        FixedWords.Offer offer;
        synchronized (learned) {
            offer = FixedWords.typedWord(FixedWords.lookup(this), data, context[0], context[1], typedWord,
                    keyLayout(), myWords(),
                    BigKeysPrefs.learnTyping(this) ? learned.data(language) : null,
                    learned.hiddenNorms(), dictionaryLanguage, chosen);
        }
        if (offer != null) fixStrip.show(offer);
    }

    /**
     * The word typed over dictated text is finished (a space, a mark, Send,
     * the cursor moving away): offer it, if {@link FixedWords#decide} says so,
     * in the language it was dictated in. {@code at} is
     * where the fix was made when the cursor has moved away since, else -1.
     */
    private void finishFixWord(int at) {
        finishFixWord(at, false);
    }

    /**
     * As above; {@code split} when a space or a mark typed at the cursor
     * ends the word: the text after the cursor is then a word of its own
     * ("shed|make" → "shared make" is the fix "shared", not "sharedmake").
     * True if the offer is showing.
     */
    private boolean finishFixWord(int at, boolean split) {
        if (fixStrip == null) {
            fixReset();
            return false;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) {
            fixReset();
            return false;
        }
        TypingFix.Finished done = fix.finish(TextField.of(ic), at, split);
        if (done == null) return false;
        // The misheard word was counted with the dictation: take that back.
        if (done.before.endsWith(done.start)) {
            unlearnHeard(done.before.substring(0, done.before.length() - done.start.length()), done.heard);
        }
        String language = dictatedLanguage;
        FixedWords.Offer offer = FixedWords.decide(this, done.word, done.heard, language, done.nameLike());
        if (offer == null) return false;
        fixStrip.show(offer);
        return true;
    }

    /** A dictated word replaced: its count (and pair and triple) from the dictation is taken back. */
    private void unlearnHeard(String before, String heard) {
        if (heard == null || heard.trim().isEmpty() || heard.trim().contains(" ")) return;
        String language = suggestLanguage();
        LearnedWords learned = LearnedWords.peek(this);
        if (language == null || learned == null || !BigKeysPrefs.learnTyping(this)) return;
        String[] context = contextWords(before);
        learned.unlearn(language, context[0], context[1], heard.trim());
        learned.saveSoon(this);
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
        if (bigKeys != null) {
            // Inside the keys, so the keyboard never grows.
            bigKeys.setOfferStrip(fixStrip);
            return;
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(6 * getResources().getDisplayMetrics().density);
        root.addView(fixStrip, 0, lp);
    }

    // --- Word suggestions over the letters (WordSuggest) -----------------------------

    /** The word being typed: from a letter, with apostrophes and hyphens inside. */
    private static final java.util.regex.Pattern TYPED_WORD =
            java.util.regex.Pattern.compile("\\p{L}[\\p{L}'\u2019-]*$");

    /** What the bar shows now, and the word it was made for. */
    private List<WordSuggest.Suggestion> suggestions = Collections.emptyList();
    private String suggestedFor = "";
    /** The space bar's last fix, {as typed, fixed}, for Delete right after; null otherwise. */
    private String[] spaceFix;
    private int suggestRetries;
    private List<String> myWords = Collections.emptyList();
    private long myWordsStamp = -1;
    private final Runnable refreshSuggestions = this::refreshSuggestions;

    /** The letters of the language on the key (the suggestions tell slips by them). */
    private KeyLayout keyLayout() {
        return Languages.layout(this, bigKeysLanguage);
    }

    /** The word data of the language on the key: English and French have some; others none. */
    private String suggestLanguage() {
        return "en".equals(bigKeysLanguage) || "fr".equals(bigKeysLanguage) ? bigKeysLanguage : null;
    }

    /**
     * Why the letters show no suggestions in the field now, in words (for
     * developer mode), or null when they show them.
     */
    private String suggestionsOff(EditorInfo info) {
        if (info == null) return "no field";
        if (suggestLanguage() == null) return "no word list for " + Languages.name(bigKeysLanguage);
        if ((info.inputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return "not a text field";
        if ((plainPunctuationField() && !isWebAddressField(info)) || isEmailField(info)) {
            return "an e-mail address or password field";
        }
        return null;
    }

    /**
     * A web address field, such as Chrome's address bar: people type search
     * words there, so the keys suggest words; but nothing typed there is
     * learned or offered for My words.
     */
    static boolean isWebAddressField(EditorInfo info) {
        return info != null
                && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_TEXT
                && (info.inputType & EditorInfo.TYPE_MASK_VARIATION) == EditorInfo.TYPE_TEXT_VARIATION_URI;
    }

    /**
     * Fix on space applies wherever the suggestions show: in a field that
     * says "no suggestions" (many apps say it on ordinary text, such as
     * Gemini's prompt box) and in a web address field too, never with
     * exceptions of its own.
     */
    private boolean fixOnSpaceHere() {
        return BigKeysPrefs.fixOnSpace(this);
    }

    /**
     * Developer mode with "Show field info" on: what the field asks for, and
     * whether the letters suggest words there, in the offer strip (on every layout; a toast from
     * a keyboard may never show), with Copy and OK. Posted: the keys may be
     * rebuilt for the new field first.
     */
    private void showFieldInfo(EditorInfo info) {
        if (info == null || !DeveloperMode.fieldInfo(this)) return;
        mainHandler.post(() -> {
            if (fixStrip == null || !DeveloperMode.fieldInfo(this)) return;
            String off = suggestionsOff(info);
            String text = FieldInfo.describe(info.inputType, info.imeOptions) + "\n"
                    + (off != null ? "Suggestions: off (" + off + ")"
                    : isWebAddressField(info)
                    ? "Suggestions: on (a web address: nothing learned or offered for My words)"
                    : (info.inputType & EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
                    ? "Suggestions: on (although the app asks for none)"
                    : "Suggestions: on");
            fixStrip.ask(text, getString(R.string.field_info_copy), getString(R.string.field_info_ok), () -> {
                android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("field", text));
            }, () -> { });
        });
    }

    /** On the letters, in a text field that isn't for an e-mail address, a password or numbers. */
    private boolean suggestionsWanted() {
        if (bigKeys == null || layoutMode != LAYOUT_LETTERS) return false;
        EditorInfo info = getCurrentInputEditorInfo();
        // Also where the app asks for none (many apps say it on ordinary text,
        // such as Gemini's prompt box), and in a web address field (search
        // words; see isWebAddressField).
        return info != null && (!plainPunctuationField() || isWebAddressField(info)) && !isEmailField(info);
    }

    /** The word right before the cursor ("" if none); null with a selection or inside a word. */
    private static String wordBeforeCursor(InputConnection ic) {
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) return null;
        CharSequence before = ic.getTextBeforeCursor(48, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        if (before == null) return null;
        if (after != null && after.length() > 0 && Character.isLetterOrDigit(after.charAt(0))) return null;
        java.util.regex.Matcher m = TYPED_WORD.matcher(before);
        return m.find() ? m.group() : "";
    }

    /** The last dictation's last word, and the text before the cursor right after it. */
    private String[] lastSpoken;

    private void rememberSpoken(InputConnection ic) {
        lastSpoken = null;
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        if (b == null) return;
        String before = b.toString();
        java.util.regex.Matcher m = TYPED_WORD.matcher(before.replaceAll("\\s+$", ""));
        if (m.find()) lastSpoken = new String[]{m.group(), before};
    }

    /** Coalesced: several changes in a row make one new list. */
    private void scheduleSuggestions() {
        if (mainHandler == null) return;
        mainHandler.removeCallbacks(refreshSuggestions);
        mainHandler.post(refreshSuggestions);
    }

    /** Suggestions are worked out here, off the main thread, one job at a time. */
    private final java.util.concurrent.ExecutorService suggestWorker =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** The latest job: an older one's result, arriving late, is dropped. */
    private int suggestGeneration;

    /** What one suggestion job needs (read on the main thread) and what it found. */
    private static final class SuggestJob {
        int generation;
        String language;
        WordSuggest data;
        LearnedWords learned;
        boolean learn;
        List<String> myWords;
        java.util.Set<String> hidden;
        KeyLayout layout;
        // The letters' bar: the word being typed ("" after a space) and the two words before.
        boolean letters;
        String typed = "";
        String[] context;
        boolean capital;
        // The word after the cursor, when typing in the middle of a sentence (else null).
        String next;
        // Fix on space: the middle key shows what the space bar puts in.
        boolean fixOnSpace;
        boolean nameLike;
        // The Speak screen's keys: how many, the last dictated word if unchanged, the word before the cursor.
        boolean speak;
        int n;
        String heard;
        String[] heardContext;
        String speakWord;
        String[] speakContext;
        // A word tapped or selected: other words for it (letters' bar, Speak screen).
        TouchedWord lettersTouched;
        TouchedWord speakTouched;
        // The field takes a capital at a sentence's start (for a touched word there).
        boolean capitals;
        // Found:
        List<WordSuggest.Suggestion> lettersList = Collections.emptyList();
        List<WordSuggest.Suggestion> speakList = Collections.emptyList();
        String speakHeardOut;
        String speakTypedOut;
    }

    /** The Speak screen's keys can show suggestions here: not an address, password, number or no-suggestion field. */
    private boolean speakSuggestionsWanted() {
        if (bigKeys == null || layoutMode != LAYOUT_VOICE) return false;
        EditorInfo info = getCurrentInputEditorInfo();
        // Also where the app asks for none, and in a web address field (see suggestionsWanted).
        return info != null && !isEmailField(info) && (!plainPunctuationField() || isWebAddressField(info));
    }

    private void refreshSuggestions() {
        if (bigKeys == null) return;
        SuggestJob job = new SuggestJob();
        job.generation = ++suggestGeneration;
        InputConnection ic = getCurrentInputConnection();
        String language = suggestLanguage();
        job.language = language;
        boolean waiting = false;
        boolean wantLetters = suggestionsWanted();
        boolean wantSpeak = speakSuggestionsWanted();
        if (ic != null && language != null && (wantLetters || wantSpeak)) {
            WordSuggest data = WordSuggest.get(this, language);
            LearnedWords learned = LearnedWords.peek(this);
            if (data == null || learned == null) {
                waiting = true;
            } else {
                job.data = data;
                job.learned = learned;
                job.learn = BigKeysPrefs.learnTyping(this);
                job.myWords = new ArrayList<>(myWords());
                job.hidden = learned.hiddenNorms();
                job.layout = keyLayout();
                CharSequence b = ic.getTextBeforeCursor(120, 0);
                String before = b == null ? "" : b.toString();
                String w = wordBeforeCursor(ic);
                CharSequence sel = ic.getSelectedText(0);
                String selected = sel == null ? null : sel.toString();
                job.capitals = capitalsField();
                CharSequence a = ic.getTextAfterCursor(64, 0);
                String after = a == null ? "" : a.toString();
                job.next = WordSuggest.wordAfter(after);
                if (wantLetters && w != null) {
                    job.letters = true;
                    job.typed = w;
                    String upTo = before.substring(0, Math.max(0, before.length() - w.length()));
                    job.context = contextWords(upTo);
                    // After a space, or at the start: next words, with a capital at a sentence's start.
                    job.capital = w.isEmpty() && autoCapital();
                    job.fixOnSpace = fixOnSpaceHere();
                    job.nameLike = !w.isEmpty() && Character.isUpperCase(w.codePointAt(0)) && !atSentenceStart(upTo);
                } else if (wantLetters) {
                    // Inside a word, or a word selected: other words for it.
                    job.lettersTouched = TouchedWord.find(before, selected, after, false);
                    job.letters = job.lettersTouched != null;
                }
                // The Speak screen: a word tapped (also at its end, unless it is being
                // written or corrected there, or was just dictated) or selected.
                boolean justDictated = lastSpoken != null && lastSpoken[1].equals(before)
                        && (selected == null || selected.isEmpty());
                if (wantSpeak && !justDictated) {
                    job.speakTouched = TouchedWord.find(before, selected, after,
                            fix.quiet(SystemClock.uptimeMillis()));
                }
                if (job.speakTouched != null) {
                    job.speak = true;
                    job.n = languageKeyOffered() ? 5 : 6;
                } else if (wantSpeak && (sel == null || sel.length() == 0) && !atSentenceStart(before)) {
                    job.speak = true;
                    job.n = languageKeyOffered() ? 5 : 6;
                    if (lastSpoken != null && lastSpoken[1].equals(before)) {
                        String trimmed = before.replaceAll("\\s+$", "");
                        job.heard = lastSpoken[0];
                        job.heardContext = contextWords(trimmed.substring(0, trimmed.length() - lastSpoken[0].length()));
                    }
                    job.speakWord = w;
                    String upTo = w == null || w.isEmpty() ? before : before.substring(0, before.length() - w.length());
                    job.speakContext = contextWords(upTo);
                }
            }
        }
        if (waiting) {
            // Still loading: try again shortly (a few times at most).
            if (suggestRetries++ < 20) mainHandler.postDelayed(refreshSuggestions, 250);
        } else {
            suggestRetries = 0;
        }
        if (!job.letters && !job.speak) {
            applySuggestions(job);
            return;
        }
        suggestWorker.execute(() -> {
            computeSuggestions(job);
            mainHandler.post(() -> {
                if (job.generation == suggestGeneration) applySuggestions(job);
            });
        });
    }

    /** On the worker: the lists, while the learned words hold still. */
    private static void computeSuggestions(SuggestJob job) {
        try {
            synchronized (job.learned) {
                LearnedWords.Data mine = job.learn ? job.learned.data(job.language) : null;
                if (job.lettersTouched != null) {
                    TouchedWord t = job.lettersTouched;
                    String[] c = contextWords(t.before);
                    job.lettersList = job.data.touched(c[0], c[1], t.word, t.next(), job.layout, WordSuggest.SHOWN,
                            job.myWords, mine, job.hidden);
                } else if (job.letters) {
                    job.lettersList = job.typed.isEmpty()
                            ? job.data.next(job.context[0], job.context[1], job.next, WordSuggest.SHOWN, job.myWords,
                                    mine, job.hidden)
                            : job.data.typing(job.context[0], job.context[1], job.typed, job.next, job.layout,
                                    job.myWords, mine, job.hidden, WordSuggest.SHOWN);
                    if (job.fixOnSpace && !job.typed.isEmpty()) {
                        job.lettersList = spaceFirst(job.lettersList, job.typed, SpaceFix.spaceWord(job.data,
                                job.context[0], job.context[1], job.typed, job.next, job.layout, job.myWords, mine,
                                job.hidden, job.nameLike));
                    }
                }
                if (job.speakTouched != null) {
                    TouchedWord t = job.speakTouched;
                    String[] c = contextWords(t.before);
                    job.speakList = job.data.touched(c[0], c[1], t.word, t.next(), job.layout, job.n,
                            job.myWords, mine, job.hidden);
                } else if (job.speak) {
                    List<WordSuggest.Suggestion> list = Collections.emptyList();
                    if (job.heard != null) {
                        // Right after a dictation: other words for its last word, if it looks misheard.
                        list = job.data.spoken(job.heardContext[0], job.heardContext[1], job.heard, job.n,
                                job.myWords, mine, job.hidden);
                        if (!list.isEmpty()) job.speakHeardOut = job.heard;
                    }
                    if (list.isEmpty()) {
                        if (job.speakWord != null && !job.speakWord.isEmpty()) {
                            // A word being written or corrected (letters deleted): finish or fix it,
                            // as on the letters.
                            list = job.data.typing(job.speakContext[0], job.speakContext[1], job.speakWord, job.next,
                                    job.layout, job.myWords, mine, job.hidden, job.n);
                            job.speakTypedOut = job.speakWord;
                        } else {
                            list = job.data.next(job.speakContext[0], job.speakContext[1], job.next, job.n,
                                    job.myWords, mine, job.hidden);
                        }
                    }
                    job.speakList = list;
                }
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Suggestions failed", e);
            job.lettersList = Collections.emptyList();
            job.speakList = Collections.emptyList();
        }
    }

    /**
     * With Fix on space: the bar's words in their keys' order (middle, left,
     * right): what the space bar writes in the middle ({@code spaceWord}, or
     * the word as typed when it stays), the word as typed on the left when
     * the space bar would change it (so a new word is one tap away), then
     * the next best.
     */
    static List<WordSuggest.Suggestion> spaceFirst(List<WordSuggest.Suggestion> list, String typed,
                                                   WordSuggest.Suggestion spaceWord) {
        WordSuggest.Suggestion asTyped = new WordSuggest.Suggestion(typed, false, 0);
        List<WordSuggest.Suggestion> out = new ArrayList<>();
        out.add(spaceWord != null ? spaceWord : asTyped);
        if (spaceWord != null) out.add(asTyped);
        for (WordSuggest.Suggestion s : list) {
            if (out.size() == WordSuggest.SHOWN) break;
            String key = LearnedWords.lower(s.word);
            boolean shown = false;
            for (WordSuggest.Suggestion o : out) shown |= LearnedWords.lower(o.word).equals(key);
            if (!shown) out.add(s);
        }
        return out;
    }

    /** On the main thread: the keys show what the job found. */
    private void applySuggestions(SuggestJob job) {
        if (bigKeys == null) return;
        suggestions = job.lettersList;
        suggestedFor = job.typed;
        lettersTouched = job.lettersList.isEmpty() ? null : job.lettersTouched;
        List<String> words = new ArrayList<>();
        List<Boolean> fixes = new ArrayList<>();
        for (WordSuggest.Suggestion s : job.lettersList) {
            String word = caseLike(s.word, lettersTouched != null ? lettersTouched.word : job.typed);
            if (job.capital || startsSentence(lettersTouched, job.capitals)) word = upperFirst(word);
            words.add(word);
            fixes.add(s.fix);
        }
        // A freshly copied code: the main suggestion, in any field but an e-mail field.
        if (clipOffer != null && !isEmailField(getCurrentInputEditorInfo())) {
            words.add(0, clipOffer.label);
            fixes.add(0, false);
        }
        bigKeys.setSuggestions(words, fixes);

        speakSuggestions = job.speakList;
        speakHeard = job.speakHeardOut;
        speakTyped = job.speakTypedOut;
        speakTouched = job.speakList.isEmpty() ? null : job.speakTouched;
        List<String> speakWords = new ArrayList<>();
        List<Boolean> speakFixes = new ArrayList<>();
        boolean speakCapital = startsSentence(speakTouched, job.capitals);
        for (WordSuggest.Suggestion s : job.speakList) {
            String along = speakTouched != null ? speakTouched.word : speakHeard != null ? speakHeard : speakTyped;
            String word = along != null ? caseLike(s.word, along) : s.word;
            speakWords.add(speakCapital ? upperFirst(word) : word);
            speakFixes.add(speakTouched != null || speakHeard != null || (speakTyped != null && s.fix));
        }
        bigKeys.setSpeakSuggestions(speakWords, speakFixes);
    }

    /** True for a touched word at a sentence's start, in a field that takes capitals there. */
    private static boolean startsSentence(TouchedWord t, boolean capitals) {
        return t != null && capitals && atSentenceStart(t.before);
    }

    /** The word with its first letter in capitals (bonjour → Bonjour). */
    static String upperFirst(String word) {
        if (word.isEmpty() || !Character.isLowerCase(word.codePointAt(0))) return word;
        return capitalizeFirst(word);
    }

    /** What the Speak screen's reply keys offer now, and for which word (null: next words). */
    private List<WordSuggest.Suggestion> speakSuggestions = Collections.emptyList();
    private String speakHeard;
    /** The word being written or corrected before the cursor, when the keys finish it. */
    private String speakTyped;
    /** The word tapped or selected that the keys (Speak screen, letters' bar) offer other words for. */
    private TouchedWord speakTouched;
    private TouchedWord lettersTouched;

    /**
     * A suggestion for a tapped or selected word: it takes the whole word's
     * place, in one Undo step; a dictated word replaced is taken back from
     * the learned counts, and "Add to my words?" may follow.
     */
    private void replaceTouched(String word, TouchedWord t, Metrics.Layout layout) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        TextField field = TextField.of(ic);
        // The keys may be a moment behind the cursor.
        if (!t.stillAt(field, true)) return;
        stopReading();
        spaceFix = null;
        boolean dictatedWord = fix.isDictated(t.word);
        if (dictatedWord) unlearnHeard(t.before, t.word);
        historyBefore(ic, EditHistory.Kind.STEP);
        ic.beginBatchEdit();
        t.replace(field, word);
        ic.endBatchEdit();
        learnFinishedWord(ic);
        fixReset();
        lastSpoken = null;
        outcomes.onEdit(Metrics.Edit.SUGGESTION);
        Metrics.recordSuggestion(this, layout, Metrics.SuggestKind.SPOKEN);
        historyAfter(ic, EditHistory.Kind.STEP);
        if (dictatedWord && fixStrip != null) {
            String language = dictatedLanguage;
            boolean nameLike = Character.isUpperCase(word.codePointAt(0)) && !atSentenceStart(t.before);
            FixedWords.Offer offer = FixedWords.decide(this, word, t.word, language, nameLike);
            if (offer != null) fixStrip.show(offer);
        }
    }

    /** True while the language key is on the Speak screen (you have more than one language). */
    private boolean languageKeyOffered() {
        return Languages.chosen(this).size() > 1;
    }

    /**
     * A suggestion in the Speak screen's reply keys: it replaces a misheard
     * word (and the "Add to my words?" offer follows), or comes next. One
     * Undo step; the word is learned.
     */
    private void pickSpeakSuggestion(String word) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (speakTouched != null) {
            replaceTouched(word, speakTouched, Metrics.Layout.VOICE);
            return;
        }
        stopReading();
        spaceFix = null;
        if (speakTyped != null && speakHeard == null) {
            // Finishing a word being written or corrected: as on the letters
            // (replaced with a space, one Undo step, the dictionary offer).
            pickSuggestion(word);
            return;
        }
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        String before = b == null ? "" : b.toString();
        String heard = speakHeard;
        historyBefore(ic, EditHistory.Kind.STEP);
        if (heard != null && lastSpoken != null && lastSpoken[1].equals(before)) {
            int spaces = before.length() - before.replaceAll("\\s+$", "").length();
            String heardStart = before.substring(0, before.length() - spaces - heard.length());
            unlearnHeard(heardStart, heard);
            ic.deleteSurroundingText(heard.length() + spaces, 0);
            ic.commitText(word, 1);
            learnFinishedWord(ic);
            ic.commitText(" ", 1);
            lastSpoken = null;
            outcomes.onEdit(Metrics.Edit.SUGGESTION);
            Metrics.recordSuggestion(this, Metrics.Layout.VOICE, Metrics.SuggestKind.SPOKEN);
            historyAfter(ic, EditHistory.Kind.STEP);
            String language = dictatedLanguage;
            String trimmed = before.replaceAll("\\s+$", "");
            String start = trimmed.substring(0, trimmed.length() - heard.length());
            boolean nameLike = Character.isUpperCase(word.codePointAt(0)) && !atSentenceStart(start);
            FixedWords.Offer offer = FixedWords.decide(this, word, heard, language, nameLike);
            if (offer != null && fixStrip != null) fixStrip.show(offer);
            return;
        }
        String text = word;
        if (!before.isEmpty()) {
            char last = before.charAt(before.length() - 1);
            if (!Character.isWhitespace(last) && "([{\"'«“‘-/".indexOf(last) < 0) text = " " + word;
        }
        ic.commitText(text, 1);
        learnFinishedWord(ic);
        ic.commitText(" ", 1);
        outcomes.onEdit(Metrics.Edit.SUGGESTION);
        Metrics.recordSuggestion(this, Metrics.Layout.VOICE, Metrics.SuggestKind.NEXT);
        historyAfter(ic, EditHistory.Kind.STEP);
    }

    /** The dictionary's own words (My words), read again only when the dictionary changes. */
    private List<String> myWords() {
        java.io.File f = new java.io.File(getFilesDir(), Dictionary.FILE);
        long stamp = f.exists() ? f.lastModified() ^ (f.length() << 20) : 0;
        if (stamp != myWordsStamp) {
            myWordsStamp = stamp;
            List<String> list = new ArrayList<>();
            if (stamp != 0) {
                for (Dictionary.Word w : Dictionary.load(this).words) {
                    if (w.word != null && !w.word.trim().isEmpty()) list.add(w.word.trim());
                }
            }
            myWords = list;
        }
        return myWords;
    }

    /** The suggestion written the way the word was typed: Bonj → Bonjour, BONJ → BONJOUR; names keep theirs. */
    static String caseLike(String word, String typed) {
        if (typed == null || typed.isEmpty() || word.isEmpty()) return word;
        for (int i = 0; i < word.length(); i++) {
            if (Character.isUpperCase(word.charAt(i))) return word;
        }
        boolean allCaps = typed.length() >= 2;
        for (int i = 0; i < typed.length() && allCaps; i++) {
            char c = typed.charAt(i);
            if (Character.isLetter(c) && !Character.isUpperCase(c)) allCaps = false;
        }
        if (allCaps) return word.toUpperCase(Locale.ROOT);
        if (Character.isUpperCase(typed.charAt(0))) {
            return word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
        }
        return word;
    }

    /**
     * What the space bar puts in place of {@code typed}, the word before
     * the cursor ({@link SpaceFix#spaceWord}); null to leave it. The bar's
     * middle key shows the same ({@link #spaceFirst}).
     * Worked out now, so a space typed right after the last letter doesn't
     * miss the fix while the bar's list is still on its way.
     */
    private WordSuggest.Suggestion confidentFix(InputConnection ic, String typed) {
        if (typed == null || typed.isEmpty()) return null;
        String language = suggestLanguage();
        WordSuggest data = language == null ? null : WordSuggest.get(this, language);
        LearnedWords learned = LearnedWords.peek(this);
        // Still loading: no fix rather than a fix of one of your own words.
        if (data == null || learned == null) return null;
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        String before = b == null ? "" : b.toString();
        String upTo = before.endsWith(typed) ? before.substring(0, before.length() - typed.length()) : before;
        String[] context = contextWords(upTo);
        boolean nameLike = Character.isUpperCase(typed.codePointAt(0)) && !atSentenceStart(upTo);
        CharSequence a = ic.getTextAfterCursor(64, 0);
        String next = WordSuggest.wordAfter(a == null ? "" : a.toString());
        synchronized (learned) {
            return SpaceFix.spaceWord(data, context[0], context[1], typed, next, keyLayout(),
                    myWords(), BigKeysPrefs.learnTyping(this) ? learned.data(language) : null,
                    learned.hiddenNorms(), nameLike);
        }
    }

    /** A word or a number (with @), for the words before the cursor. */
    private static final java.util.regex.Pattern ANY_WORD =
            java.util.regex.Pattern.compile("[\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*");
    /** The same, or the end of a sentence. */
    private static final java.util.regex.Pattern WORD_OR_END =
            java.util.regex.Pattern.compile("([\\p{L}\\p{N}@][\\p{L}\\p{N}@'\u2019-]*)|([.!?\u2026\\n])");

    /**
     * The two words before the cursor in the same sentence, lower case:
     * {word before, last word}; "^" for the sentence's start ({"", "^"} at
     * the very start, {"^", "word"} after a first word).
     */
    static String[] contextWords(String before) {
        // The sentence starts after its last . ! ? … new line or emoji.
        int from = 0;
        for (int i = before.length(); i > 0; ) {
            int cp = before.codePointBefore(i);
            if (cp == '.' || cp == '!' || cp == '?' || cp == '\u2026' || cp == '\n' || EmojiSpacing.isEmoji(cp)) {
                from = i;
                break;
            }
            i -= Character.charCount(cp);
        }
        java.util.regex.Matcher m = ANY_WORD.matcher(before.substring(from));
        String p1 = "^";
        String p2 = "";
        while (m.find()) {
            p2 = p1;
            p1 = LearnedWords.lower(m.group());
        }
        if ("^".equals(p1)) p2 = "";
        return new String[]{p2, p1};
    }

    /** Words are learned here: a text field that isn't for an address, a password, numbers or incognito. */
    private boolean learningAllowed() {
        if (!BigKeysPrefs.learnTyping(this) || suggestLanguage() == null) return false;
        EditorInfo info = getCurrentInputEditorInfo();
        if (info == null || plainPunctuationField() || isEmailField(info)) return false;
        if (RAW_DICTATION.equals(info.privateImeOptions)) return false;
        return (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) == 0;
    }

    /** The text before the cursor when a word was last learned: each word counts once. */
    private String lastLearned;

    /** A word just finished (a space, a mark, Send, a suggestion): counted, with the words before it. */
    private void learnFinishedWord(InputConnection ic) {
        if (ic == null || !learningAllowed()) return;
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        if (b == null) return;
        String before = b.toString();
        if (before.equals(lastLearned)) return;
        java.util.regex.Matcher m = ANY_WORD.matcher(before);
        String word = null;
        int start = 0;
        while (m.find()) {
            if (m.end() == before.length()) {
                word = m.group();
                start = m.start();
            }
        }
        if (word == null) return;
        lastLearned = before;
        String[] context = contextWords(before.substring(0, start));
        learnOne(context[0], context[1], word);
    }

    /** A dictation's words, after the text that was before it. */
    private void learnText(String before, String text) {
        if (!learningAllowed()) return;
        String[] context = contextWords(before);
        String p2 = context[0];
        String p1 = context[1];
        java.util.regex.Matcher m = WORD_OR_END.matcher(text);
        while (m.find()) {
            if (m.group(2) != null) {
                p2 = "";
                p1 = "^";
                continue;
            }
            learnOne(p2, p1, m.group(1));
            p2 = p1;
            p1 = LearnedWords.lower(m.group(1));
        }
    }

    private void learnOne(String p2, String p1, String word) {
        String language = suggestLanguage();
        LearnedWords learned = LearnedWords.peek(this);
        if (language == null || learned == null) return;
        WordSuggest data = WordSuggest.get(this, language);
        List<String> mine = myWords();
        learned.learn(language, p2, p1, word, "^".equals(p1), w -> {
            if (data != null && data.knows(w)) return true;
            for (String d : mine) if (d.equalsIgnoreCase(w)) return true;
            return false;
        });
        learned.saveSoon(this);
    }

    /** True if the tapped word was shown as fixing a slip (rather than finishing the word). */
    private boolean fixPicked(String word) {
        String n = WordSuggest.norm(word.trim());
        for (WordSuggest.Suggestion s : layoutMode == LAYOUT_VOICE ? speakSuggestions : suggestions) {
            if (WordSuggest.norm(s.word).equals(n) || n.endsWith(WordSuggest.norm(s.word))) return s.fix;
        }
        return false;
    }

    /** A suggestion tapped: it replaces the word being typed, then a space (one Undo step). */
    private void pickSuggestion(String word) {
        if (clipOffer != null && word.equals(clipOffer.label) && layoutMode == LAYOUT_LETTERS) {
            useClipOffer();
            return;
        }
        if (lettersTouched != null && layoutMode == LAYOUT_LETTERS) {
            replaceTouched(word, lettersTouched, Metrics.Layout.LETTERS);
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        stopReading();
        String typed = wordBeforeCursor(ic);
        if (typed == null) return;
        CharSequence after = ic.getTextAfterCursor(1, 0);
        boolean spaceFollows = after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0));
        // The word as typed, picked on the left key over the space bar's word: a new word, offered for My words.
        String[] asTyped = null;
        if (!typed.isEmpty() && word.equals(typed) && fixOnSpaceHere() && suggestionsWanted()) {
            CharSequence b = ic.getTextBeforeCursor(120, 0);
            String before = b == null ? "" : b.toString();
            asTyped = contextWords(before.substring(0, Math.max(0, before.length() - typed.length())));
        }
        spaceFix = null;
        historyBefore(ic, EditHistory.Kind.STEP);
        prepareFixForPick(typed, word);
        if (!typed.isEmpty()) {
            ic.deleteSurroundingText(typed.length(), 0);
        } else {
            // A next word: apart from the word before it.
            CharSequence b = ic.getTextBeforeCursor(1, 0);
            if (b != null && b.length() > 0 && !Character.isWhitespace(b.charAt(0))
                    && "([{\"'«“‘-/".indexOf(b.charAt(0)) < 0) {
                word = " " + word;
            }
        }
        ic.commitText(word, 1);
        // The word is finished: if it fixed a dictated word, the dictionary offer follows.
        fixBeforeType(ic, " ");
        if (!spaceFollows) ic.commitText(" ", 1);
        outcomes.onEdit(Metrics.Edit.SUGGESTION);
        Metrics.recordSuggestion(this, layoutMode == LAYOUT_VOICE ? Metrics.Layout.VOICE : Metrics.Layout.LETTERS,
                typed.isEmpty() ? Metrics.SuggestKind.NEXT : fixPicked(word) ? Metrics.SuggestKind.FIX
                        : Metrics.SuggestKind.COMPLETE);
        historyAfter(ic, EditHistory.Kind.STEP);
        if (asTyped != null) offerWord(typed, asTyped, true);
    }

    /**
     * A fix of dictated text is under way and the typed letters are about
     * to become {@code word}: the fix records the word's letters instead,
     * so the dictionary offer sees the finished word.
     */
    private void prepareFixForPick(String typed, String word) {
        fix.prepareForPick(typed, word, SystemClock.uptimeMillis());
    }

    /** The last word before the cursor, with the spaces around it; or the selection. */
    private void deleteLastWord() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            historyBefore(ic, EditHistory.Kind.HOLD);
            deleteKey(ic);
            historyAfter(ic, EditHistory.Kind.HOLD);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(200, 0);
        if (before == null || before.length() == 0) return;
        java.util.regex.Matcher m = LAST_WORD.matcher(before);
        if (m.find()) {
            historyBefore(ic, EditHistory.Kind.HOLD);
            // A dictated word deleted whole: what's typed next may be its fix.
            fix.startOver(before.subSequence(m.start(), before.length()).toString().replaceAll("\\s+$", ""),
                    SystemClock.uptimeMillis());
            outcomes.onDelete(false, false);
            ic.deleteSurroundingText(before.length() - m.start(), 0);
            historyAfter(ic, EditHistory.Kind.HOLD);
        }
    }

    // --- The keyboard's own Undo / Redo (see EditHistory) --------------------------

    private final EditHistory history = new EditHistory();

    private void historyBefore(InputConnection ic, EditHistory.Kind kind) {
        history.before(EditHistory.of(ic), kind, SystemClock.uptimeMillis());
    }

    private void historyAfter(InputConnection ic, EditHistory.Kind kind) {
        history.after(EditHistory.of(ic), kind, SystemClock.uptimeMillis());
    }

    /**
     * What typing {@code text} is to the history: the first letter of a word
     * starts a step, the next letters and marks join it, and a whole phrase,
     * address or emoji is a step of its own.
     */
    private static EditHistory.Kind typingKind(InputConnection ic, String text) {
        if (text.codePointCount(0, text.length()) > 1) return EditHistory.Kind.STEP;
        int cp = text.isEmpty() ? 0 : text.codePointAt(0);
        if (!Character.isLetterOrDigit(cp)) return EditHistory.Kind.TYPING;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        boolean start = before == null || before.length() == 0 || Character.isWhitespace(before.charAt(0));
        return start ? EditHistory.Kind.WORD : EditHistory.Kind.TYPING;
    }

    private static final java.util.regex.Pattern LAST_WORD =
            java.util.regex.Pattern.compile("\\s*\\S+\\s*$");

    /** Any typing or action stops reading aloud. */
    private void stopReading() {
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
        learnFinishedWord(getCurrentInputConnection());
        finishFixWord(-1);
        rememberEmailAddresses();
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            android.view.inputmethod.EditorInfo editorInfo = getCurrentInputEditorInfo();
            if (editorInfo == null) {
                outcomes.onEdit(Metrics.Edit.KEY);
                historyBefore(ic, EditHistory.Kind.STEP);
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
                historyAfter(ic, EditHistory.Kind.STEP);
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
                historyBefore(ic, EditHistory.Kind.STEP);
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
                ic.sendKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
                historyAfter(ic, EditHistory.Kind.STEP);
            }
        }
    }

    /** The switch-keyboard key, or the language key held: a recording is written first. */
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
     * shows: tapping Speak still works once it does.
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
            Languages.apply(this);
            modelChanged();
        } catch (Throwable t) {
            Log.w(TAG, "warm-up failed", t);
        }
    }

    /**
     * Starts capture with the language on the key and its model (they may
     * have been changed in the app since the keys were last shown).
     */
    private void beginRecording() {
        stopReading();
        finishFixWord(-1);
        // In case it was freed since the keyboard opened (idle for 5 minutes).
        LlmEngine.warmUp(this);
        refreshBigKeys();
        Languages.apply(this);
        modelChanged();
        sendLeadPhrase();
        sendDictionaryHint();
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
        if (bigKeys != null) bigKeys.onHidden();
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
            history.clear();
            fix.clearField();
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
    /** A field that asks for an e-mail address (a mail app's To field, a sign-in form). */
    static boolean isEmailField(EditorInfo info) {
        if (info == null) return false;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS;
    }

    /** In an e-mail field: keeps the complete addresses written there (unless turned off). */
    private void rememberEmailAddresses() {
        if (!isEmailField(getCurrentInputEditorInfo())) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(2000, 0);
        CharSequence after = ic.getTextAfterCursor(2000, 0);
        EmailAddresses.remember(this, (before == null ? "" : before) + " " + (after == null ? "" : after));
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        rememberEmailAddresses();
        super.onFinishInputView(finishingInput);
    }

    private static boolean isTextEditor(EditorInfo info) {
        return info != null && !(info.inputType == android.text.InputType.TYPE_NULL
                && info.initialSelStart < 0 && info.fieldId == 0);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        // Developer mode: what this field asks of keyboards.
        if (!restarting) showFieldInfo(info);
        inputActive = true;
        spaceFix = null;
        lastSpoken = null;
        // The word list loads in the background, ready for the first letter.
        String suggestLanguage = suggestLanguage();
        if (suggestLanguage != null) {
            WordSuggest.get(this, suggestLanguage);
            LearnedWords.preload(this);
        }
        // A language model may have been imported since the keyboard was built.
        updateCleanupKey();
        // Load the language model now, so the clean-up after a dictation
        // doesn't wait for it.
        LlmEngine.warmUp(this);
        // Rebuild the keyboard if the theme preference changed while this
        // (long-lived) keyboard service stayed alive, so it matches the app
        // setting.
        // Also when the keyboard's settings changed.
        // Big keys also follow the language on the key, which may have been
        // changed in the app.
        if (inputView != null
                && (ThemePrefs.isNight(ThemePrefs.wrapForNight(this, ThemePrefs.getMode(this))) != viewIsNight
                        || BigKeysPrefs.stamp(this) != bigKeysStamp
                        || Languages.stamp(this) != languagesStamp
                        || (bigKeys != null && !Languages.current(this).equals(bigKeysLanguage)))) {
            rebuildInputView();
        }
        // Languages may have been added or removed in the app.
        if (!isRecording) refreshBigKeys();
        // Another field, or the same one again: is its text already clean?
        if (mainHandler != null) {
            mainHandler.removeCallbacks(checkAlreadyClean);
            mainHandler.post(checkAlreadyClean);
        }
        // An e-mail address field: addresses, @ . .com and the endings strip.
        if (bigKeys != null) bigKeys.setEmailMode(isEmailField(info));
        // A phone number field: + in the number pad's comma place.
        if (bigKeys != null) bigKeys.setPhoneMode(info != null
                && (info.inputType & EditorInfo.TYPE_MASK_CLASS) == EditorInfo.TYPE_CLASS_PHONE);
        // Number and phone fields start on the number pad; fields that ask
        // for letters (the dictionary's), search and filter boxes (an app
        // list, a contact list), web addresses and passwords on letters;
        // others on voice.
        if (!restarting && !isRecording) {
            int inputClass = info == null ? 0 : info.inputType & EditorInfo.TYPE_MASK_CLASS;
            int layout = inputClass == EditorInfo.TYPE_CLASS_NUMBER
                    || inputClass == EditorInfo.TYPE_CLASS_PHONE ? LAYOUT_NUMBERS
                    : opensOnLetters(info) ? LAYOUT_LETTERS
                    : !BigKeysPrefs.startOnSpeak(this) ? LAYOUT_LETTERS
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
        }
    }

    /**
     * Puts your next language on the language key, and with it its model.
     * Allowed until the recording stops: the language on the key then
     * transcribes it.
     */
    private void switchLanguage() {
        Languages.rotate(this);
        try {
            modelChanged();
            sendLeadPhrase();
            sendDictionaryHint();
        } catch (Throwable t) {
            Log.e(TAG, "modelChanged failed", t);
        }
        refreshBigKeys();
        // Big keys speak the key's language: redraw them in it.
        // (Posted: the key that was tapped belongs to the view being replaced.)
        if (bigKeys != null && !Languages.current(this).equals(bigKeysLanguage)) {
            mainHandler.post(() -> {
                if (bigKeys != null && !Languages.current(this).equals(bigKeysLanguage)) rebuildInputView();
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
     * "● 0:07" in the status while recording; for a voice edit, "● 0:07 · Say
     * how to change the text…".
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

;

;

;

;

;

    /** What the full stop's long press offers. */
    static final String[] PUNCTUATION = {"!", "?", ";", ":", "…", "'", "\"", "-"};
    /** Marks of the hold strip that get a space after them, like the full stop. */
    static final String SPACED_MARKS = "!?;:…";

    /** What a vowel's (or c's) long press offers on the letters layout (French, Dutch, German…). */
    static final java.util.Map<String, String[]> ACCENTS = new java.util.HashMap<>();
    static {
        ACCENTS.put("a", new String[] {"à", "â", "ä", "á", "æ"});
        ACCENTS.put("e", new String[] {"é", "è", "ê", "ë"});
        ACCENTS.put("i", new String[] {"î", "ï", "í", "ì"});
        ACCENTS.put("o", new String[] {"ô", "ö", "ó", "ò", "œ"});
        ACCENTS.put("u", new String[] {"ù", "û", "ü", "ú"});
        ACCENTS.put("c", new String[] {"ç"});
        ACCENTS.put("n", new String[] {"ñ"});
        ACCENTS.put("s", new String[] {"ß"});
    }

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
     * Shows a layout: the Speak screen, letters, numbers, symbols or emoji.
     * Recording always shows the Speak screen: its stop key must stay
     * reachable.
     */
    private void showLayout(int mode) {
        if (bigKeys == null) return;
        if (isRecording) mode = LAYOUT_VOICE;
        dismissPunctuation();
        layoutMode = mode;
        bigKeys.show(mode);
        scheduleSuggestions();
    }

    /** Emoji: a scrolling grid, with a row of keys below it. */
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
        endWordForMark();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (plainPunctuationField() || new java.io.File(getFilesDir(), FULL_STOP_SPACE_OFF).exists()) {
            commitKey(mark);
            return;
        }
        outcomes.onEdit(Metrics.Edit.KEY);
        historyBefore(ic, EditHistory.Kind.TYPING);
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
        historyAfter(ic, EditHistory.Kind.TYPING);
    }

    /** True for fields where a full stop is part of the text: web addresses, e-mail, passwords. */
    /**
     * The letters' shift turns on by itself: in a text field that takes
     * capitals (not an address, a password or one asking for none), with
     * the cursor at the start of the text, after . ! ? … or on a new line.
     */
    private boolean autoCapital() {
        if (!capitalsField()) return false;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return false;
        // With a selection, the text before it: a word selected right after a
        // full stop is typed over with a capital.
        CharSequence before = ic.getTextBeforeCursor(200, 0);
        return atSentenceStart(before == null ? "" : before.toString());
    }

    /**
     * A field that takes a capital at a sentence's start: not an address, a
     * password, a filter, or a search box that doesn't ask for capitals.
     */
    private boolean capitalsField() {
        EditorInfo info = getCurrentInputEditorInfo();
        if (info == null || plainPunctuationField()) return false;
        int variation = info.inputType & EditorInfo.TYPE_MASK_VARIATION;
        if (variation == EditorInfo.TYPE_TEXT_VARIATION_FILTER) return false;
        // A search box ("whatsapp", "mar") only if it asks for capitals itself.
        return !isSearchField(info) || (info.inputType & EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES) != 0;
    }

    /** Fields better typed than spoken: a few letters to search or filter, an address, a password. */
    static boolean opensOnLetters(EditorInfo info) {
        if (info == null) return false;
        if (OPEN_ON_LETTERS.equals(info.privateImeOptions)) return true;
        int type = info.inputType;
        if ((type & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return false;
        int variation = type & EditorInfo.TYPE_MASK_VARIATION;
        return variation == EditorInfo.TYPE_TEXT_VARIATION_FILTER
                || variation == EditorInfo.TYPE_TEXT_VARIATION_URI
                || variation == EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || isSearchField(info);
    }

    /** A search box: the Search action on the enter key. */
    private static boolean isSearchField(EditorInfo info) {
        return (info.imeOptions & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH;
    }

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
     * An emoji (a favourite key, the emoji layout), spaced like a full stop
     * ({@link EmojiSpacing}): apart from the word before, a space after (so
     * the next word starts with a capital), and side by side with the emoji
     * before it. Web address, e-mail and password fields get it bare.
     */
    private void typeEmoji(String emoji) {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (plainPunctuationField()) {
            commitKey(emoji);
            return;
        }
        spaceFix = null;
        CharSequence b = ic.getTextBeforeCursor(32, 0);
        CharSequence a = ic.getTextAfterCursor(1, 0);
        boolean spaceAfter = !new java.io.File(getFilesDir(), FULL_STOP_SPACE_OFF).exists();
        EmojiSpacing.Edit edit = EmojiSpacing.place(b == null ? "" : b.toString(), a == null ? "" : a.toString(),
                emoji, spaceAfter);
        historyBefore(ic, EditHistory.Kind.STEP);
        // The word before is finished: learned, and maybe offered for the dictionary.
        fixBeforeType(ic, emoji);
        ic.beginBatchEdit();
        if (edit.delete > 0) ic.deleteSurroundingText(edit.delete, 0);
        ic.commitText(edit.text, 1);
        ic.endBatchEdit();
        outcomes.onEdit(Metrics.Edit.KEY);
        historyAfter(ic, EditHistory.Kind.STEP);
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
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        commitKey(text, typingKind(ic, text));
    }

    /** As above, as this kind of step for Undo. */
    private void commitKey(String text, EditHistory.Kind kind) {
        stopReading();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        spaceFix = null;
        if (" ".equals(text) && fixOnSpaceHere() && suggestionsWanted()) {
            String typed = wordBeforeCursor(ic);
            WordSuggest.Suggestion slip = confidentFix(ic, typed);
            if (slip != null) {
                // The slip and its fix are one step for Undo; Delete right after puts it back.
                String fixed = caseLike(slip.word, typed);
                historyBefore(ic, EditHistory.Kind.STEP);
                prepareFixForPick(typed, fixed);
                ic.deleteSurroundingText(typed.length(), 0);
                ic.commitText(fixed, 1);
                fixBeforeType(ic, text);
                outcomes.onEdit(Metrics.Edit.KEY);
                ic.commitText(text, 1);
                historyAfter(ic, EditHistory.Kind.STEP);
                spaceFix = new String[]{typed, fixed};
                return;
            }
        }
        historyBefore(ic, kind);
        fixBeforeType(ic, text);
        outcomes.onEdit(Metrics.Edit.KEY);
        ic.commitText(text, 1);
        historyAfter(ic, kind);
    }

    // --- Big keys ---------------------------------------------------------------

    /** The keys (Big keys, the only keyboard), as tall as the height setting. */
    private void setUpBigKeys(LinearLayout root, Context night) {
        bigKeys = null;
        bigKeysLocale = null;
        bigKeysStamp = BigKeysPrefs.stamp(this);
        languagesStamp = Languages.stamp(this);
        // Their words are in the language on the language key.
        bigKeysLanguage = Languages.current(this);
        bigKeysLocale = BigKeysPrefs.locale(bigKeysLanguage);
        Context keys = themed(BigKeysPrefs.localized(night, bigKeysLocale));
        float dp = getResources().getDisplayMetrics().density;
        int pad = Math.round(6 * dp);
        root.setPadding(pad, pad, pad, pad);
        int screen = getResources().getDisplayMetrics().heightPixels;
        float share = BigKeysPrefs.heightPercent(this) / 100f;
        int height = Math.round(Math.max(screen * share - 2 * pad, 220 * dp));
        bigKeys = new BigKeysView(keys, new BigKeysHost(), bigKeysLanguage, height);
        bigKeys.setEnterLabel(bigEnterLabel(getCurrentInputEditorInfo()));
        root.addView(bigKeys);
        // Auto Fix A/B (debug mode) shows over the Speak screen.
        abPanel = new AbPanel(bigKeys.abPanelView(), bigKeys.abPanelContent(), true, abListener);
    }

    /** What the Big keys show: the Speak and Edit keys' states, the language key. */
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
        bigKeys.setSpeakEnabled(speakEnabled);
        boolean editBusy = voiceEditRunning || dictationBusy() || (isRecording && !voiceEditPending);
        bigKeys.setEditKey(LlmStore.hasModel(this), isRecording && voiceEditPending, !editBusy);
        bigKeys.setFixKey(LlmStore.hasModel(this), cleanupRunning,
                !(isRecording || cleanupRunning || dictationBusy() || alreadyClean));
        bigKeys.setLanguageKey(languageKeyOffered(), Languages.label(Languages.current(this)),
                Languages.name(Languages.current(this)), modelSwitchEnabled);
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
        endWordForMark();
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        outcomes.onEdit(Metrics.Edit.KEY);
        historyBefore(ic, EditHistory.Kind.TYPING);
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
        historyAfter(ic, EditHistory.Kind.TYPING);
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
        public boolean autoCapital() {
            return RustInputMethodService.this.autoCapital();
        }

        @Override
        public void pickSuggestion(String word) {
            RustInputMethodService.this.pickSuggestion(word);
        }

        @Override
        public void pickSpeakSuggestion(String word) {
            RustInputMethodService.this.pickSpeakSuggestion(word);
        }

        @Override
        public void hideSuggestion(String word) {
            if (clipOffer != null && word.equals(clipOffer.label)) {
                // Said no to the copied code: it goes away.
                dismissClip(clipOffer);
                return;
            }
            LearnedWords learned = LearnedWords.get(RustInputMethodService.this);
            learned.hide(word);
            learned.saveSoon(RustInputMethodService.this);
            scheduleSuggestions();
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
        public void pasteOffer() {
            useClipOffer();
        }

        @Override
        public void pasteClipEmail() {
            useClipEmail();
        }

        @Override
        public void insertClip(String text) {
            InputConnection ic = getCurrentInputConnection();
            if (ic == null) return;
            outcomes.onEdit(Metrics.Edit.PASTE);
            historyBefore(ic, EditHistory.Kind.STEP);
            sealUndoStep(ic);
            ic.commitText(text, 1);
            sealUndoStep(ic);
            historyAfter(ic, EditHistory.Kind.STEP);
        }

        @Override
        public void punctuation(String mark) {
            typeBigMark(mark);
        }

        @Override
        public void speakKey() {
            onSpeakKey();
        }

        @Override
        public void voiceEditKey() {
            onVoiceEditKey();
        }

        @Override
        public void switchLanguage() {
            RustInputMethodService.this.switchLanguage();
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
        public void replaceBefore(int count, String text) {
            InputConnection ic = getCurrentInputConnection();
            if (ic == null) return;
            historyBefore(ic, EditHistory.Kind.STEP);
            ic.beginBatchEdit();
            if (count > 0) ic.deleteSurroundingText(count, 0);
            ic.commitText(text, 1);
            ic.endBatchEdit();
            outcomes.onEdit(Metrics.Edit.KEY);
            historyAfter(ic, EditHistory.Kind.STEP);
        }

        @Override
        public void openEmailSettings() {
            try {
                startActivity(new android.content.Intent(RustInputMethodService.this, BigKeysActivity.class)
                        .putExtra(BigKeysActivity.EXTRA_EMAIL, true)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP));
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not open the e-mail settings", e);
            }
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
        public void typeEmoji(String emoji) {
            RustInputMethodService.this.typeEmoji(emoji);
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
            android.content.ClipData clip = cm.getPrimaryClip();
            if (ClipboardHistory.add(this, clip)) {
                if (bigKeys != null) bigKeys.clipboardChanged();
            }
            readClipOffers(clip);
        } catch (RuntimeException e) {
            // Clipboard access denied (not the active keyboard) or a bad clip.
            Log.w(TAG, "Could not read the clipboard", e);
        }
    }

    // --- A freshly copied code or address, one tap away (ClipOffer) -------------

    /** A code (or sensitive clip) for the letters' main suggestion and the number pad's paste key. */
    private ClipOffer clipOffer;
    /** An e-mail address for e-mail fields. */
    private ClipOffer clipEmail;
    /** The clip last used (or dismissed): not offered again. Kept in memory only. */
    private String clipUsedId;
    private final Runnable clipExpired = () -> {
        clipOffer = expired(clipOffer);
        clipEmail = expired(clipEmail);
        showClipOffers();
    };

    private static ClipOffer expired(ClipOffer o) {
        return o != null && System.currentTimeMillis() >= o.until ? null : o;
    }

    /** What the clip offers, if it was copied in the last five minutes (its time is the system's). */
    private void readClipOffers(android.content.ClipData clip) {
        clipOffer = null;
        clipEmail = null;
        if (clip != null && clip.getItemCount() > 0) {
            android.content.ClipDescription d = clip.getDescription();
            CharSequence raw = clip.getItemAt(0).coerceToText(this);
            String text = raw == null ? null : raw.toString();
            boolean sensitive = ClipboardHistory.isSensitive(d);
            long copiedAt = d == null ? 0 : d.getTimestamp();
            long now = System.currentTimeMillis();
            clipOffer = ClipOffer.of(text, sensitive, copiedAt, now, clipUsedId);
            clipEmail = ClipOffer.email(text, sensitive, copiedAt, now, clipUsedId);
        }
        showClipOffers();
    }

    /** The offers on the keys: e-mail fields the address, other fields the code. */
    private void showClipOffers() {
        if (mainHandler != null) {
            mainHandler.removeCallbacks(clipExpired);
            long until = Math.min(clipOffer == null ? Long.MAX_VALUE : clipOffer.until,
                    clipEmail == null ? Long.MAX_VALUE : clipEmail.until);
            if (until != Long.MAX_VALUE) {
                mainHandler.postDelayed(clipExpired, Math.max(0, until - System.currentTimeMillis()) + 50);
            }
        }
        if (bigKeys == null) return;
        boolean emailField = isEmailField(getCurrentInputEditorInfo());
        bigKeys.setPasteOffer(!emailField && clipOffer != null ? clipOffer.label : null);
        ClipOffer e = emailField ? clipEmail : null;
        bigKeys.setClipEmail(e == null ? null : e.text, e == null ? null : e.label);
        scheduleSuggestions();
    }

    /** The offered code goes in at the cursor (no space after it); then it isn't offered again. */
    private void useClipOffer() {
        ClipOffer o = clipOffer;
        InputConnection ic = getCurrentInputConnection();
        if (o == null || ic == null) return;
        stopReading();
        spaceFix = null;
        historyBefore(ic, EditHistory.Kind.STEP);
        ic.commitText(o.text, 1);
        historyAfter(ic, EditHistory.Kind.STEP);
        outcomes.onEdit(Metrics.Edit.PASTE);
        dismissClip(o);
    }

    /** The offered address goes in, in place of an address being typed before the cursor. */
    private void useClipEmail() {
        ClipOffer o = clipEmail;
        InputConnection ic = getCurrentInputConnection();
        if (o == null || ic == null) return;
        stopReading();
        CharSequence b = ic.getTextBeforeCursor(120, 0);
        String before = b == null ? "" : b.toString();
        int start = Math.max(before.lastIndexOf(','), before.lastIndexOf(';'));
        for (int i = before.length() - 1; i > start; i--) {
            if (Character.isWhitespace(before.charAt(i))) {
                start = i;
                break;
            }
        }
        int typed = before.length() - start - 1;
        historyBefore(ic, EditHistory.Kind.STEP);
        ic.beginBatchEdit();
        if (typed > 0) ic.deleteSurroundingText(typed, 0);
        ic.commitText(o.text, 1);
        ic.endBatchEdit();
        historyAfter(ic, EditHistory.Kind.STEP);
        outcomes.onEdit(Metrics.Edit.PASTE);
        dismissClip(o);
        if (bigKeys != null) bigKeys.refreshEmail();
    }

    /** Used or said no to: this clip isn't offered again. */
    private void dismissClip(ClipOffer o) {
        clipUsedId = o.id;
        if (clipOffer != null && clipOffer.id.equals(o.id)) clipOffer = null;
        if (clipEmail != null && clipEmail.id.equals(o.id)) clipEmail = null;
        showClipOffers();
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
        historyBefore(ic, EditHistory.Kind.STEP);
        sealUndoStep(ic);
        if (ic.performContextMenuAction(android.R.id.paste)) {
            sealUndoStep(ic);
            historyAfter(ic, EditHistory.Kind.STEP);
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
                    historyAfter(ic, EditHistory.Kind.STEP);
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
        // The keyboard's own steps first; the app's undo once the text was changed some other way.
        EditHistory.Field field = EditHistory.of(ic);
        if (redo ? history.redo(field) : history.undo(field)) {
            fixReset();
            return;
        }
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
    }

    // Native methods
    private native void initNative(RustInputMethodService service);
    private native void cleanupNative(RustInputMethodService self);
    private native void startRecording();
    private native void stopRecording();
    private native void cancelRecording();
    /** The language on the key (and maybe its model) changed: load its model now. */
    private native void modelChanged();

    /** The lead phrase for short dictations ({@link LeadPhrase}); null samples: none. */
    private native void setLeadPhrase(float[] samples, String text);

    /** The dictionary hint for models that take one; held in memory only. */
    private native void setDictionaryHint(String[] words);

    /**
     * Hands the engine your words for the language on the key
     * ({@link Dictionary#hintWords}): models that take a prompt (Whisper…)
     * lean towards them. In memory only: the dictionary stays encrypted.
     */
    private void sendDictionaryHint() {
        try {
            List<String> words = Dictionary.hintWords(Dictionary.load(this), Languages.current(this));
            setDictionaryHint(words.toArray(new String[0]));
        } catch (Throwable t) {
            Log.w(TAG, "setDictionaryHint failed", t);
        }
    }

    /** Hands the engine the lead phrase of the language on the key (none if off or it has none). */
    private void sendLeadPhrase() {
        String language = Languages.current(this);
        float[] samples = Languages.leadPhrase(this) ? LeadPhrase.samples(this, language) : null;
        try {
            setLeadPhrase(samples, samples == null ? null : LeadPhrase.TEXTS.get(language));
        } catch (Throwable t) {
            Log.w(TAG, "setLeadPhrase failed", t);
        }
    }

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

        // Speak is off only while busy. After an error it stays usable:
        // most errors are transient (no audio, storage was full while
        // extracting the model, mic busy), and the next attempt retries.
        // Never while recording: the key is how the user stops, and a
        // model still loading in the background must not block that.
        speakEnabled = isRecording || !(isTranscribing || isWaiting);
        // The model can be switched until the recording stops; once the
        // audio is being transcribed, the choice is final.
        modelSwitchEnabled = isRecording || !(isTranscribing || isWaiting);
        refreshBigKeys();
    }

    // Called from Rust
    public void onTextTranscribed(String transcribed) {
        mainHandler.post(() -> handleTranscribed(transcribed));
    }

    /** A recording's text (A's alone, without transcription A/B): it goes in, as a dictation or an edit. */
    private void handleTranscribed(String transcribed) {
        {
            dictationInFlight = false;
            EditorInfo editor = getCurrentInputEditorInfo();
            // An e-mail field's dictation becomes an address: no dictionary, no Auto Fix.
            boolean raw = editor != null && RAW_DICTATION.equals(editor.privateImeOptions)
                    || isEmailField(editor);
            // The language on the key transcribed it (it can't change while transcribing).
            String language = Languages.current(this);
            String heard = voiceEditPending || raw || pendingSwitchBack ? null : otherLanguage(transcribed);
            if (heard != null) {
                askOtherLanguage(transcribed, heard, language);
                return;
            }
            takeDictation(transcribed, raw, language, null);
        }
    }

    // --- Transcription A/B (developer mode) -------------------------------------------

    /** One dictation through A and B: their texts as they arrive, and what the results count. */
    private static final class TabRun {
        /** As transcribed, and as shown (the dictionary applied), null when there's none. */
        final String[] raw = new String[2];
        final String[] shown = new String[2];
        final double[] secs = {Double.NaN, Double.NaN};
        final boolean[] done = new boolean[2];
        String language;
        /** The two models' names in the results ({@link ModelMatrix}). */
        String aId, bId;
        double recSecs = Double.NaN;
        boolean same;
    }

    // Called from Rust: with transcription A/B on, each side's text (0 = A,
    // 1 = B) and its time without loading (NaN: none).
    public void onAbTranscribed(int which, String text, float secs) {
        mainHandler.post(() -> {
            if (which == 0) {
                EditorInfo editor = getCurrentInputEditorInfo();
                boolean raw = editor != null && RAW_DICTATION.equals(editor.privateImeOptions)
                        || isEmailField(editor);
                if (voiceEditPending || raw || pendingSwitchBack || abPanel == null || bigKeys == null
                        || !windowVisible || !inputActive) {
                    // Nothing to compare here: as without the test.
                    tabIgnoreB = true;
                    handleTranscribed(text);
                    return;
                }
                tabIgnoreB = false;
                dictationInFlight = false;
                startTab(text, secs);
            } else if (tabIgnoreB) {
                tabIgnoreB = false;
            } else if (currentTab != null) {
                tabSide(currentTab, 1, text, secs);
            }
        });
    }

    /** A's text arrived: the panel opens with it, B's card counting up. */
    private void startTab(String text, float secs) {
        if (currentAb != null) closeAb();
        TabRun run = new TabRun();
        run.language = Languages.current(this);
        run.aId = Metrics.speechModel(this);
        run.bId = TranscriptionAb.bId(TranscriptionAb.b(this), run.aId);
        if (recordingStoppedAt > recordingStartedAt) run.recSecs = (recordingStoppedAt - recordingStartedAt) / 1000.0;
        currentTab = run;
        releaseAudioFocus();
        updateRecordButtonUI(false);
        if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
        updateUiState();
        abPanel.use(true, TranscriptionAb.display(run.aId), TranscriptionAb.display(run.bId));
        abPanel.show();
        tabSide(run, 0, text, secs);
    }

    /** One side's text: shown as it would go in; the same text twice shows as one card. */
    private void tabSide(TabRun run, int i, String text, float secs) {
        run.raw[i] = text;
        run.shown[i] = tabShown(text, run.language);
        run.secs[i] = Float.isNaN(secs) ? Double.NaN : secs;
        run.done[i] = true;
        abPanel.setResult(i == 1, run.shown[i], run.secs[i], false);
        if (!run.done[0] || !run.done[1]) return;
        if (run.shown[0] == null && run.shown[1] == null) {
            // Nothing heard by either: as an empty dictation.
            currentTab = null;
            abPanel.hide();
            takeDictation("", false, run.language, null);
            return;
        }
        if (run.shown[0] != null && run.shown[0].equals(run.shown[1])) {
            run.same = true;
            abPanel.showSame(run.secs[0], run.secs[1]);
        }
    }

    /** A text as the card shows it: the dictionary applied, and the final full stop as a dictation gets it. */
    private String tabShown(String text, String language) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = Dictionary.apply(this, text, language).text;
        if (!new java.io.File(getFilesDir(), FINAL_FULL_STOP).exists()) t = dropFinalFullStop(t);
        t = t.trim();
        return t.isEmpty() ? null : t;
    }

    /** The results' event: the two models, their times, what went in; never the texts. */
    private void recordTab(TabRun run, Metrics.Pick pick) {
        Metrics.Event e = new Metrics.Event(Metrics.Type.AB_TRANSCRIBE)
                .put("a_model", run.aId).put("b_model", run.bId).put("picked", pick);
        if (!Double.isNaN(run.recSecs)) e.put("rec_s", run.recSecs);
        if (!Double.isNaN(run.secs[0])) e.put("a_s", run.secs[0]);
        if (!Double.isNaN(run.secs[1])) e.put("b_s", run.secs[1]);
        Metrics.record(this, e);
    }

    /** A card was tapped: its text goes in as a dictation (Auto Fix, if on, on it only). */
    private void pickTab(boolean b) {
        TabRun run = currentTab;
        if (run == null) return;
        currentTab = null;
        String text = run.raw[run.same ? 0 : b ? 1 : 0];
        recordTab(run, run.same ? Metrics.Pick.SAME : b ? Metrics.Pick.B : Metrics.Pick.A);
        abPanel.showApplied(b, run.same);
        takeDictation(text, false, run.language, null);
    }

    /** Closed without a pick: nothing goes in. */
    private void closeTab() {
        TabRun run = currentTab;
        if (run == null) return;
        currentTab = null;
        recordTab(run, Metrics.Pick.NEITHER);
    }

    /**
     * The language a dictation came out in when it is surely none of yours
     * ("Only my languages", see {@link LanguageCheck}), else null. Only
     * while the keyboard shows (the question needs it).
     */
    private String otherLanguage(String text) {
        if (text == null || fixStrip == null || bigKeys == null || !inputActive || !windowVisible) return null;
        if (!Languages.onlyMine(this)) return null;
        return LanguageCheck.foreign(text, Languages.chosen(this), language -> CommonWords.clues(this, language));
    }

    /**
     * Asks before typing a dictation in another language than yours: type it
     * anyway, or drop it and speak again. Something else taking the strip
     * (typing, another dictation, the keyboard closing) drops it too.
     */
    private void askOtherLanguage(String text, String heard, String language) {
        Metrics.Event event = dictationEvent(Metrics.Result.INSERTED, true).put("other_language", true);
        // The recording is over: the keys go back to waiting, as after a dictation.
        releaseAudioFocus();
        updateRecordButtonUI(false);
        if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
        updateUiState();
        Context keys = bigKeys.getContext();
        Locale in = keys.getResources().getConfiguration().getLocales().get(0);
        String quote = text.trim().length() > 90 ? text.trim().substring(0, 88) + "\u2026" : text.trim();
        String title = LanguageCheck.UNKNOWN.equals(heard)
                ? keys.getString(R.string.language_check_heard_unknown)
                : keys.getString(R.string.language_check_heard, Languages.nameInSentence(heard, in));
        android.text.SpannableStringBuilder message = new android.text.SpannableStringBuilder(title);
        message.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, title.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        message.append('\n').append(keys.getString(R.string.language_check_quote, quote));
        fixStrip.ask(message, keys.getString(R.string.language_check_keep),
                keys.getString(R.string.language_check_again),
                () -> takeDictation(text, false, language, event),
                () -> {
                    Metrics.record(this, dictationEvent(Metrics.Result.OTHER_LANGUAGE, true)
                            .put("chars", 0).put("words", 0));
                    onSpeakKey();
                });
    }

    /**
     * A dictation goes in: the dictionary for its language, then Auto Fix if
     * on. {@code event}: its metrics event when it was made earlier (it was
     * held back by a question), else null.
     */
    private void takeDictation(String transcribed, boolean raw, String language, Metrics.Event event) {
        Dictionary.Fixed fixed = raw ? new Dictionary.Fixed(transcribed, 0)
                : Dictionary.apply(this, transcribed, language);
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
        dictationEvent = (event != null ? event : dictationEvent(Metrics.Result.INSERTED, true))
                .put("auto_fix", LlmStore.isCleanupEnabled(this) && !raw)
                .put("dict_fixes", fixed.fixes);
        if (LlmStore.isCleanupEnabled(this) && !raw) {
            // Let the language model clean the text up first; on failure
            // or timeout it comes back unchanged.
            if (statusView != null) statusView.setText(R.string.voice_cleaning);
            dictationCleaning = true;
            updateCleanupKey();
            LlmEngine.cleanUpDictation(this, text, this::deliverDictation);
        } else {
            deliverDictation(text);
        }
    }

    // --- Clean-up key ---------------------------------------------------------

    /** Longest text the clean-up key sends to the language model at once. */
    private static final int CLEANUP_MAX_CHARS = 6000;

    /**
     * The Fix and Edit keys follow the state (recording, busy, a text already
     * cleaned up): see {@link #refreshBigKeys}.
     */
    private void updateCleanupKey() {
        refreshBigKeys();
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
                    || LlmEngine.echoesInstructions(LlmEngine.autoFixInstructions(this, original), original, cleaned)) {
                Metrics.record(this, fix.put("result", error != null
                        ? Metrics.Result.FAILED : Metrics.Result.REJECTED));
                if (statusView != null) statusView.setText(R.string.ime_cleanup_failed);
                return;
            }
            fix.put("out_chars", cleaned.trim().length());
            String fixed = fitSentence(before,
                    dropFullStop ? dropFinalFullStop(cleaned).trim() : cleaned.trim(),
                    capitalsField(), this::capitalizedDictionaryWords);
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
        if (currentTab != null) closeTab();
        currentAb = run;
        abPanel.use(false, null, null);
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
                    : fitSentence(run.before,
                            run.dropFullStop ? dropFinalFullStop(answer).trim() : answer.trim(),
                            capitalsField(), this::capitalizedDictionaryWords);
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
        // The cursor moved without a key (a tap elsewhere): the next letters are another word.
        if (fix.quiet(SystemClock.uptimeMillis())) fix.moved();
        if (fixPending()) {
            if (fix.quiet(SystemClock.uptimeMillis())) {
                // The cursor moved without a key (a tap elsewhere): the fixed word is finished.
                finishFixWord(oldSelStart);
            } else if (newSelStart == 0 && newSelEnd == 0 && fieldEmpty()) {
                // The app sent the text with its own button and emptied the field.
                finishFixWord(oldSelStart);
            } else if (newSelStart == newSelEnd) {
                // The fix's own edit: keep the text as it now is.
                InputConnection snapIc = getCurrentInputConnection();
                if (snapIc != null) fix.snapshot(TextField.of(snapIc));
            }
        }
        // The address being written: its check and endings.
        if (bigKeys != null && isEmailField(getCurrentInputEditorInfo())) bigKeys.refreshEmail();
        // A new sentence (or an emptied field): a capital comes next.
        if (bigKeys != null) bigKeys.refreshAutoCapital();
        // The word being typed changed: new suggestions over the letters.
        scheduleSuggestions();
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
                return;
            }
            edit.put("out_chars", edited.trim().length());
            // Like Auto Fix: no final full stop unless asked for, and a
            // selection that continues a sentence keeps its lower-case start.
            String fixed = fitSentence(before,
                    dropFullStop ? dropFinalFullStop(edited).trim() : edited.trim(),
                    capitalsField(), this::capitalizedDictionaryWords);
            InputConnection now = getCurrentInputConnection();
            if (now == null || !replaceIfUnchanged(now, selection, original, fixed)) {
                Metrics.record(this, edit.put("result", Metrics.Result.CHANGED));
                if (statusView != null) statusView.setText(R.string.ime_cleanup_changed);
                return;
            }
            outcomes.onEdit(Metrics.Edit.VOICE_EDIT);
            if (fixed.equals(original.trim())) edit.put("result", Metrics.Result.UNCHANGED);
            // Followed until sent or left: was the first voice edit enough?
            outcomes.start(edit);
            if (statusView != null) statusView.setText(R.string.ime_tap_to_record);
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
            historyBefore(ic, EditHistory.Kind.STEP);
            sealUndoStep(ic);
            boolean ok = ic.commitText(cleaned, 1);
            sealUndoStep(ic);
            historyAfter(ic, EditHistory.Kind.STEP);
            return ok;
        }
        android.view.inputmethod.ExtractedText et = ic.getExtractedText(
                new android.view.inputmethod.ExtractedTextRequest(), 0);
        if (et == null || et.text == null || !original.contentEquals(et.text)) return false;
        historyBefore(ic, EditHistory.Kind.STEP);
        sealUndoStep(ic);
        ic.beginBatchEdit();
        ic.setSelection(0, et.text.length());
        boolean ok = ic.commitText(cleaned, 1);
        ic.endBatchEdit();
        sealUndoStep(ic);
        historyAfter(ic, EditHistory.Kind.STEP);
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
        if (isEmailField(editor)) {
            // "jean point dupont arobase gmail point com" → jean.dupont@gmail.com,
            // with no space after it; after a comma or semicolon (another
            // recipient), one space.
            committed = EmailAddresses.fromSpeech(committed);
            if (last == ',' || last == ';') committed = " " + committed;
        } else if (editor != null && RAW_DICTATION.equals(editor.privateImeOptions)) {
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
            // ("Hello world" + "How are you" = "Hello world how are you"), one
            // that starts a sentence with a capital ("Hello. " + "and then"
            // = "Hello. And then").
            CharSequence tail = ic.getTextBeforeCursor(100, 0);
            committed = fitSentence(tail == null ? "" : tail.toString(), committed,
                    capitalsField(), this::capitalizedDictionaryWords);
            if (last != 0 && !Character.isWhitespace(last)) {
                // Keep the dictation apart from a word right before the cursor
                // ("hello wor" + "Weather" must not become "hello worWeather").
                committed = " " + committed;
            }
        }
        CharSequence learnBefore = ic.getTextBeforeCursor(120, 0);
        historyBefore(ic, EditHistory.Kind.STEP);
        sealUndoStep(ic);
        ic.commitText(committed, 1);
        sealUndoStep(ic);
        historyAfter(ic, EditHistory.Kind.STEP);
        if (editor == null || !RAW_DICTATION.equals(editor.privateImeOptions) && !isEmailField(editor)) {
            noteDictation(committed);
            // Dictated words are your words too: counted for the suggestions.
            learnText(learnBefore == null ? "" : learnBefore.toString(), committed);
            rememberSpoken(ic);
        }
        return committed.length();
    }

    /**
     * Text going in after {@code before}: at a sentence's start (after . ! ?
     * … an emoji, a new line, or at the start) with a capital if the field
     * takes them ({@code capitals}), unless its first word has a capital
     * inside already (iPhone, eBay); otherwise as {@link #continueSentence}.
     */
    static String fitSentence(String before, String text, boolean capitals,
                              java.util.function.Supplier<java.util.Set<String>> keep) {
        if (!atSentenceStart(before)) return continueSentence(before, text, keep);
        if (!capitals) return text;
        int start = 0;
        while (start < text.length() && !Character.isLetter(text.codePointAt(start))) {
            start += Character.charCount(text.codePointAt(start));
        }
        if (start >= text.length()) return text;
        int stop = start + Character.charCount(text.codePointAt(start));
        while (stop < text.length() && Character.isLetter(text.codePointAt(stop))) {
            if (Character.isUpperCase(text.codePointAt(stop))) return text;
            stop += Character.charCount(text.codePointAt(stop));
        }
        return capitalizeFirst(text);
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
        if (EmojiSpacing.endsWithEmoji(trimmed)) return dictation;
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
        commitKey(spaced ? text : " " + text, EditHistory.Kind.STEP);
    }

    /**
     * True if text typed after {@code before} starts a sentence: nothing
     * before it, a new line, or . ! ? … (closing quotes and brackets aside).
     */
    static boolean atSentenceStart(String before) {
        String trimmed = before.replaceAll("\\s+$", "");
        if (trimmed.isEmpty() || before.substring(trimmed.length()).indexOf('\n') >= 0) return true;
        // An emoji ends a sentence, like a full stop.
        if (EmojiSpacing.endsWithEmoji(trimmed)) return true;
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
