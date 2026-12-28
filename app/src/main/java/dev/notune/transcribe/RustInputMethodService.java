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
import java.util.List;
import java.util.Locale;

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

    /** The message under the Speak key while it waits. */
    private SpeakNote note = SpeakNote.NONE;
    /** The Speak key says that the microphone gives no sound. */
    private boolean silentShown;
    /** How often that is looked at while recording. */
    private static final long SOUND_CHECK_MS = 500;
    /** The strip above the keys that offers to add a word ("Add to my words?"), and asks other questions. */
    private FixOfferStrip fixStrip;

    private int layoutMode = KeyboardLayouts.VOICE;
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
    /** Two texts to choose from, over the keys (developer mode): Auto Fix A/B, transcription A/B. */
    private AbPanel abPanel;
    /** What the A/B panel's picks do. */
    private final AbPanel.Listener abListener = new AbPanel.Listener() {
        @Override
        public void onPick(boolean b) {
            if (transcriptions.isOpen()) transcriptions.pick(b);
            else jobs.pick(b);
        }

        @Override
        public void onClose() {
            if (transcriptions.isOpen()) transcriptions.close();
            else jobs.close();
        }
    };
    /** Auto Fix and voice edit: texts through the language model. */
    private TextJobRunner jobs;
    /** Transcription A/B (developer mode). */
    private final TranscriptionCompare transcriptions = new TranscriptionCompare(new CompareHost());
    /**
     * Recent clean-up results (trimmed, newest last), kept in memory only:
     * while the text the clean-up key would work on is one of them, it's
     * already clean and the key is greyed out.
     */
    private final java.util.ArrayDeque<String> cleanedTexts = new java.util.ArrayDeque<>();
    private static final int CLEANED_MEMORY = 20;
    private boolean alreadyClean = false;
    private final Runnable checkAlreadyClean = this::refreshAlreadyClean;
    // Adds whatever is copied while this keyboard is active to the list.
    private final android.content.ClipboardManager.OnPrimaryClipChangedListener clipListener =
            this::onCopied;
    // Night flag the current input view was inflated with, so it can be rebuilt
    // if the theme preference changes while this process stays alive.
    private boolean viewIsNight = false;
    private Handler mainHandler;
    /** What the keyboard is doing with your voice: recording, transcribing… and so which keys are on. */
    private final VoiceState voice = new VoiceState(kind -> jobs != null && jobs.isRunning(kind));
    /** The speech engine's words for what it is doing (only for showing). */
    private String engineText = "";
    private final AudioFocusPauser audioPauser = new AudioFocusPauser();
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
    /** The app it was dictated in: it goes into no other. */
    private String pendingCommitApp = null;
    // App the last transcribed dictation was recorded in. With "record in
    // background", the user may switch apps before the transcription is done;
    // the text must then only go into that app, never into whatever field
    // happens to be focused next (e.g. a different chat).
    private String recordingPackage = null;
    // Usage metrics (on the phone only, never text): what becomes of dictations.
    private OutcomeTracker outcomes;
    /** Every change to the text goes through it: it keeps them for Undo. */
    private FieldEditor editor;
    /** On the Speak screen: taps on words select them. */
    private final TapSelect taps = new TapSelect(SystemClock::uptimeMillis, () -> editor.changedAt(), new TapHost());
    /** What is selected in the field, shortened, or null: the Speak key says that it will be replaced. */
    private String selection;
    /** What the keys do to words: Fix on space, the suggestions, learning, "Add to my words?". */
    private WordKeys wordKeys;
    /** The word list, learned words and dictionary of the language on the key. */
    private PhoneWords words;
    // The metrics event of the dictation being delivered, or held in pendingCommitText.
    private Metrics.Event dictationEvent = null;
    private Metrics.Event pendingCommitEvent = null;

    @Override
    public void onCreate() {
        super.onCreate();
        mainHandler = new Handler(Looper.getMainLooper());
        outcomes = new OutcomeTracker(this);
        editor = new FieldEditor(SystemClock::uptimeMillis, outcomes::onEdit);
        words = new PhoneWords(this, () -> bigKeysLanguage);
        wordKeys = new WordKeys(words, editor, SystemClock::uptimeMillis, new WordKeysHost());
        jobs = new TextJobRunner((answers, requests) -> LlmEngine.ask(this, answers, requests), editor,
                SystemClock::elapsedRealtime, new JobsHost());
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
                WindowInsetsCompat all = WindowInsetsCompat.toWindowInsetsCompat(insets, v);
                int pad = v.getPaddingTop();
                int bottom = pad + all.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
                // Sideways, the camera's cutout or the bar is at a side.
                androidx.core.graphics.Insets sides = all.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                int left = pad + sides.left;
                int right = pad + sides.right;
                if (v.getPaddingBottom() != bottom || v.getPaddingLeft() != left || v.getPaddingRight() != right) {
                    v.setPadding(left, pad, right, bottom);
                    v.post(v::requestLayout);
                }
                return insets;
            });

            note = SpeakNote.NONE;
            setUpBigKeys((LinearLayout) view, night);
            setUpFixStrip((LinearLayout) view);
            showLayout(layoutMode);
            showClipOffers();

            updateUiState();
            // A rebuilt view (theme change) during a recording keeps showing it.
            if (voice.isRecording()) showRecording();
            return view;
        } catch (Exception e) {
            Log.e(TAG, "Error in onCreateInputView", e);
            TextView errorView = new TextView(this);
            errorView.setText(getString(R.string.ime_load_error, String.valueOf(e.getMessage())));
            return errorView;
        }
    }

    /** The text field the keyboard is in, or null. */
    private TextField field() {
        InputConnection ic = getCurrentInputConnection();
        return ic == null ? null : TextField.of(ic);
    }

    /** The Speak key: starts a recording, or stops the running one. */
    private void onSpeakKey() {
        if (!voice.speakOn()) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            say(R.string.ime_need_mic, R.string.ime_need_mic_hint);
            return;
        }
        if (voice.isRecording()) {
            finishCapture();
        } else if (!ModelStore.hasAnyModel(this)) {
            updateUiState();
        } else {
            startCapture(null);
        }
    }

    private void deleteBackward() {
        stopReading();
        TextField field = field();
        if (field != null) wordKeys.delete(field);
    }

    /** What {@link WordKeys} asks of the keyboard, and tells it. */
    private final class WordKeysHost implements WordKeys.Host {
        @Override
        public EditorInfo info() {
            return getCurrentInputEditorInfo();
        }

        @Override
        public int layout() {
            return layoutMode;
        }

        @Override
        public boolean suggestsOnLetters() {
            return suggestionsWanted();
        }

        @Override
        public boolean canOffer() {
            return fixStrip != null;
        }

        @Override
        public void offer(FixedWords.Offer offer) {
            fixStrip.show(offer);
        }

        @Override
        public void deletes(TextField field) {
            if (!outcomes.isTracking()) return;
            // Only whether a selection or a space is deleted; the text isn't kept.
            String before = field.textBefore(1);
            outcomes.onDelete(field.hasSelection(), !before.isEmpty() && Character.isWhitespace(before.charAt(0)));
        }

        @Override
        public void deletesWord() {
            outcomes.onDelete(false, false);
        }

        @Override
        public void picked(Metrics.Layout layout, Metrics.SuggestKind kind) {
            Metrics.recordSuggestion(RustInputMethodService.this, layout, kind);
        }
    }

    // --- Add a fixed word ----------------------------------------------------------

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

    private int suggestRetries;
    private final Runnable refreshSuggestions = this::refreshSuggestions;

    /**
     * Why the letters show no suggestions in the field now, in words (for
     * developer mode), or null when they show them.
     */
    private String suggestionsOff(EditorInfo info) {
        if (info == null) return "no field";
        if (words.listLanguage() == null) return "no word list for " + Languages.name(bigKeysLanguage);
        if ((info.inputType & EditorInfo.TYPE_MASK_CLASS) != EditorInfo.TYPE_CLASS_TEXT) return "not a text field";
        if ((plainPunctuationField() && !FieldKind.isWebAddressField(info)) || FieldKind.isEmailField(info)) {
            return "an e-mail address or password field";
        }
        return null;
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
                    : FieldKind.isWebAddressField(info)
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
        return bigKeys != null && layoutMode == KeyboardLayouts.LETTERS
                && FieldKind.suggestsWords(getCurrentInputEditorInfo());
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

    /** The Speak screen's keys can show suggestions here: not an address, password, number or no-suggestion field. */
    private boolean speakSuggestionsWanted() {
        return bigKeys != null && layoutMode == KeyboardLayouts.VOICE
                && FieldKind.suggestsWords(getCurrentInputEditorInfo());
    }

    private void refreshSuggestions() {
        if (bigKeys == null) return;
        int generation = ++suggestGeneration;
        Suggester.Job job = wordKeys.suggester.read(field(), suggestionsWanted(), speakSuggestionsWanted(),
                languageKeyOffered() ? 5 : 6, capitalsField(), wordKeys.fixes.resting());
        if (job.waiting) {
            // Still loading: try again shortly (a few times at most).
            if (suggestRetries++ < 20) mainHandler.postDelayed(refreshSuggestions, 250);
        } else {
            suggestRetries = 0;
        }
        if (!job.letters && !job.speak) {
            showSuggestions(job);
            return;
        }
        suggestWorker.execute(() -> {
            Suggester.work(job);
            mainHandler.post(() -> {
                if (generation == suggestGeneration) showSuggestions(job);
            });
        });
    }

    /** On the main thread: the keys show what was found. */
    private void showSuggestions(Suggester.Job job) {
        if (bigKeys == null) return;
        wordKeys.suggester.show(job);
        // A freshly copied code: the main suggestion, in any field but an e-mail field.
        if (clipOffer != null && !FieldKind.isEmailField(getCurrentInputEditorInfo())) {
            job.letterWords.add(0, clipOffer.label);
            job.letterFixes.add(0, false);
        }
        bigKeys.setSuggestions(job.letterWords, job.letterFixes);
        bigKeys.setSpeakSuggestions(job.speakWords, job.speakFixes);
    }

    /** True while the language key is on the Speak screen (you have more than one language). */
    private boolean languageKeyOffered() {
        return Languages.chosen(this).size() > 1;
    }

    /** A suggestion in the Speak screen's reply keys. */
    private void pickSpeakSuggestion(String word) {
        TextField field = field();
        if (field == null) return;
        stopReading();
        wordKeys.pickOnSpeakScreen(field, word);
    }

    /** A suggestion over the letters: a copied code, or a word. */
    private void pickSuggestion(String word) {
        if (clipOffer != null && word.equals(clipOffer.label) && layoutMode == KeyboardLayouts.LETTERS) {
            useClipOffer();
            return;
        }
        TextField field = field();
        if (field == null) return;
        stopReading();
        wordKeys.pick(field, word);
    }

    /** Delete held: a word at a time. */
    private void deleteLastWord() {
        TextField field = field();
        if (field != null) wordKeys.deleteWord(field);
    }

    /** Any typing or action stops reading aloud. */
    private void stopReading() {
        if (bigKeys != null) bigKeys.stopRead();
    }

    /**
     * Selects all of the field's text through the editor's own action;
     * editors without one get the selection set from the extracted text.
     */
    private void selectAll() {
        TextField field = field();
        if (field == null) return;
        if (field.selectAll()) return;
        CharSequence whole = field.whole();
        if (whole != null) field.select(0, whole.length());
    }

    /**
     * Stops capture and hands the audio to transcription. Audio focus is
     * released right away, so paused media can resume while the (possibly
     * long) transcription runs.
     */
    private void finishCapture() {
        LlmEngine.stopReadingSpare();
        stopRecording();
        voice.stop(SystemClock.elapsedRealtime());
        captureEnded();
    }

    /**
     * The enter key: the editor's action (Go, Search, Send, Next), or a new
     * line where there's none or the editor asks for new lines.
     */
    private void pressEnter() {
        stopReading();
        wordKeys.finishWord(field());
        rememberEmailAddresses();
        TextField field = field();
        if (field != null) {
            android.view.inputmethod.EditorInfo editorInfo = getCurrentInputEditorInfo();
            if (editorInfo == null) {
                editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.KEY, field::enterKey);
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
                field.act(action);
            } else {
                // A new line in a multi-line field is an edit; Enter in a
                // single-line field submits it (Done, or the app's own action).
                boolean multiLine = (editorInfo.inputType
                        & android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0;
                if (!multiLine) outcomes.onSubmit(Metrics.Via.ENTER);
                editor.change(field, EditHistory.Kind.STEP, multiLine ? Metrics.Edit.KEY : null, field::enterKey);
            }
        }
    }

    /** The switch-keyboard key, or the language key held: a recording is written first. */
    private void onSwitchKeyboardKey() {
        if (voice.isRecording()) {
            voice.leaveAfterwards();
            finishCapture();
        } else {
            switchAwayFromVoiceKeyboard();
        }
    }

    /**
     * Leaves the voice keyboard. There is no previous keyboard when ours was
     * picked in the system settings (common on Android TV) or after the input
     * method history was reset; then fall back to the next enabled keyboard,
     * and finally to the system picker, so the button never does nothing.
     */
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
        if (voice.isRecording()) {
            // A background recording is still running (record-in-background
            // setting): restore the recording UI.
            showRecording();
            return;
        }
        if (wasVisible) {
            // Not a real hidden -> shown transition (e.g. a cursor tap in the
            // text area); never auto-start a recording from here.
            return;
        }
        warmUpModel();
        if (AppSettings.isOn(this, AppSettings.Switch.AUTO_RECORD)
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
            if (!windowVisible || voice.isRecording()) return;
            View current = inputView;
            if (current != null && isInputViewShown() && current.isShown()
                    && current.getHeight() > 0) {
                startCapture(null);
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

    /**
     * Starts loading the selected model as soon as the keyboard appears, so it
     * has a head start on the recording: after a dictation with the other
     * model it was unloaded, and loading takes a few seconds. Does nothing if
     * it is loaded or loading already. Skipped while a dictation is still
     * being transcribed, so a load doesn't slow that down; the recording
     * start loads it then anyway.
     */
    private void warmUpModel() {
        if (voice.engine() == EngineStatus.TRANSCRIBING || !ModelStore.hasAnyModel(this)) return;
        try {
            Languages.apply(this);
            modelChanged();
        } catch (Throwable t) {
            Log.w(TAG, "warm-up failed", t);
        }
    }

    /**
     * Starts recording: a dictation, or how to change {@code edit}. With the
     * language on the key and its model (they may have been changed in the
     * app since the keys were last shown).
     */
    private void startCapture(TextJob edit) {
        if (AppSettings.isOn(this, AppSettings.Switch.PAUSE_AUDIO)) audioPauser.request(this);
        stopReading();
        wordKeys.fixes.finish(field(), -1);
        // In case it was freed since the keyboard opened (idle for 5 minutes).
        LlmEngine.warmUp(this);
        if (edit != null) LlmEngine.readAhead(this, edit.original);
        Languages.apply(this);
        modelChanged();
        sendLeadPhrase();
        sendDictionaryHint();
        boolean opened = startRecording();
        EditorInfo info = getCurrentInputEditorInfo();
        voice.listen(edit, info != null ? info.packageName : null, SystemClock.elapsedRealtime());
        if (!opened) {
            dropCapture(Metrics.Result.ERROR);
            captureEnded(R.string.ime_mic_busy);
            return;
        }
        // Now, while the keyboard is on screen: the only moment Android lets
        // us start the microphone foreground service that keeps capturing
        // after an app switch. Only once it records: a service stopped right
        // after its start, before it could show its notification, is a crash.
        if (AppSettings.isOn(this, AppSettings.Switch.RECORD_IN_BACKGROUND)) BackgroundRecordingService.start(this);
        showRecording();
        mainHandler.removeCallbacks(checkSound);
        mainHandler.postDelayed(checkSound, SOUND_CHECK_MS);
    }

    /** While it records: shows when the microphone gives no sound, and when it does again. */
    private final Runnable checkSound = new Runnable() {
        @Override
        public void run() {
            if (!voice.isRecording()) return;
            if (voice.isSilent(SystemClock.elapsedRealtime()) != silentShown) refreshBigKeys();
            mainHandler.postDelayed(this, SOUND_CHECK_MS);
        }
    };

    /**
     * Whether the focused field belongs to {@code app}, which a dictation was
     * recorded in. Unknown on either side counts as the same app (the old
     * behaviour), so a missing package name never loses text.
     */
    private boolean isApp(String app) {
        if (app == null) return true;
        EditorInfo info = getCurrentInputEditorInfo();
        return info == null || info.packageName == null || app.equals(info.packageName);
    }

    @Override
    public void onWindowHidden() {
        super.onWindowHidden();
        windowVisible = false;
        stopReading();
        wordKeys.fixes.reset();
        if (fixStrip != null) fixStrip.hide();
        if (bigKeys != null) bigKeys.onHidden();
        if (abPanel != null) abPanel.hide();
        dismissPunctuation();
        if (voice.isRecording()) {
            // Default: keep recording in the background. The transcription
            // is committed on return (or held in pendingCommitText).
            if (AppSettings.isOn(this, AppSettings.Switch.RECORD_IN_BACKGROUND)) return;
            // Opt-in behavior: discard the recording when the keyboard hides.
            discardCapture();
        }
        audioPauser.abandon(this);
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        // Another field: its dictations are its own.
        if (!restarting) {
            editor.forget();
            wordKeys.fixes.clearField();
            if (fixStrip != null) fixStrip.hide();
        }
        inputActive = FieldKind.isTextEditor(attribute);
        // An app that empties its field after sending may restart the input
        // instead of reporting a selection change.
        if (restarting && attribute != null && attribute.initialSelStart == 0
                && attribute.initialSelEnd == 0) {
            // Sent with the app's own button: a fixed word just before still counts.
            wordKeys.fixes.fieldRestarted(field());
            checkFieldEmptied();
        }
    }

    /** In an e-mail field: keeps the complete addresses written there (unless turned off). */
    private void rememberEmailAddresses() {
        if (!FieldKind.isEmailField(getCurrentInputEditorInfo())) return;
        TextField field = field();
        if (field == null) return;
        EmailAddresses.remember(this, field.textBefore(2000) + " " + field.textAfter(2000));
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        rememberEmailAddresses();
        super.onFinishInputView(finishingInput);
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        // Developer mode: what this field asks of keyboards.
        if (!restarting) showFieldInfo(info);
        inputActive = true;
        wordKeys.opened();
        // The word list loads in the background, ready for the first letter.
        words.load();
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
        if (!voice.isRecording()) refreshBigKeys();
        // Another field, or the same one again: is its text already clean?
        if (mainHandler != null) {
            mainHandler.removeCallbacks(checkAlreadyClean);
            mainHandler.post(checkAlreadyClean);
        }
        showField(info);
        // Number and phone fields start on the number pad; fields that ask
        // for letters (the dictionary's), search and filter boxes (an app
        // list, a contact list), web addresses and passwords on letters;
        // others on voice. The field the phone was turned in stays as it was:
        // the app opens it anew.
        if (!restarting && !voice.isRecording() && !turnedIn(info)) {
            int layout = FieldKind.opensOnNumbers(info) ? KeyboardLayouts.NUMBERS
                    : FieldKind.opensOnLetters(info) ? KeyboardLayouts.LETTERS
                    : !BigKeysPrefs.startOnSpeak(this) ? KeyboardLayouts.LETTERS
                    : KeyboardLayouts.VOICE;
            switchLayout(layout, Metrics.SwitchedBy.AUTO);
        }
        taps.opened(info.initialSelStart, info.initialSelEnd);
        readSelection(info.initialSelStart, info.initialSelEnd);
        // A field is focused and the input connection is live again — commit any
        // text that finished transcribing while nothing was focused.
        flushPendingText();
        // Whatever was copied while another keyboard was in use is only
        // readable now that this one is active: add it to the list.
        captureClipboard();
    }

    /** Always the app and the keys: sideways, Android would show its own full-screen text box instead. */
    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    /** The field shown when the phone was turned (or the screen changed some other way), and when. */
    private EditorInfo turnedField;
    private long turnedAt;
    /** An app opens its field again within this long after a turn. */
    private static final long TURN_MS = 3000;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        turnedField = windowVisible ? getCurrentInputEditorInfo() : null;
        turnedAt = SystemClock.elapsedRealtime();
        super.onConfigurationChanged(config);
    }

    /** Whether {@code info} is the field the phone was just turned in. */
    private boolean turnedIn(EditorInfo info) {
        EditorInfo before = turnedField;
        turnedField = null;
        return before != null && info != null && SystemClock.elapsedRealtime() - turnedAt < TURN_MS
                && java.util.Objects.equals(before.packageName, info.packageName)
                && before.fieldId == info.fieldId && before.inputType == info.inputType;
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        inputActive = false;
        taps.closed();
        // The field was left: whatever dictations were open there weren't sent from the keyboard.
        outcomes.onLeave();
    }

    /** Shows that it is recording. */
    private void showRecording() {
        // Keep the screen awake while recording so it never sleeps mid-capture
        // and cuts the recording short. Cleared automatically once we stop.
        if (inputView != null) inputView.setKeepScreenOn(true);
        // The record area (with its stop button) must be visible.
        Metrics.Layout from = shownLayout();
        showLayout(KeyboardLayouts.VOICE);
        Metrics.recordSwitch(this, from, shownLayout(), Metrics.SwitchedBy.AUTO);
        refreshBigKeys();
    }

    /**
     * Capture is over (stopped, cancelled or failed): paused media can go on,
     * and the mic no longer needs keeping open. Then says {@code message}, or
     * nothing. Not while a new recording runs: that one goes on.
     */
    private void captureEnded(int... message) {
        if (voice.isRecording()) return;
        audioPauser.abandon(this);
        if (inputView != null) inputView.setKeepScreenOn(false);
        BackgroundRecordingService.stop(this);
        say(message);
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

    // --- Other layouts: number pad, letters, symbols, emoji ------------------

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
        if (bigKeys != null && bigKeys.isClipboardShown() && layoutMode == KeyboardLayouts.VOICE) {
            return Metrics.Layout.CLIPBOARD;
        }
        switch (layoutMode) {
            case KeyboardLayouts.NUMBERS: return Metrics.Layout.NUMBERS;
            case KeyboardLayouts.LETTERS: return Metrics.Layout.LETTERS;
            case KeyboardLayouts.SYMBOLS: return Metrics.Layout.SYMBOLS;
            case KeyboardLayouts.EMOJI: return Metrics.Layout.EMOJI;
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
        mode = KeyboardLayouts.shown(mode, bigKeys.isSideways());
        if (voice.isRecording()) mode = KeyboardLayouts.VOICE;
        dismissPunctuation();
        boolean back = mode == KeyboardLayouts.VOICE && layoutMode != mode;
        layoutMode = mode;
        bigKeys.show(mode);
        if (back) taps.shown();
        scheduleSuggestions();
    }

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
        wordKeys.fixes.endWord(field());
        TextField field = field();
        if (field == null) return;
        if (plainPunctuationField() || !AppSettings.isOn(this, AppSettings.Switch.SPACE_AFTER_FULL_STOP)) {
            commitKey(mark);
            return;
        }
        editor.change(field, EditHistory.Kind.TYPING, Metrics.Edit.KEY, () -> field.batch(() -> {
            CharSequence selected = field.selected();
            CharSequence before = field.before(2);
            if ((selected == null || selected.length() == 0) && before != null && before.length() == 2
                    && before.charAt(1) == ' ' && !Character.isWhitespace(before.charAt(0))) {
                field.deleteBefore(1);
            }
            // No second space when one already follows the cursor ("word| next").
            CharSequence after = field.after(1);
            boolean spaceAfter = after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0));
            field.commit(spaceAfter ? mark : mark + " ");
        }));
    }

    /** The field takes a capital at a sentence's start ({@link FieldKind#capitalsField}). */
    private boolean capitalsField() {
        return FieldKind.capitalsField(getCurrentInputEditorInfo());
    }

    /** The field takes marks bare ({@link FieldKind#plainPunctuationField}). */
    private boolean plainPunctuationField() {
        return FieldKind.plainPunctuationField(getCurrentInputEditorInfo());
    }

    /**
     * The letters' shift turns on by itself: in a text field that takes
     * capitals (not an address, a password or one asking for none), with
     * the cursor at the start of the text, after . ! ? … or on a new line.
     */
    private boolean autoCapital() {
        if (!capitalsField()) return false;
        TextField field = field();
        if (field == null) return false;
        // With a selection, the text before it: a word selected right after a
        // full stop is typed over with a capital.
        return TextRules.atSentenceStart(field.textBefore(200));
    }

    /**
     * An emoji (a favourite key, the emoji layout), spaced like a full stop
     * ({@link EmojiSpacing}): apart from the word before, a space after (so
     * the next word starts with a capital), and side by side with the emoji
     * before it. Web address, e-mail and password fields get it bare.
     */
    private void typeEmoji(String emoji) {
        stopReading();
        TextField field = field();
        if (field == null) return;
        if (plainPunctuationField()) {
            commitKey(emoji);
            return;
        }
        wordKeys.forgetSlip();
        boolean spaceAfter = AppSettings.isOn(this, AppSettings.Switch.SPACE_AFTER_FULL_STOP);
        EmojiSpacing.Edit edit = EmojiSpacing.place(field.textBefore(32), field.textAfter(1), emoji, spaceAfter);
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.KEY, () -> {
            // The word before is finished: learned, and maybe offered for the dictionary.
            wordKeys.fixes.beforeType(field, emoji);
            field.batch(() -> {
                if (edit.delete > 0) field.deleteBefore(edit.delete);
                field.commit(edit.text);
            });
        });
    }

    /** A mark from the full stop's strip: ! ? ; : … spaced like the full stop, ' " - bare. */
    private void typeMark(String mark) {
        if (mark.length() == 1 && KeyboardLayouts.SPACED_MARKS.contains(mark)) {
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
        TextField field = field();
        if (field == null) return;
        commitKey(text, FieldEditor.typingKind(field, text));
    }

    /** As above, as this kind of step for Undo. */
    private void commitKey(String text, EditHistory.Kind kind) {
        stopReading();
        TextField field = field();
        if (field == null) return;
        wordKeys.type(field, text, kind);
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
        int percent = BigKeysPrefs.heightPercent(this);
        android.content.res.Configuration config = getResources().getConfiguration();
        boolean sideways = Sideways.is(config.screenWidthDp, config.screenHeightDp);
        int height = Math.round(sideways ? Sideways.height(screen / dp, percent) * dp - 2 * pad
                : Math.max(screen * percent / 100f - 2 * pad, 220 * dp));
        layoutMode = KeyboardLayouts.shown(layoutMode, sideways);
        bigKeys = new BigKeysView(keys, new BigKeysHost(), bigKeysLanguage, height, sideways);
        showField(getCurrentInputEditorInfo());
        root.addView(bigKeys);
        // Auto Fix A/B (developer mode) shows over the Speak screen.
        abPanel = new AbPanel(bigKeys.abPanelView(), bigKeys.abPanelContent(), true, abListener);
    }

    /** The keys as the field wants them: an e-mail address, a phone number, Send or Enter. */
    private void showField(EditorInfo info) {
        if (bigKeys == null) return;
        // An e-mail address field: addresses, @ . .com and the endings strip.
        bigKeys.setEmailMode(FieldKind.isEmailField(info));
        // A phone number field: + in the number pad's comma place.
        bigKeys.setPhoneMode(FieldKind.isPhoneField(info));
        bigKeys.setEnterLabel(bigEnterLabel(info));
    }

    /** What the Big keys show: the Speak and Edit keys' states, the language key. */
    private void refreshBigKeys() {
        if (bigKeys == null) return;
        VoiceState.Phase phase = voice.phase();
        silentShown = voice.isSilent(SystemClock.elapsedRealtime());
        SpeakNote under = phase == VoiceState.Phase.IDLE ? note
                : silentShown ? SpeakNote.of(R.string.ime_mic_busy) : SpeakNote.NONE;
        bigKeys.setReplaces(selection);
        bigKeys.setSpeak(speakFace(phase), under.in(bigKeys.getResources()));
        // While recording, Big keys' delete key is Cancel.
        bigKeys.setRecording(voice.isRecording());
        bigKeys.setSpeakEnabled(voice.speakOn());
        bigKeys.setEditKey(LlmStore.hasModel(this), voice.isRecordingEdit(), voice.editOn());
        bigKeys.setFixKey(LlmStore.hasModel(this), jobs.isRunning(TextJob.Kind.AUTO_FIX),
                voice.fixOn() && !alreadyClean);
        bigKeys.setLanguageKey(languageKeyOffered(), Languages.label(Languages.current(this)),
                Languages.name(Languages.current(this)), voice.languageOn());
    }

    /** The Speak key's face for what the keyboard is doing. */
    private static int speakFace(VoiceState.Phase phase) {
        switch (phase) {
            case LISTENING: return SpeakScreen.LISTENING;
            case LISTENING_FOR_EDIT: return SpeakScreen.EDIT_LISTENING;
            case WRITING:
            case FIXING: return SpeakScreen.WRITING;
            case EDITING: return SpeakScreen.EDITING;
            default: return SpeakScreen.IDLE;
        }
    }

    /**
     * Shows one of the app's messages under the Speak key (two: one under the
     * other), or none: until the next one, or the next change of state.
     */
    private void say(int... messages) {
        note = messages.length == 0 ? SpeakNote.NONE : SpeakNote.of(messages);
        refreshBigKeys();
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
        wordKeys.fixes.endWord(field());
        TextField field = field();
        if (field == null) return;
        editor.change(field, EditHistory.Kind.TYPING, Metrics.Edit.KEY, () -> field.batch(() -> {
            CharSequence selected = field.selected();
            CharSequence before = field.before(8);
            boolean wordBefore = false;
            if (before != null && before.length() > 0) {
                int spaces = 0;
                while (spaces < before.length() && isSpace(before.charAt(before.length() - 1 - spaces))) spaces++;
                wordBefore = spaces < before.length();
                if (wordBefore && spaces > 0 && (selected == null || selected.length() == 0)) {
                    field.deleteBefore(spaces);
                }
            }
            CharSequence after = field.after(1);
            boolean spaceAfter = !AppSettings.isOn(this, AppSettings.Switch.SPACE_AFTER_FULL_STOP)
                    || (after != null && after.length() > 0 && Character.isWhitespace(after.charAt(0)));
            field.commit((wordBefore ? "\u202F" : "") + mark + (spaceAfter ? "" : " "));
        }));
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
            TextField field = field();
            if (field == null) return;
            editor.step(field, Metrics.Edit.PASTE, () -> field.commit(text));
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
        public void speakFromKeys() {
            RustInputMethodService.this.switchLayout(KeyboardLayouts.VOICE);
            onSpeakKey();
        }

        @Override
        public boolean repliesFit() {
            TextField field = field();
            if (field == null || !FieldKind.suggestsWords(getCurrentInputEditorInfo())) return false;
            CharSequence selected = field.selected();
            return (selected == null || selected.length() == 0) && TextRules.atSentenceStart(field.textBefore(200));
        }

        @Override
        public void replaceBefore(int count, String text) {
            TextField field = field();
            if (field == null) return;
            editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.KEY, () -> field.batch(() -> {
                if (count > 0) field.deleteBefore(count);
                field.commit(text);
            }));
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
            showMarks(anchor, KeyboardLayouts.PUNCTUATION, R.string.ime_punctuation, true, 0, 1.4f,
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

    /** Something was copied, in any app. */
    private void onCopied() {
        taps.copied();
        captureClipboard();
    }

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
        boolean emailField = FieldKind.isEmailField(getCurrentInputEditorInfo());
        bigKeys.setPasteOffer(!emailField && clipOffer != null ? clipOffer.label : null);
        ClipOffer e = emailField ? clipEmail : null;
        bigKeys.setClipEmail(e == null ? null : e.text, e == null ? null : e.label);
        scheduleSuggestions();
    }

    /** The offered code goes in at the cursor (no space after it); then it isn't offered again. */
    private void useClipOffer() {
        ClipOffer o = clipOffer;
        TextField field = field();
        if (o == null || field == null) return;
        stopReading();
        wordKeys.forgetSlip();
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.PASTE, () -> field.commit(o.text));
        dismissClip(o);
    }

    /** The offered address goes in, in place of an address being typed before the cursor. */
    private void useClipEmail() {
        ClipOffer o = clipEmail;
        TextField field = field();
        if (o == null || field == null) return;
        stopReading();
        String before = field.textBefore(120);
        int start = Math.max(before.lastIndexOf(','), before.lastIndexOf(';'));
        for (int i = before.length() - 1; i > start; i--) {
            if (Character.isWhitespace(before.charAt(i))) {
                start = i;
                break;
            }
        }
        int typed = before.length() - start - 1;
        editor.change(field, EditHistory.Kind.STEP, Metrics.Edit.PASTE, () -> field.batch(() -> {
            if (typed > 0) field.deleteBefore(typed);
            field.commit(o.text);
        }));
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
        TextField field = field();
        if (field == null) return;
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm == null || !cm.hasPrimaryClip()) {
            if (!voice.isRecording()) say(R.string.ime_paste_empty);
            return;
        }
        editor.step(field, Metrics.Edit.PASTE, () -> {
            if (field.paste()) return;
            // Editors without a paste action: insert the text directly.
            try {
                android.content.ClipData clip = cm.getPrimaryClip();
                CharSequence text = clip == null || clip.getItemCount() == 0 ? null
                        : clip.getItemAt(0).coerceToText(this);
                if (text != null) field.commit(text);
            } catch (RuntimeException e) {
                Log.w(TAG, "Paste failed", e);
            }
        });
    }

    /**
     * Undo (Ctrl+Z) or redo (Ctrl+Shift+Z) in the editor. Sent as key
     * shortcuts, which EditText, WebView/Chrome and Compose text fields all
     * understand; an editor without an undo history ignores them.
     */
    private void sendUndoRedo(boolean redo) {
        stopReading();
        TextField field = field();
        if (field == null) return;
        outcomes.onUndo(redo);
        if (editor.undo(field, redo)) wordKeys.fixes.reset();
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
        if (voice.isRecording()) discardCapture(R.string.ime_recording_discarded);
    }

    /** Throws the running recording away, and says {@code message}, or nothing. */
    private void discardCapture(int... message) {
        dropCapture(Metrics.Result.CANCELLED);
        try {
            cancelRecording();
        } catch (Throwable t) {
            Log.w(TAG, "cancelRecording failed, falling back to stopRecording", t);
            try { stopRecording(); } catch (Throwable ignored) { }
        }
        captureEnded(message);
    }

    /** The running recording comes to nothing, and is counted as that. */
    private void dropCapture(Metrics.Result result) {
        VoiceState.Take take = voice.cancel(SystemClock.elapsedRealtime());
        voice.takeLeave();
        if (take.isEdit()) recordVoiceEditEnd(result, false, take.edit);
        else recordDictationEnd(result, false);
    }

    /** Why nothing was heard: the microphone gave no sound, or there was no speech in it. */
    private int nothingHeard() {
        return voice.wasSilent() ? R.string.ime_mic_busy : R.string.voice_no_speech;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (outcomes != null) outcomes.onLeave();
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        if (cm != null) cm.removePrimaryClipChangedListener(clipListener);
        BackgroundRecordingService.stop(this);
        mainHandler.removeCallbacks(checkSound);
        cleanupNative(this);
        audioPauser.abandon(this);
    }

    // Native methods
    private native void initNative(RustInputMethodService service);
    private native void cleanupNative(RustInputMethodService self);
    /** False when the microphone can't be opened: nothing is being recorded. */
    private native boolean startRecording();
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
     * ({@link Dictionary#hintWords}): Parakeet and the models that take a
     * prompt (Whisper…) lean towards them. In memory only: the dictionary stays encrypted.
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
    public void onStatusUpdate(int code, String text) {
        mainHandler.post(() -> {
            Log.d(TAG, "Status: " + text);
            engineText = text;
            boolean dictationLost = voice.engine(EngineStatus.of(code));
            updateUiState();
            if (!voice.engine().failed()) return;
            if (voice.takeLeave()) switchAwayFromVoiceKeyboard();
            if (dictationLost) recordDictationEnd(Metrics.Result.ERROR, true);
            audioPauser.abandon(this);
            BackgroundRecordingService.stop(this);
        });
    }

    private void updateUiState() {
        if (!voice.isRecording()) note = SpeakNote.after(voice.engine(), engineText, ModelStore.hasAnyModel(this));
        refreshBigKeys();
    }

    // Called from Rust
    public void onTextTranscribed(String transcribed) {
        mainHandler.post(() -> handleTranscribed(transcribed));
    }

    /** A recording's text (A's alone, without transcription A/B): it goes in, as a dictation or an edit. */
    private void handleTranscribed(String transcribed) {
        VoiceState.Take take = voice.transcribed();
        EditorInfo info = getCurrentInputEditorInfo();
        // An e-mail field's dictation becomes an address: no dictionary, no Auto Fix.
        boolean raw = FieldKind.isRawDictationField(info) || FieldKind.isEmailField(info);
        // The language on the key transcribed it (it can't change while transcribing).
        String language = Languages.current(this);
        if (take.isEdit()) {
            // The recording was an instruction for the voice edit key.
            applyVoiceEdit(take.edit, raw ? transcribed : Dictionary.apply(this, transcribed, language).text);
            return;
        }
        recordingPackage = take.app;
        String heard = raw || voice.isLeaving() ? null : otherLanguage(transcribed);
        if (heard != null) {
            askOtherLanguage(transcribed, heard, language);
            return;
        }
        takeDictation(transcribed, raw, language, null);
    }

    // --- Transcription A/B (developer mode) -------------------------------------------

    // Called from Rust: with transcription A/B on, each side's text (0 = A,
    // 1 = B) and its time without loading (NaN: none).
    public void onAbTranscribed(int which, String text, float secs) {
        mainHandler.post(() -> transcriptions.arrived(which == 1, text, secs));
    }

    /** What {@link TranscriptionCompare} asks of the keyboard, and tells it. */
    private final class CompareHost implements TranscriptionCompare.Host {
        private final RustInputMethodService service = RustInputMethodService.this;

        @Override
        public boolean comparable() {
            EditorInfo info = getCurrentInputEditorInfo();
            return !voice.awaitsEdit() && !voice.isRecording() && !FieldKind.isRawDictationField(info)
                    && !FieldKind.isEmailField(info) && !voice.isLeaving()
                    && abPanel != null && bigKeys != null && windowVisible && inputActive;
        }

        @Override
        public void takeAsUsual(String text) {
            handleTranscribed(text);
        }

        @Override
        public void opening() {
            recordingPackage = voice.transcribed().app;
            jobs.close();
            captureEnded();
            updateUiState();
        }

        @Override
        public AbView panel() {
            return abPanel;
        }

        @Override
        public String language() {
            return Languages.current(service);
        }

        @Override
        public String[] models() {
            String a = Metrics.speechModel(service);
            return new String[]{a, TranscriptionAb.bId(TranscriptionAb.b(service), a)};
        }

        @Override
        public double recordedSecs() {
            return voice.recordedSecs(SystemClock.elapsedRealtime());
        }

        /** The dictionary applied, and the final full stop as a dictation gets it. */
        @Override
        public String written(String text, String language) {
            if (text == null || text.trim().isEmpty()) return null;
            String t = Dictionary.apply(service, text, language).text;
            if (!AppSettings.isOn(service, AppSettings.Switch.FINAL_FULL_STOP)) t = TextRules.dropFinalFullStop(t);
            t = t.trim();
            return t.isEmpty() ? null : t;
        }

        @Override
        public void dictate(String text, String language) {
            takeDictation(text, false, language, null);
        }

        @Override
        public void record(Metrics.Event event) {
            Metrics.record(service, event);
        }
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
        captureEnded();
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
                    if (!voice.isRecording()) onSpeakKey();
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
        if (text == null || text.trim().isEmpty()) {
            // Nothing recognized — don't insert a stray space.
            recordDictationEnd(Metrics.Result.EMPTY, true);
            dictationDone(nothingHeard());
            return;
        }
        dictationEvent = (event != null ? event : dictationEvent(Metrics.Result.INSERTED, true))
                .put("auto_fix", LlmStore.isCleanupEnabled(this) && !raw)
                .put("dict_fixes", fixed.fixes);
        if (LlmStore.isCleanupEnabled(this) && !raw) {
            // Let the language model clean the text up first; on failure
            // or timeout it comes back unchanged.
            say();
            voice.cleaning(true);
            updateCleanupKey();
            LlmEngine.cleanUpDictation(this, text, this::deliverDictation);
        } else {
            deliverDictation(text);
        }
    }

    // --- Auto Fix and voice edit ------------------------------------------------------

    /** What {@link TextJobRunner} asks of the keyboard, and tells it. */
    private final class JobsHost implements TextJobRunner.Host {
        @Override
        public TextField field() {
            return RustInputMethodService.this.field();
        }

        @Override
        public boolean capitals() {
            return capitalsField();
        }

        @Override
        public java.util.Set<String> names() {
            return capitalizedDictionaryWords();
        }

        @Override
        public AbView panel() {
            return abPanel;
        }

        @Override
        public void runningChanged() {
            updateCleanupKey();
        }

        @Override
        public void say(int... messages) {
            RustInputMethodService.this.say(messages);
        }

        @Override
        public void record(Metrics.Event event) {
            Metrics.record(RustInputMethodService.this, event);
        }

        @Override
        public void follow(Metrics.Event event, Metrics.Edit edit) {
            outcomes.onEdit(edit);
            outcomes.start(event);
        }
    }

    /**
     * What a key is to work on: the selection, or the whole text. Null, with
     * a message, when there is nothing, or too much.
     */
    private TextJob readJob(TextJob.Kind kind) {
        TextField field = field();
        if (field == null) return null;
        TextJob job = TextJob.read(kind, field, AppSettings.isOn(this, AppSettings.Switch.FINAL_FULL_STOP));
        if (!job.isEmpty() && !job.isTooLong()) return job;
        Metrics.Event e = new Metrics.Event(kind.type)
                .put("result", job.isEmpty() ? Metrics.Result.NOTHING : Metrics.Result.TOO_LONG)
                .length(job.original);
        if (kind == TextJob.Kind.VOICE_EDIT) e.put("nth", outcomes.voiceEditsSoFar() + 1);
        Metrics.record(this, e);
        say(job.isEmpty() ? kind.nothing : R.string.ime_cleanup_too_long);
        return null;
    }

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
        if (!voice.fixOn() || alreadyClean) return;
        TextJob job = readJob(TextJob.Kind.AUTO_FIX);
        if (job == null) return;
        LlmEngine.Request fix = LlmEngine.Request.fix(job.original);
        if (LlmEngine.isAbMode(this) && abPanel != null) {
            transcriptions.close();
            jobs.compare(job, fix, LlmEngine.Request.fixB(job.original), Metrics.Type.AB_FIX, this::rememberCleaned);
        } else {
            jobs.run(job, fix, new Metrics.Event(job.kind.type).length(job.original), this::rememberCleaned);
        }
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
        wordKeys.fixes.selectionChanged(field(), oldSelStart, newSelStart, newSelEnd);
        taps.moved(newSelStart, newSelEnd);
        readSelection(newSelStart, newSelEnd);
        // The address being written: its check and endings.
        if (bigKeys != null && FieldKind.isEmailField(getCurrentInputEditorInfo())) bigKeys.refreshEmail();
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

    /** The app says that its field was tapped. Not every app does, so it only helps ({@link TapSelect#clicked}). */
    @SuppressWarnings("deprecation")
    @Override
    public void onViewClicked(boolean focusChanged) {
        super.onViewClicked(focusChanged);
        if (!focusChanged) taps.clicked();
    }

    /** What {@link TapSelect} asks of the keyboard. */
    private final class TapHost implements TapSelect.Host {
        @Override
        public boolean wanted() {
            EditorInfo info = getCurrentInputEditorInfo();
            if (bigKeys == null || layoutMode != KeyboardLayouts.VOICE || !inputActive
                    || !FieldKind.speaksInPlace(info)
                    || !AppSettings.isOn(RustInputMethodService.this, AppSettings.Switch.TAP_SELECT)) return false;
            // With TalkBack the cursor also moves as the text is read.
            android.view.accessibility.AccessibilityManager am =
                    getSystemService(android.view.accessibility.AccessibilityManager.class);
            return am == null || !am.isTouchExplorationEnabled();
        }

        @Override
        public boolean idle() {
            return voice.phase() == VoiceState.Phase.IDLE && !transcriptions.isOpen() && !jobs.isOpen();
        }

        @Override
        public TextField field() {
            return RustInputMethodService.this.field();
        }

        @Override
        public void later(Runnable r, long ms) {
            mainHandler.postDelayed(r, ms);
        }
    }

    /** What is selected now: the Speak key says that what you say takes its place. */
    private void readSelection(int start, int end) {
        TextField field = start == end || !FieldKind.speaksInPlace(getCurrentInputEditorInfo()) ? null : field();
        CharSequence text = field == null ? null : field.selected();
        String before = selection;
        selection = text == null || text.toString().trim().isEmpty() ? null : TextRules.shorten(text.toString());
        if (bigKeys != null) bigKeys.setReplaces(selection);
        // Newer than a message about something before it ("Recording discarded").
        if (selection != null && !selection.equals(before) && note != SpeakNote.NONE
                && voice.phase() == VoiceState.Phase.IDLE) say();
    }

    /**
     * Greys out the clean-up key while the text it would clean up (the
     * selection, or else the whole field) is a remembered clean-up result,
     * e.g. right after a clean-up, or after undoing back to it.
     */
    private void refreshAlreadyClean() {
        boolean clean = false;
        TextField field = field();
        if (field != null && !cleanedTexts.isEmpty()) {
            String text = field.selectedOrWhole().trim();
            clean = !text.isEmpty() && cleanedTexts.contains(text);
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
        if (!voice.editOn()) return;
        if (voice.isRecording()) {
            finishCapture();
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            say(R.string.ime_need_mic);
            return;
        }
        if (!ModelStore.hasAnyModel(this)) {
            updateUiState();
            return;
        }
        TextJob job = readJob(TextJob.Kind.VOICE_EDIT);
        if (job != null) startCapture(job);
    }

    /** Applies a transcribed instruction to the text captured when the key was tapped. */
    private void applyVoiceEdit(TextJob job, String instruction) {
        captureEnded();
        if (instruction == null || instruction.trim().isEmpty()) {
            recordVoiceEditEnd(Metrics.Result.EMPTY, true, job);
            say(nothingHeard());
            return;
        }
        // The instruction's recording and transcription; the model's part follows.
        Metrics.Event edit = recordingEvent(job.kind.type, Metrics.Result.APPLIED, true)
                .length(job.original)
                .put("instr_words", Metrics.words(instruction))
                .put("nth", outcomes.voiceEditsSoFar() + 1);
        if (bigKeys != null) bigKeys.setEditInstruction(instruction);
        jobs.run(job, LlmEngine.Request.edit(job.original, instruction.trim()), edit, text -> {
            if (bigKeys != null) bigKeys.showEdited(instruction);
        });
    }

    /** Inserts a finished dictation (after the optional clean-up), on the main thread. */
    private void deliverDictation(String text) {
        voice.cleaning(false);
        updateCleanupKey();
        // The full stop that ends a dictation is left out unless asked for:
        // the full stop key adds it ("Hello world" + . = "Hello world. ").
        if (!AppSettings.isOn(this, AppSettings.Switch.FINAL_FULL_STOP)) text = TextRules.dropFinalFullStop(text);
        String committed = text + " ";
        Metrics.Event event = dictationEvent != null ? dictationEvent
                : dictationEvent(Metrics.Result.INSERTED, false);
        dictationEvent = null;
        event.length(text);
        TextField field = field();
        if (inputActive && field != null && isApp(recordingPackage)) {
            outcomes.start(event, commitTranscribedText(field, committed));
        } else {
            // No editor is focused right now (common on long transcribes where
            // a web field in Firefox/Gemini dropped focus while we processed
            // audio), or the focused field is in another app than the one
            // the dictation was for. Defer the text until a field of that
            // app is focused again instead of losing it or typing it into
            // the wrong app.
            pendingCommitText = committed;
            pendingCommitApp = recordingPackage;
            pendingCommitEvent = event;
        }
        dictationDone();
    }

    /**
     * A dictation is over: its text went in, or there was none. The other
     * keyboard comes now, if it was asked for. A new recording may have
     * started meanwhile: that one goes on.
     */
    private void dictationDone(int... message) {
        if (voice.isRecording()) return;
        captureEnded(message);
        if (voice.takeLeave()) switchAwayFromVoiceKeyboard();
    }

    // Commits transcribed text into the active input connection.
    /** Inserts a dictation's text; returns how many characters went in. */
    private int commitTranscribedText(TextField field, String committed) {
        String before = field.textBefore(1);
        char last = before.isEmpty() ? 0 : before.charAt(0);
        // Selected text: the dictation takes its place.
        CharSequence selected = field.selected();
        String replaced = selected == null ? "" : selected.toString();
        EditorInfo info = getCurrentInputEditorInfo();
        // Spaces before the cursor that go first.
        int drop = 0;
        if (FieldKind.isEmailField(info)) {
            // "jean point dupont arobase gmail point com" → jean.dupont@gmail.com,
            // with no space after it; after a comma or semicolon (another
            // recipient), one space.
            committed = EmailAddresses.fromSpeech(committed);
            if (last == ',' || last == ';') committed = " " + committed;
        } else if (FieldKind.isRawDictationField(info)) {
            // A list of spellings (the dictionary's "Also heard as"): one per
            // dictation, without the space or the punctuation after it, and
            // after a comma if the field already has one ("hoy land, goy land").
            committed = committed.trim().replaceAll("[.!?…]+$", "");
            // Spaces right before the cursor (typed, or left by an older
            // version) don't count: "hoy land " + "goy land" is two spellings.
            String text = field.textBefore(100);
            String trimmed = text.replaceAll("\\s+$", "");
            int spaces = text.length() - trimmed.length();
            if (!trimmed.isEmpty() && !trimmed.endsWith(",")) {
                drop = spaces;
                committed = ", " + committed;
            } else if (trimmed.endsWith(",") && spaces == 0) {
                committed = " " + committed;
            }
        } else {
            // A dictation that continues a sentence starts in lower case
            // ("Hello world" + "How are you" = "Hello world how are you"), one
            // that starts a sentence with a capital ("Hello. " + "and then"
            // = "Hello. And then").
            String after = field.textAfter(1);
            if (replaced.isEmpty()) {
                committed = TextRules.fitSentence(field.textBefore(100), committed,
                        capitalsField(), this::capitalizedDictionaryWords);
            } else {
                // In the place of some words, a name keeps its capital (Monday → Tuesday), and
                // no full stop comes where the text had none.
                committed = TextRules.fitReplaced(field.textBefore(100), replaced, committed, capitalsField(),
                        this::capitalizedDictionaryWords, this::isName);
                committed = TextRules.endReplaced(replaced, committed, field.textAfter(8)).trim() + " ";
            }
            // Apart from a word right before the cursor ("hello wor" + "Weather"
            // must not become "hello worWeather"), and no second space before what follows.
            committed = TextRules.apart(before, committed, after, !replaced.isEmpty());
        }
        String learnBefore = field.textBefore(120);
        String text = committed;
        int spaces = drop;
        // Speaking over words corrects them, as deleting them first would.
        if (!replaced.isEmpty() && outcomes.isTracking()) outcomes.onDelete(true, false);
        // Followed as a dictation, not counted as an edit of one (OutcomeTracker.start).
        editor.step(field, null, () -> {
            if (spaces > 0) field.deleteBefore(spaces);
            field.commit(text);
        });
        if (!FieldKind.isRawDictationField(info) && !FieldKind.isEmailField(info)) {
            wordKeys.dictated(field, learnBefore, committed, Languages.current(this));
        }
        return committed.length();
    }

    /**
     * A Big keys quick reply, cased for where it goes: a capital at the start
     * of a sentence ("Merci"), none inside one ("Oui merci"), the same rule as
     * a dictation that continues a sentence (I, PDF and dictionary words keep
     * theirs). After a space, unless it starts the text.
     */
    private void insertQuickReply(String reply) {
        TextField field = field();
        if (field == null) return;
        String before = field.textBefore(200);
        String text = TextRules.atSentenceStart(before) ? TextRules.capitalizeFirst(reply)
                : TextRules.continueSentence(before, reply, this::capitalizedDictionaryWords);
        boolean spaced = before.isEmpty() || Character.isWhitespace(before.charAt(before.length() - 1));
        commitKey(spaced ? text : " " + text, EditHistory.Kind.STEP);
    }

    /** Whether a word is a name (Tuesday, London), as the word list writes it; null if it can't tell. */
    private Boolean isName(String word) {
        WordSuggest list = words.list();
        return list == null ? null : list.isName(word);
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
        long now = SystemClock.elapsedRealtime();
        double recorded = voice.recordedSecs(now);
        if (!Double.isNaN(recorded)) e.put("rec_s", recorded);
        double waited = voice.waitedSecs(now);
        if (transcribed && !Double.isNaN(waited)) e.put("wait_s", waited);
        return e;
    }

    /** Records a dictation that ended without text (nothing heard, cancelled, error). */
    private void recordDictationEnd(Metrics.Result result, boolean transcribed) {
        Metrics.record(this, dictationEvent(result, transcribed).put("chars", 0).put("words", 0));
    }

    /**
     * Records a voice edit that ended before the model ran (cancelled, nothing
     * heard): the length of the text it was for, never the text.
     */
    private void recordVoiceEditEnd(Metrics.Result result, boolean transcribed, TextJob job) {
        Metrics.record(this, recordingEvent(Metrics.Type.VOICE_EDIT, result, transcribed)
                .length(job.original).put("nth", outcomes.voiceEditsSoFar() + 1));
    }

    /**
     * The field may have just emptied itself: an app clears its field after
     * sending (its own send button). Counts as a submit when the keyboard
     * didn't empty it.
     */
    private void checkFieldEmptied() {
        if (!outcomes.emptiedByApp()) return;
        TextField field = field();
        if (field == null) return;
        CharSequence before = field.before(1);
        CharSequence after = field.after(1);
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
        if (!isApp(pendingCommitApp)) return;
        TextField field = field();
        if (field != null) {
            int inserted = commitTranscribedText(field, pendingCommitText);
            pendingCommitText = null;
            if (pendingCommitEvent != null) outcomes.start(pendingCommitEvent, inserted);
            pendingCommitEvent = null;
        }
    }
    // Called from Rust: how loud it is, 0 to 1, about 20 times a second.
    public void onAudioLevel(float level) {
        mainHandler.post(() -> {
            voice.level(level, SystemClock.elapsedRealtime());
            if (bigKeys != null) bigKeys.setMicLevel(level);
        });
    }
}
