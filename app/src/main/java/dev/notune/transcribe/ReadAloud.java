package dev.notune.transcribe;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.inputmethod.ExtractedText;
import android.view.inputmethod.ExtractedTextRequest;
import android.view.inputmethod.InputConnection;

import java.util.Locale;
import java.util.function.Supplier;

/**
 * Reads the field's text aloud with the phone's own voice (TextToSpeech,
 * offline), underlining each word as it is read, the way the text being
 * typed is underlined. Used by the Read keys of both keyboards. Nothing is
 * kept: the text goes to the phone's speech engine and nowhere else.
 */
final class ReadAloud {

    interface Listener {
        /** Reading started (or is about to) or ended. */
        void onReading(boolean reading);

        /** Nothing was read: "Nothing to read" or "No voice". */
        void onMessage(int stringRes);
    }

    private final Context context;
    private final Supplier<InputConnection> connection;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Locale locale;
    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean reading;
    private boolean pending;
    /** Where the read text starts in the field, to mark the word being read; -1: unknown. */
    private int base = -1;
    private String text;

    ReadAloud(Context context, Locale locale, Supplier<InputConnection> connection, Listener listener) {
        this.context = context.getApplicationContext();
        this.locale = locale;
        this.connection = connection;
        this.listener = listener;
    }

    /** The language of the voice; it applies from the next reading. */
    void setLocale(Locale locale) {
        this.locale = locale;
        if (tts != null && ttsReady) tts.setLanguage(locale);
    }

    boolean isReading() {
        return reading || pending;
    }

    /** Reads the field, or stops reading. */
    void toggle() {
        if (isReading()) {
            stop();
            return;
        }
        InputConnection ic = connection.get();
        if (ic == null) return;
        String found;
        int start = -1;
        ExtractedText et = ic.getExtractedText(new ExtractedTextRequest(), 0);
        if (et != null && et.text != null) {
            found = et.text.toString();
            start = et.startOffset;
        } else {
            CharSequence before = ic.getTextBeforeCursor(100000, 0);
            CharSequence after = ic.getTextAfterCursor(100000, 0);
            found = (before == null ? "" : before.toString()) + (after == null ? "" : after.toString());
        }
        if (found.trim().isEmpty()) {
            listener.onMessage(R.string.big_read_nothing);
            return;
        }
        int max = TextToSpeech.getMaxSpeechInputLength();
        if (found.length() > max) found = found.substring(0, max);
        text = found;
        base = start;
        if (tts == null) {
            pending = true;
            listener.onReading(true);
            tts = new TextToSpeech(context, status -> handler.post(() -> {
                ttsReady = status == TextToSpeech.SUCCESS && tts != null;
                if (!ttsReady) {
                    boolean wanted = pending;
                    pending = false;
                    if (wanted) {
                        listener.onReading(false);
                        listener.onMessage(R.string.big_read_unavailable);
                    }
                    return;
                }
                tts.setLanguage(locale);
                tts.setOnUtteranceProgressListener(new Progress());
                if (pending) {
                    pending = false;
                    speak();
                }
            }));
        } else if (ttsReady) {
            speak();
        } else {
            listener.onMessage(R.string.big_read_unavailable);
        }
    }

    private void speak() {
        reading = true;
        listener.onReading(true);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "read_aloud") != TextToSpeech.SUCCESS) {
            reading = false;
            listener.onReading(false);
            listener.onMessage(R.string.big_read_unavailable);
        }
    }

    private final class Progress extends UtteranceProgressListener {
        @Override
        public void onStart(String utteranceId) { }

        @Override
        public void onDone(String utteranceId) {
            handler.post(ReadAloud.this::ended);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onError(String utteranceId) {
            handler.post(ReadAloud.this::ended);
        }

        @Override
        public void onRangeStart(String utteranceId, int start, int end, int frame) {
            handler.post(() -> mark(start, end));
        }
    }

    /** Underlines the word being read. */
    private void mark(int start, int end) {
        if (!reading || base < 0) return;
        InputConnection ic = connection.get();
        if (ic != null) ic.setComposingRegion(base + start, base + end);
    }

    private void ended() {
        if (!reading) return;
        reading = false;
        unmark();
        listener.onReading(false);
    }

    private void unmark() {
        if (base < 0) return;
        InputConnection ic = connection.get();
        if (ic != null) ic.finishComposingText();
    }

    /** Stops reading (any key does). */
    void stop() {
        boolean wasPending = pending;
        pending = false;
        if (!reading) {
            if (wasPending) listener.onReading(false);
            return;
        }
        reading = false;
        if (tts != null) tts.stop();
        unmark();
        listener.onReading(false);
    }

    /** Stops, and releases the speech engine. */
    void shutdown() {
        stop();
        handler.removeCallbacksAndMessages(null);
        if (tts != null) {
            tts.shutdown();
            tts = null;
            ttsReady = false;
        }
    }
}
