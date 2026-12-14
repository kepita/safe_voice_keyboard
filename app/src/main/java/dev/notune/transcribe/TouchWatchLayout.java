package dev.notune.transcribe;

import android.content.Context;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;

/**
 * The voice keyboard's root: a vertical LinearLayout that
 * <ul>
 * <li>tells a listener about every touch on it before its children handle it
 * (the Auto Fix A/B panel closes on a touch outside it);</li>
 * <li>leaves no dead space between keys: a touch in a gap between keys, or in
 * the keyboard's edge padding, goes to the nearest key within reach, as if
 * the finger were on its edge. Taps, long presses and key repeat work the
 * same there.</li>
 * </ul>
 */
public class TouchWatchLayout extends LinearLayout {

    interface Listener {
        void onTouch(MotionEvent event);
    }

    /** How far from a key a touch in a gap still reaches it (covers the edge padding). */
    private static final float REACH_DP = 20f;

    private Listener listener;
    /** The key a gesture that started in a gap goes to; null otherwise. */
    private View redirect;
    private int redirectPointer;
    private final Rect rect = new Rect();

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

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            redirect = null;
            if (!touchesSomething(this, e.getX(), e.getY())) {
                View key = nearestKey(e.getX(), e.getY());
                if (key != null) {
                    redirect = key;
                    redirectPointer = e.getPointerId(0);
                }
            }
        }
        if (redirect == null) return super.dispatchTouchEvent(e);
        if (listener != null) listener.onTouch(e);
        // Only the finger that started the gesture: others are ignored meanwhile.
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                || action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            forward(e, action);
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) redirect = null;
        return true;
    }

    /** The event, moved onto the key (the nearest point of it) in its own coordinates. */
    private void forward(MotionEvent e, int action) {
        View key = redirect;
        int index = e.findPointerIndex(redirectPointer);
        if (index < 0) return;
        if (!rectOf(key)) {
            // The key went away (its layout changed): end the gesture there.
            action = MotionEvent.ACTION_CANCEL;
        }
        float x = Math.max(rect.left, Math.min(rect.right - 1, e.getX(index))) - rect.left;
        float y = Math.max(rect.top, Math.min(rect.bottom - 1, e.getY(index))) - rect.top;
        MotionEvent moved = MotionEvent.obtain(e.getDownTime(), e.getEventTime(), action, x, y,
                e.getMetaState());
        moved.setSource(e.getSource());
        key.dispatchTouchEvent(moved);
        moved.recycle();
    }

    /** True if a key, a panel or a scrolling list is under the point: the touch goes there. */
    private boolean touchesSomething(ViewGroup group, float x, float y) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != VISIBLE || !rectOf(child) || !rect.contains((int) x, (int) y)) {
                continue;
            }
            if (child.isClickable() || child.isLongClickable() || child instanceof ScrollView) return true;
            if (child instanceof ViewGroup && touchesSomething((ViewGroup) child, x, y)) return true;
        }
        return false;
    }

    /** The nearest enabled, shown key within reach of the point, or null. */
    private View nearestKey(float x, float y) {
        float reach = REACH_DP * getResources().getDisplayMetrics().density;
        View[] best = {null};
        float[] bestDistance = {reach * reach};
        findNearest(this, x, y, best, bestDistance);
        return best[0];
    }

    private void findNearest(ViewGroup group, float x, float y, View[] best, float[] bestDistance) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != VISIBLE) continue;
            if (child.isClickable() && child.isEnabled()) {
                if (!rectOf(child)) continue;
                float dx = Math.max(0, Math.max(rect.left - x, x - rect.right));
                float dy = Math.max(0, Math.max(rect.top - y, y - rect.bottom));
                float d = dx * dx + dy * dy;
                if (d < bestDistance[0]) {
                    bestDistance[0] = d;
                    best[0] = child;
                }
            } else if (child instanceof ViewGroup) {
                findNearest((ViewGroup) child, x, y, best, bestDistance);
            }
        }
    }

    /** Puts a descendant's bounds, in this layout's coordinates, in {@link #rect}. */
    private boolean rectOf(View v) {
        if (!v.isAttachedToWindow() || v.getWidth() == 0 || v.getHeight() == 0) return false;
        rect.set(0, 0, v.getWidth(), v.getHeight());
        try {
            offsetDescendantRectToMyCoords(v, rect);
            return true;
        } catch (IllegalArgumentException notADescendant) {
            return false;
        }
    }
}
