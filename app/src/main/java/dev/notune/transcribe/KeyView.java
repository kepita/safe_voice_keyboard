package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.content.res.AppCompatResources;

/** A key with an icon over its name, a smaller line under it, and an optional spinner. */
@SuppressLint("ViewConstructor")
final class KeyView extends LinearLayout {
    final ImageView icon;
    final ProgressBar spinner;
    final TextView label;
    final TextView note;
    private final KeyStyle style;
    private final float dp;
    private final float maxLabelPx;

    KeyView(Context c, KeyStyle style, float maxLabelPx) {
        super(c);
        this.style = style;
        dp = style.dp;
        this.maxLabelPx = maxLabelPx;
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        int p = Math.round((style.sideways ? 2 : 4) * dp);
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
        label.setText(breakable(text));
        label.setVisibility(text == null || text.length() == 0 ? GONE : VISIBLE);
        note.setText(noteText);
        note.setVisibility(noteText == null || noteText.length() == 0 ? GONE : VISIBLE);
        if (getContentDescription() == null || iconRes != 0) setContentDescription(text);
        requestLayout();
    }

    /** Sideways the keys are narrow: "Presse-papiers" may go on two lines, after its hyphen. */
    private CharSequence breakable(CharSequence text) {
        return style.sideways && text != null && text.length() > 2
                ? text.toString().replace("-", "-" + FitTextView.BREAK) : text;
    }

    void setLabel(CharSequence text) {
        label.setText(breakable(text));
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

    float level() {
        return level;
    }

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
            cornerPaint.setColor(style.quietText());
        }
        setWillNotDraw(false);
        invalidate();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (level >= 0 && icon.getVisibility() == VISIBLE && icon.getWidth() > 0) {
            // Behind the icon: louder, bigger, up to most of the key. The
            // square root makes quiet speech show too.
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
        // Sideways there is room for a bigger one.
        int iconPx = Math.round(Math.min(32 * dp, Math.max(18 * dp, h * (style.sideways ? 0.46f : 0.32f))));
        sizeIcon(icon, iconPx);
        sizeIcon(spinner, iconPx);
        boolean hasIcon = icon.getVisibility() == VISIBLE || spinner.getVisibility() == VISIBLE;
        boolean hasNote = note.getVisibility() == VISIBLE;
        int room = h - (hasIcon ? iconPx : 0) - Math.round(4 * dp);
        float labelMax = Math.min(maxLabelPx, (hasNote ? room * 0.45f : room) / 1.25f);
        float min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.sideways ? 8 : 9,
                getResources().getDisplayMetrics());
        float size = FitTextView.fitSize(label.getText(), label.getPaint(), w,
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
