package dev.notune.transcribe;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.content.res.AppCompatResources;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.CircularProgressIndicator;

import java.util.Locale;

/**
 * Auto Fix A/B (developer mode): both answers over the keys, in the voice edit
 * panel's place and look. Each card shows its answer (about four lines, then
 * Show all) and the model's time without loading; a waiting card counts up.
 * The cards show the final text, as it would go into the field. Tapping a
 * ready card puts it in the field. The panel stays until a card is picked, or
 * a touch elsewhere on the keyboard closes it (picking neither). When both
 * answers are the same, one card shows both times; when both are the text as
 * it already is, one grey card says so, with nothing to pick.
 * <p>
 * Big keys has its own panel, over the whole speak screen, with larger text
 * and a Neither key at the end, since there's no "elsewhere" to tap.
 */
final class AbPanel implements AbView {

    interface Listener {
        /** A ready card was tapped: {@code b} false for A. */
        void onPick(boolean b);

        /** Closed without a pick (a touch elsewhere, or the keyboard hidden). */
        void onClose();
    }

    private static final int COLLAPSED_LINES = 4;
    private static final int COLLAPSED_LINES_BIG = 6;
    /** Big keys: text this much larger. */
    private static final float BIG_TEXT = 1.3f;
    private static final int COLOR_A = 0xFF4FB3A9;
    private static final int COLOR_B = 0xFFE0A43A;
    private static final int COLOR_NONE = 0xFF5C5C68;
    private static final int ON_NONE = 0xFFE4E1E9;
    private static final float DIMMED = 0.6f;
    private static final long APPLIED_SHOWN_MS = 2500;

    private final View panel;
    private final ScrollView scroll;
    private final LinearLayout content;
    private final Listener listener;
    private final boolean big;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int[] onScreen = new int[2];

    private final Card cardA = new Card(false);
    private final Card cardB = new Card(true);
    private TextView title;
    private CircularProgressIndicator spinner;
    private TextView hint;
    /** True from {@link #show} until a pick or a close: closing then means "neither". */
    private boolean choosing;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            cardA.tick();
            cardB.tick();
            if (choosing) handler.postDelayed(this, 1000);
        }
    };

    /** {@code big}: larger text and a Neither key (see the class comment). */
    AbPanel(ScrollView scroll, LinearLayout content, boolean big, Listener listener) {
        this.listener = listener;
        this.big = big;
        this.scroll = scroll;
        this.panel = scroll;
        this.content = content;
        panel.setClipToOutline(true);
    }

    /** Transcription A/B: the texts come from speech models, named on their cards. */
    private boolean transcription;
    private String nameA, nameB;

    /**
     * What the panel compares: Auto Fix's two instructions (the default), or
     * two speech models' transcriptions, {@code nameA} and {@code nameB} on
     * their cards. Set before {@link #show}.
     */
    @Override
    public void use(boolean transcription, String nameA, String nameB) {
        this.transcription = transcription;
        this.nameA = nameA;
        this.nameB = nameB;
    }

    private String name(boolean b) {
        String n = b ? nameB : nameA;
        if (transcription && n != null) return n;
        return panel.getContext().getString(b ? R.string.ab_label_b : R.string.ab_label_a);
    }

    /** The model starts on A; B waits for it. */
    @Override
    public void show() {
        handler.removeCallbacksAndMessages(null);
        Context ctx = panel.getContext();
        content.removeAllViews();
        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        spinner = new CircularProgressIndicator(ctx);
        spinner.setIndeterminate(true);
        spinner.setIndicatorSize(dp(14));
        spinner.setTrackThickness(dp(2));
        spinner.setIndicatorColor(onPanel());
        header.addView(spinner);
        title = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, onPanel());
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        titleParams.setMarginStart(dp(8));
        header.addView(title, titleParams);
        content.addView(header);
        content.addView(cardA.build(ctx));
        content.addView(cardB.build(ctx));
        hint = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_BodySmall, onPanel());
        hint.setAlpha(0.8f);
        hint.setText(big ? R.string.ab_hint_big : R.string.ab_hint);
        hint.setPadding(0, dp(6), 0, 0);
        content.addView(hint);
        if (big) {
            // Nothing else to tap on Big keys: Neither closes it without a pick.
            TextView neither = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge,
                    MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSurface));
            neither.setText(R.string.ab_neither);
            neither.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(14));
            bg.setColor(MaterialColors.getColor(panel,
                    com.google.android.material.R.attr.colorSurfaceContainerHigh));
            neither.setBackground(bg);
            neither.setClickable(true);
            neither.setFocusable(true);
            neither.setOnClickListener(v -> hide());
            LinearLayout.LayoutParams neitherParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
            neitherParams.topMargin = dp(8);
            content.addView(neither, neitherParams);
        }
        cardA.waitFrom(SystemClock.elapsedRealtime());
        cardB.waitFrom(0);
        choosing = true;
        updateTitle();
        scroll.scrollTo(0, 0);
        panel.setVisibility(View.VISIBLE);
        handler.postDelayed(tick, 1000);
    }

    /**
     * An answer arrived: its final text and the model's time, or null text if
     * there is none. {@code noChange}: the text is the field's text as it is.
     */
    @Override
    public void setResult(boolean b, String answer, double secs, boolean noChange) {
        if (!choosing) return;
        Card card = b ? cardB : cardA;
        if (answer == null || answer.trim().isEmpty()) card.failed();
        else card.ready(answer.trim(), secs, noChange);
        if (!b) cardB.waitFrom(SystemClock.elapsedRealtime());
        updateTitle();
    }

    /** A and B wrote the same final text: one card, both times; tapping it picks it. */
    @Override
    public void showSame(double secsA, double secsB) {
        if (!choosing) return;
        Context ctx = panel.getContext();
        cardB.view.setVisibility(View.GONE);
        cardA.merge(ctx.getString(R.string.ab_same_label, secs(secsA), secs(secsB)), false);
        title.setText(transcription ? R.string.tab_title_same : R.string.ab_title_same);
        hint.setText(transcription ? R.string.tab_hint_same : R.string.ab_hint_same);
    }

    /**
     * A and B both left the text as it is: one grey card with both times and
     * Close. Nothing to pick, so closing it isn't "neither".
     */
    @Override
    public void showNoEdit(double secsA, double secsB) {
        if (!choosing) return;
        choosing = false;
        handler.removeCallbacksAndMessages(null);
        Context ctx = panel.getContext();
        cardB.view.setVisibility(View.GONE);
        cardA.merge(ctx.getString(R.string.ab_no_edit_label, secs(secsA), secs(secsB)), true);
        spinner.setVisibility(View.GONE);
        title.setText(R.string.ab_title_no_edit);
        hint.setVisibility(View.GONE);
    }

    /** The picked answer went into the field: say so briefly, then close. */
    @Override
    public void showApplied(boolean b, boolean same) {
        Context ctx = panel.getContext();
        if (transcription) {
            showBriefly(ctx.getString(R.string.tab_applied, same ? nameA : name(b)));
            return;
        }
        showBriefly(same ? ctx.getString(R.string.ab_same_applied)
                : ctx.getString(R.string.ab_applied, b ? "B" : "A"));
    }

    /** A "No change" card was picked: the field keeps its text. */
    @Override
    public void showKept(boolean b) {
        showBriefly(panel.getContext().getString(R.string.ab_kept, b ? "B" : "A"));
    }

    private void showBriefly(String message) {
        choosing = false;
        handler.removeCallbacksAndMessages(null);
        showMessage(message);
        handler.postDelayed(this::hide, APPLIED_SHOWN_MS);
    }

    /** The field changed while the model worked: nothing was put in. Stays until the next touch. */
    @Override
    public void showChanged() {
        choosing = false;
        handler.removeCallbacksAndMessages(null);
        showMessage(panel.getContext().getString(R.string.ab_changed));
    }

    @Override
    public void hide() {
        handler.removeCallbacksAndMessages(null);
        boolean wasChoosing = choosing;
        choosing = false;
        panel.setVisibility(View.GONE);
        if (wasChoosing) listener.onClose();
    }

    boolean isShown() {
        return panel.getVisibility() == View.VISIBLE;
    }

    /** A touch started somewhere on the keyboard (screen coordinates): outside the panel closes it. */
    void onKeyboardTouch(MotionEvent e) {
        if (!isShown() || e.getActionMasked() != MotionEvent.ACTION_DOWN) return;
        panel.getLocationOnScreen(onScreen);
        float x = e.getRawX() - onScreen[0], y = e.getRawY() - onScreen[1];
        if (x < 0 || y < 0 || x >= panel.getWidth() || y >= panel.getHeight()) hide();
    }

    private void showMessage(String message) {
        content.removeAllViews();
        TextView view = text(panel.getContext(),
                com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, onPanel());
        view.setText(message);
        // Like the voice edit panel's message: a tap on it closes it.
        view.setOnClickListener(v -> hide());
        content.addView(view, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void updateTitle() {
        if (title == null) return;
        boolean aWaiting = cardA.waiting(), bWaiting = cardB.waiting();
        spinner.setVisibility(aWaiting || bWaiting ? View.VISIBLE : View.GONE);
        if (aWaiting || bWaiting) {
            title.setText(panel.getContext().getString(transcription ? R.string.tab_title_writing
                    : R.string.ab_title_writing, aWaiting ? "A" : "B"));
        } else {
            title.setText(transcription ? R.string.tab_title_choose : R.string.ab_title_choose);
        }
    }

    private static String secs(double secs) {
        return Double.isNaN(secs) ? "–" : String.format(Locale.ROOT, "%.1f s", secs);
    }

    private int onPanel() {
        return MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSecondaryContainer);
    }

    private TextView text(Context ctx, int appearance, int color) {
        TextView t = new TextView(ctx);
        t.setTextAppearance(appearance);
        t.setTextColor(color);
        if (big) t.setTextSize(TypedValue.COMPLEX_UNIT_PX, t.getTextSize() * BIG_TEXT);
        return t;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                panel.getResources().getDisplayMetrics()));
    }

    /** One answer's card. */
    private final class Card {
        private final boolean b;
        private LinearLayout view;
        private TextView badge;
        private TextView badgeB;
        private TextView label;
        private TextView note;
        private TextView close;
        private TextView body;
        private LinearLayout more;
        private TextView words;
        private TextView toggle;
        /** Waiting since this time (elapsedRealtime), 0 = queued, -1 = done. */
        private long since;
        private boolean ready;
        private boolean expanded;

        Card(boolean b) {
            this.b = b;
        }

        View build(Context ctx) {
            since = 0;
            ready = false;
            expanded = false;
            view = new LinearLayout(ctx);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(dp(10), dp(8), dp(10), dp(8));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(MaterialColors.getColor(panel,
                    com.google.android.material.R.attr.colorSurfaceContainerHighest));
            view.setBackground(bg);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(6);
            view.setLayoutParams(params);

            LinearLayout tag = new LinearLayout(ctx);
            tag.setGravity(Gravity.CENTER_VERTICAL);
            badge = badge(ctx, b);
            tag.addView(badge, new LinearLayout.LayoutParams(dp(18), dp(18)));
            // B's badge next to A's, for the one card of a same answer or no edit.
            badgeB = badge(ctx, true);
            LinearLayout.LayoutParams badgeBParams = new LinearLayout.LayoutParams(dp(18), dp(18));
            badgeBParams.setMarginStart(dp(3));
            badgeB.setVisibility(View.GONE);
            tag.addView(badgeB, badgeBParams);
            label = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelMedium,
                    MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSurfaceVariant));
            label.setSingleLine(true);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelParams.setMarginStart(dp(6));
            tag.addView(label, labelParams);
            view.addView(tag);

            body = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
                    MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSurface));
            body.setPadding(0, dp(4), 0, 0);
            body.setVisibility(View.GONE);
            view.addView(body);

            more = new LinearLayout(ctx);
            more.setGravity(Gravity.CENTER_VERTICAL);
            more.setPadding(0, dp(2), 0, 0);
            words = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelSmall,
                    MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSurfaceVariant));
            more.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            toggle = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge,
                    MaterialColors.getColor(panel, androidx.appcompat.R.attr.colorPrimary));
            toggle.setPadding(dp(8), dp(6), dp(8), dp(6));
            toggle.setOnClickListener(v -> setExpanded(!expanded));
            more.addView(toggle);
            more.setVisibility(View.GONE);
            view.addView(more);

            note = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelSmall,
                    MaterialColors.getColor(panel, com.google.android.material.R.attr.colorOnSurfaceVariant));
            note.setPadding(0, dp(4), 0, 0);
            note.setVisibility(View.GONE);
            view.addView(note);

            close = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelLarge,
                    MaterialColors.getColor(panel, androidx.appcompat.R.attr.colorPrimary));
            close.setText(R.string.ab_close);
            close.setPadding(dp(10), dp(6), dp(10), dp(6));
            close.setOnClickListener(v -> hide());
            close.setVisibility(View.GONE);
            LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            closeParams.gravity = Gravity.END;
            view.addView(close, closeParams);

            view.setOnClickListener(v -> {
                if (ready && choosing) {
                    choosing = false;
                    handler.removeCallbacksAndMessages(null);
                    listener.onPick(b);
                }
            });
            view.setClickable(false);
            return view;
        }

        boolean waiting() {
            return since >= 0 && !ready;
        }

        void waitFrom(long time) {
            if (ready || since < 0) return;
            since = time;
            tick();
        }

        void tick() {
            if (label == null || ready || since < 0) return;
            Context ctx = panel.getContext();
            String name = name(b);
            String state = since == 0 ? ctx.getString(R.string.ab_waiting)
                    : ctx.getString(R.string.ab_writing, (SystemClock.elapsedRealtime() - since) / 1000);
            label.setText(ctx.getString(R.string.ab_card_label, name, state));
        }

        private TextView badge(Context ctx, boolean forB) {
            TextView t = text(ctx, com.google.android.material.R.style.TextAppearance_Material3_LabelMedium,
                    0xFF111111);
            t.setText(forB ? "B" : "A");
            t.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(5));
            bg.setColor(forB ? COLOR_B : COLOR_A);
            t.setBackground(bg);
            return t;
        }

        private void grey(TextView t) {
            ((GradientDrawable) t.getBackground()).setColor(COLOR_NONE);
            t.setTextColor(ON_NONE);
        }

        void ready(String answer, double secs, boolean noChange) {
            ready = true;
            since = -1;
            Context ctx = panel.getContext();
            label.setText(ctx.getString(R.string.ab_card_label,
                    noChange ? ctx.getString(R.string.ab_no_change_label) : name(b),
                    secs(secs)));
            if (noChange) {
                grey(badge);
                body.setAlpha(DIMMED);
                note.setText(R.string.ab_no_change_detail);
                note.setVisibility(View.VISIBLE);
            }
            body.setText(answer);
            body.setVisibility(View.VISIBLE);
            words.setText(ctx.getResources().getQuantityString(R.plurals.ab_words,
                    Metrics.words(answer), Metrics.words(answer)));
            setExpanded(false);
            // Show all only when four lines don't hold it.
            body.post(() -> {
                Layout layout = body.getLayout();
                boolean cut = layout != null && layout.getLineCount() > 0
                        && layout.getEllipsisCount(layout.getLineCount() - 1) > 0;
                more.setVisibility(cut || expanded ? View.VISIBLE : View.GONE);
            });
            view.setClickable(true);
            view.setFocusable(true);
            TypedValue ripple = new TypedValue();
            ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            view.setForeground(AppCompatResources.getDrawable(ctx, ripple.resourceId));
        }

        /**
         * Becomes the one card for both: both badges and {@code text} as its
         * label. {@code none}: no edit, greyed, with Close and nothing to pick.
         */
        void merge(String text, boolean none) {
            label.setText(text);
            badgeB.setVisibility(View.VISIBLE);
            if (!none) {
                // A was perhaps "No change" alone; together they're the same answer.
                ((GradientDrawable) badge.getBackground()).setColor(COLOR_A);
                badge.setTextColor(0xFF111111);
                body.setAlpha(1f);
                note.setVisibility(View.GONE);
                return;
            }
            grey(badge);
            grey(badgeB);
            body.setAlpha(DIMMED);
            note.setText(R.string.ab_no_edit_detail);
            note.setVisibility(View.VISIBLE);
            close.setVisibility(View.VISIBLE);
            ready = false;
            view.setClickable(false);
            view.setFocusable(false);
            view.setForeground(null);
        }

        void failed() {
            ready = false;
            since = -1;
            Context ctx = panel.getContext();
            label.setText(ctx.getString(R.string.ab_card_label, name(b), ctx.getString(R.string.ab_failed)));
        }

        private void setExpanded(boolean on) {
            expanded = on;
            body.setMaxLines(on ? Integer.MAX_VALUE : big ? COLLAPSED_LINES_BIG : COLLAPSED_LINES);
            body.setEllipsize(on ? null : TextUtils.TruncateAt.END);
            toggle.setText(on ? R.string.ab_show_less : R.string.ab_show_all);
        }
    }
}
