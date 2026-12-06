package dev.notune.transcribe;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.LinearLayout;

/**
 * A vertical LinearLayout that tells a listener about every touch on it
 * before its children handle it (it never takes the touch itself). The voice
 * keyboard's root uses it to close the voice edit panel on any key tap.
 */
public class TouchWatchLayout extends LinearLayout {

    interface Listener {
        void onTouch(MotionEvent event);
    }

    private Listener listener;

    public TouchWatchLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setTouchListener(Listener listener) {
        this.listener = listener;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (listener != null) listener.onTouch(event);
        return false;
    }
}
