package dev.notune.transcribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.color.MaterialColors;

import java.util.Locale;

/**
 * The strip above the keys that offers to add a fixed word to the
 * dictionary: « Ajouter « Gooiland » · français ? Entendu « Hoy land » »,
 * with Add and ✕ (Big keys: two big buttons, Add and No thanks). Typing goes
 * on underneath; it stays until answered, a new offer, or the keyboard
 * closing. Its context is the keyboard's (Big keys: their language).
 *
 * <p>It also asks other questions with two answers ({@link #ask}): a
 * dictation that came out in another language than yours.
 */
@android.annotation.SuppressLint("ViewConstructor")
final class FixOfferStrip extends LinearLayout {

    interface Listener {
        void onAdd(FixedWords.Offer offer);

        void onNo(FixedWords.Offer offer);
    }

    private static final long ADDED_SHOWN_MS = 2200;

    private final boolean big;
    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView text;
    private final LinearLayout buttons;
    private FixedWords.Offer offer;
    /** Told when the strip shows or goes (the keys make room for it). */
    private Runnable onShown;
    private TextView addButton;
    private View noButton;
    /** The answers of the question showing ({@link #ask}); null for an offer. */
    private Runnable onYes;
    private Runnable onNo;

    FixOfferStrip(Context ctx, boolean big, Listener listener) {
        super(ctx);
        this.big = big;
        dp = getResources().getDisplayMetrics().density;
        setOrientation(big ? VERTICAL : HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int p = Math.round((big ? 10 : 6) * dp);
        setPadding(Math.round(12 * dp), p, Math.round((big ? 12 : 4) * dp), p);
        setBackgroundColor(color(com.google.android.material.R.attr.colorPrimaryContainer));
        setClickable(true);
        setVisibility(GONE);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);

        text = new TextView(ctx);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, big ? 18 : 14);
        text.setTextColor(color(com.google.android.material.R.attr.colorOnPrimaryContainer));
        addView(text, big ? new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                : new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        buttons = new LinearLayout(ctx);
        buttons.setOrientation(HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams bp = big ? new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                : new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        if (big) bp.topMargin = Math.round(8 * dp);
        addView(buttons, bp);

        TextView add = button(getResources().getString(R.string.fix_offer_add),
                color(androidx.appcompat.R.attr.colorPrimary), color(com.google.android.material.R.attr.colorOnPrimary));
        add.setOnClickListener(v -> {
            if (onYes != null) {
                Runnable r = onYes;
                hide();
                r.run();
            } else if (offer != null) {
                listener.onAdd(offer);
            }
        });
        View no;
        if (big) {
            no = button(getResources().getString(R.string.fix_offer_no),
                    color(com.google.android.material.R.attr.colorSecondaryContainer),
                    color(com.google.android.material.R.attr.colorOnSecondaryContainer));
        } else {
            ImageView x = new ImageView(ctx);
            x.setImageResource(R.drawable.ic_close);
            x.setImageTintList(ColorStateList.valueOf(color(com.google.android.material.R.attr.colorOnPrimaryContainer)));
            x.setScaleType(ImageView.ScaleType.CENTER);
            x.setContentDescription(getResources().getString(R.string.fix_offer_no));
            x.setClickable(true);
            x.setFocusable(true);
            no = x;
        }
        no.setOnClickListener(v -> {
            Runnable r = onNo;
            FixedWords.Offer o = offer;
            hide();
            if (r != null) r.run();
            else if (o != null) listener.onNo(o);
        });
        addButton = add;
        noButton = no;
        if (big) {
            buttons.addView(add, new LayoutParams(0, Math.round(52 * dp), 1f));
            LayoutParams np = new LayoutParams(0, Math.round(52 * dp), 1f);
            np.setMarginStart(Math.round(10 * dp));
            buttons.addView(no, np);
        } else {
            LayoutParams ap = new LayoutParams(LayoutParams.WRAP_CONTENT, Math.round(36 * dp));
            ap.setMarginStart(Math.round(8 * dp));
            buttons.addView(add, ap);
            buttons.addView(no, new LayoutParams(Math.round(44 * dp), Math.round(44 * dp)));
        }
    }

    void setOnShown(Runnable r) {
        onShown = r;
    }

    /**
     * One row (the text, then Add and No on its right) in the suggestion
     * bar's place over the letters; else two lines over the Speak screen's
     * two top rows.
     */
    void setRow(boolean row) {
        if (!big) return;
        setOrientation(row ? HORIZONTAL : VERTICAL);
        int p = Math.round((row ? 4 : 10) * dp);
        setPadding(Math.round(12 * dp), p, Math.round((row ? 6 : 12) * dp), p);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, row ? 15 : 18);
        text.setMaxLines(row ? 2 : 4);
        text.setLayoutParams(row ? new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
                : new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        LayoutParams bp = row ? new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
                : new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        if (!row) bp.topMargin = Math.round(8 * dp);
        buttons.setLayoutParams(bp);
        int h = Math.round((row ? 44 : 52) * dp);
        LayoutParams ap = row ? new LayoutParams(Math.round(84 * dp), h) : new LayoutParams(0, h, 1f);
        if (row) ap.setMarginStart(Math.round(6 * dp));
        addButton.setLayoutParams(ap);
        LayoutParams np = row ? new LayoutParams(Math.round(84 * dp), h) : new LayoutParams(0, h, 1f);
        np.setMarginStart(Math.round((row ? 6 : 10) * dp));
        noButton.setLayoutParams(np);
        // In a row they are narrow: "Ajouter" broke in two.
        styleButtons(row ? 16 : 18, row ? 4 : 14);
    }

    /** Sideways, between the letters' two halves: the text over two small buttons. */
    void setColumn() {
        if (!big) return;
        setOrientation(VERTICAL);
        int p = Math.round(6 * dp);
        setPadding(p, p, p, p);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        text.setMaxLines(4);
        text.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        buttons.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        int h = Math.round(40 * dp);
        addButton.setLayoutParams(new LayoutParams(0, h, 1f));
        LayoutParams np = new LayoutParams(0, h, 1f);
        np.setMarginStart(p);
        noButton.setLayoutParams(np);
        styleButtons(13, 0);
    }

    /** The two answers' text size, in sp, and the room on its sides, in dp. */
    private void styleButtons(int sp, int side) {
        for (View b : new View[]{addButton, noButton}) {
            ((TextView) b).setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            int p = Math.round(side * dp);
            b.setPadding(p, 0, p, 0);
        }
    }

    @Override
    public void setVisibility(int visibility) {
        boolean changed = visibility != getVisibility();
        super.setVisibility(visibility);
        if (changed && onShown != null) onShown.run();
    }

    private TextView button(String label, int bg, int fg) {
        TextView b = new TextView(getContext());
        b.setText(label);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, big ? 18 : 14);
        b.setTextColor(fg);
        int p = Math.round(14 * dp);
        b.setPadding(p, 0, p, 0);
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius((big ? 14 : 10) * dp);
        shape.setColor(bg);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(
                color(androidx.appcompat.R.attr.colorControlHighlight)), shape, null));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    /** Offers a word: « Ajouter « word » · français ? » and how it was heard (or "as a word to keep"). */
    void show(FixedWords.Offer o) {
        handler.removeCallbacksAndMessages(null);
        endQuestion();
        offer = o;
        Locale locale = getResources().getConfiguration().getLocales().get(0);
        SpannableStringBuilder s = new SpannableStringBuilder();
        String title = getResources().getString(o.known ? R.string.fix_offer_title_known
                : R.string.fix_offer_title, o.word, FixedWords.languageName(o.language, locale));
        s.append(title);
        int at = title.indexOf(o.word);
        if (at >= 0) s.setSpan(new StyleSpan(Typeface.BOLD), at, at + o.word.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.append('\n');
        int small = s.length();
        s.append(o.heard.isEmpty() ? getResources().getString(R.string.fix_offer_keep)
                : getResources().getString(R.string.fix_offer_heard, o.heard));
        s.setSpan(new android.text.style.RelativeSizeSpan(0.85f), small, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setText(s);
        text.setTextColor(color(com.google.android.material.R.attr.colorOnPrimaryContainer));
        buttons.setVisibility(VISIBLE);
        setBackgroundColor(color(com.google.android.material.R.attr.colorPrimaryContainer));
        setVisibility(VISIBLE);
    }

    /**
     * "✔ « word » added to your words" (or, for a new heard-as spelling of a
     * word there already, "✔ « heard » will now be written « word »"), then
     * the strip goes.
     */
    void showAdded(FixedWords.Offer o) {
        offer = null;
        endQuestion();
        text.setText(o.known ? getResources().getString(R.string.fix_offer_added_known, o.word, o.heard)
                : getResources().getString(R.string.fix_offer_added, o.word));
        text.setTextColor(color(com.google.android.material.R.attr.colorOnTertiaryContainer));
        buttons.setVisibility(GONE);
        setBackgroundColor(color(com.google.android.material.R.attr.colorTertiaryContainer));
        setVisibility(VISIBLE);
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(this::hide, ADDED_SHOWN_MS);
    }

    void hide() {
        handler.removeCallbacksAndMessages(null);
        offer = null;
        endQuestion();
        setVisibility(GONE);
    }

    /**
     * Asks a question with two answers in the offer's place: {@code yes} on
     * the first button, {@code no} on the second (or the ✕). It stays until
     * answered, or until something else takes the strip (then neither runs).
     */
    void ask(CharSequence message, String yes, String no, Runnable onYes, Runnable onNo) {
        handler.removeCallbacksAndMessages(null);
        offer = null;
        this.onYes = onYes;
        this.onNo = onNo;
        text.setText(message);
        text.setTextColor(color(com.google.android.material.R.attr.colorOnPrimaryContainer));
        addButton.setText(yes);
        if (noButton instanceof TextView) ((TextView) noButton).setText(no);
        noButton.setContentDescription(no);
        buttons.setVisibility(VISIBLE);
        setBackgroundColor(color(com.google.android.material.R.attr.colorPrimaryContainer));
        setVisibility(VISIBLE);
    }

    /** Back to the offer's buttons. */
    private void endQuestion() {
        if (onYes == null && onNo == null) return;
        onYes = null;
        onNo = null;
        addButton.setText(getResources().getString(R.string.fix_offer_add));
        String no = getResources().getString(R.string.fix_offer_no);
        if (noButton instanceof TextView) ((TextView) noButton).setText(no);
        noButton.setContentDescription(no);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacksAndMessages(null);
    }

    private int color(int attr) {
        return MaterialColors.getColor(this, attr);
    }
}
