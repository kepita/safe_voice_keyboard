package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;

import androidx.appcompat.widget.AppCompatTextView;

/** A text key whose text shrinks to fit (long phrases, other languages). */
@SuppressLint("ViewConstructor")
final class FitTextView extends AppCompatTextView {
    /** Where a word may go on to the next line: a space with no width. */
    static final String BREAK = "\u200B";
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

    /**
     * Another text, another size: measured again. By itself a TextView of a
     * fixed width isn't when its new text is as high as the old one, and a
     * long word then keeps the size of the short one before it, cut off.
     */
    @Override
    protected void onTextChanged(CharSequence text, int start, int before, int after) {
        super.onTextChanged(text, start, before, after);
        requestLayout();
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

    /** Text that shrinks until it fits its key: whole words, on at most this many lines. */
    static float fitSize(CharSequence text, TextPaint paint, int width, int height,
                         float maxPx, float minPx, int maxLines) {
        if (text == null || text.length() == 0 || width <= 0) return maxPx;
        TextPaint p = new TextPaint(paint);
        for (float size = maxPx; size > minPx; size -= 1f) {
            p.setTextSize(size);
            boolean wordsFit = true;
            for (String w : text.toString().split("[\\s" + BREAK + "]+")) {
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
}
