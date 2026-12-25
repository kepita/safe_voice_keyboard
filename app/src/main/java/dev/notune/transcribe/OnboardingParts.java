package dev.notune.transcribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.progressindicator.LinearProgressIndicator;

/** What the first start's steps are made of: titles, text, notes, cards and buttons, in big type. */
abstract class OnboardingParts {
    private final Context ctx;
    /** The column the step shown is built in. */
    final LinearLayout content;

    OnboardingParts(LinearLayout content) {
        this.content = content;
        ctx = content.getContext();
    }

    final int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    final int color(int attr) {
        return MaterialColors.getColor(content, attr);
    }

    /** A size in bytes, in words ("740 MB"); nothing for an unknown one. */
    final String size(long bytes) {
        return bytes > 0 ? Formatter.formatShortFileSize(ctx, bytes) : "";
    }

    // --- Putting them on the screen -----------------------------------------------------

    final void add(View v) {
        add(v, 16);
    }

    final void add(View v, int topDp) {
        LinearLayout.LayoutParams lp = v.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) v.getLayoutParams() : match();
        lp.topMargin = content.getChildCount() == 0 ? 0 : dp(topDp);
        content.addView(v, lp);
    }

    final LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    final LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    final LinearLayout.LayoutParams marginTop(LinearLayout.LayoutParams lp, int dp) {
        lp.topMargin = dp(dp);
        return lp;
    }

    // --- Text ---------------------------------------------------------------------------

    final TextView text(int id, int sp) {
        return text(ctx.getString(id), sp);
    }

    final TextView text(CharSequence s, int sp) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color(com.google.android.material.R.attr.colorOnSurface));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    final TextView title(int id, int sp) {
        return title(ctx.getString(id), sp);
    }

    final TextView title(String s, int sp) {
        TextView t = text(s, sp);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        ViewCompat.setAccessibilityHeading(t, true);
        return t;
    }

    final TextView body(int id, int sp) {
        return body(ctx.getString(id), sp);
    }

    final TextView body(String s, int sp) {
        TextView t = text(s, sp);
        t.setTextColor(color(com.google.android.material.R.attr.colorOnSurfaceVariant));
        return t;
    }

    final TextView note(int id) {
        return note(ctx.getString(id));
    }

    final TextView note(String s) {
        return body(s, 15);
    }

    final TextView warning(int id) {
        return warning(ctx.getString(id));
    }

    final TextView warning(String s) {
        TextView t = text(s, 16);
        t.setTextColor(color(androidx.appcompat.R.attr.colorError));
        return t;
    }

    final TextView callout(int id, boolean ok) {
        return callout(ctx.getString(id), ok);
    }

    final TextView callout(String s, boolean ok) {
        TextView t = text(s, 16);
        t.setBackgroundResource(R.drawable.bg_callout);
        t.setTextColor(color(com.google.android.material.R.attr.colorOnSecondaryContainer));
        t.setPadding(dp(16), dp(14), dp(16), dp(14));
        if (ok) {
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check_circle, 0, 0, 0);
            t.setCompoundDrawablePadding(dp(12));
            TextViewCompat.setCompoundDrawableTintList(t,
                    ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_ok)));
        }
        return t;
    }

    final TextView okRow(int id) {
        return okRow(ctx.getString(id));
    }

    final TextView okRow(String s) {
        TextView t = text(s, 17);
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_check_circle, 0, 0, 0);
        t.setCompoundDrawablePadding(dp(12));
        TextViewCompat.setCompoundDrawableTintList(t,
                ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_ok)));
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    final TextView tip(int id) {
        return tip(ctx.getString(id));
    }

    final TextView tip(String s) {
        TextView t = text(s, 17);
        t.setBackgroundResource(R.drawable.bg_callout);
        t.setTextColor(color(com.google.android.material.R.attr.colorOnSecondaryContainer));
        t.setPadding(dp(16), dp(14), dp(16), dp(14));
        return t;
    }

    // --- Icons, cards, buttons ----------------------------------------------------------

    final ImageView roundIcon(int res) {
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(res);
        icon.setColorFilter(color(androidx.appcompat.R.attr.colorPrimary));
        icon.setBackgroundResource(R.drawable.bg_round_tonal);
        int pad = dp(20);
        icon.setPadding(pad, pad, pad, pad);
        icon.setLayoutParams(new LinearLayout.LayoutParams(dp(88), dp(88)));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    /** The first of a card's texts. */
    final TextView medium(TextView t) {
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    final TextView bold(TextView t) {
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    final TextView in(TextView t, int colorAttr) {
        t.setTextColor(color(colorAttr));
        return t;
    }

    /** How far a file is copied, -1 for a size that isn't known. */
    final LinearProgressIndicator progress(int percent) {
        LinearProgressIndicator bar = new LinearProgressIndicator(ctx);
        bar.setIndeterminate(percent < 0);
        if (percent >= 0) bar.setProgressCompat(percent, false);
        return bar;
    }

    final LinearLayout column(int pad) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    final MaterialCardView card(boolean strong) {
        MaterialCardView card = new MaterialCardView(ctx, null, com.google.android.material.R.attr.materialCardViewOutlinedStyle);
        card.setRadius(dp(18));
        card.setStrokeWidth(dp(strong ? 2 : 1));
        if (strong) card.setStrokeColor(color(androidx.appcompat.R.attr.colorPrimary));
        card.setLayoutParams(match());
        return card;
    }

    final MaterialButton filledButton(int id) {
        return filledButton(ctx.getString(id));
    }

    final MaterialButton filledButton(String s) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(56));
        return b;
    }

    final MaterialButton outlinedButton(int id) {
        return outlinedButton(ctx.getString(id));
    }

    final MaterialButton outlinedButton(String s) {
        MaterialButton b = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(56));
        b.setLayoutParams(wrap());
        return b;
    }

    final MaterialButton textButton(int id) {
        return textButton(ctx.getString(id));
    }

    final MaterialButton textButton(String s) {
        MaterialButton b = new MaterialButton(ctx, null, androidx.appcompat.R.attr.borderlessButtonStyle);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setMinHeight(dp(52));
        b.setLayoutParams(wrap());
        return b;
    }
}
