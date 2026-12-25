package dev.notune.transcribe;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;

import com.google.android.material.color.MaterialColors;

import java.text.NumberFormat;
import java.util.Locale;

/**
 * The usage metrics in blocks, one under the other: transcription, Auto Fix
 * and voice edit (uses, average length, success and average time, and a line
 * of details), the layout switches, and the Auto Fix A/B test.
 */
final class MetricsDashboard {
    private static final int TITLE = com.google.android.material.R.style.TextAppearance_Material3_TitleSmall;
    private static final int BIG_NUMBER = com.google.android.material.R.style.TextAppearance_Material3_TitleLarge;
    private static final int TEXT = com.google.android.material.R.style.TextAppearance_Material3_BodyMedium;
    private static final int SMALL_TEXT = com.google.android.material.R.style.TextAppearance_Material3_BodySmall;
    private static final int LABEL = com.google.android.material.R.style.TextAppearance_Material3_LabelSmall;

    private final LinearLayout box;
    private final Context ctx;
    /** Of what is less important: labels, details. */
    private final int quiet;

    /** @param box where the blocks go */
    MetricsDashboard(LinearLayout box) {
        this.box = box;
        ctx = box.getContext();
        quiet = color(com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    void show(Metrics.Stats stats) {
        box.removeAllViews();
        if (stats.events == 0) {
            TextView empty = text(ctx.getString(R.string.metrics_no_data), TEXT, quiet);
            empty.setPadding(0, dp(8), 0, 0);
            box.addView(empty);
            return;
        }
        Metrics.Step d = stats.dictation;
        addStep(R.string.metrics_step_transcription, d,
                ctx.getString(R.string.metrics_dictation_extra, d.empty, d.cancelled, d.error));
        addStep(R.string.metrics_step_auto_fix, stats.autoFix, modelDetails(stats.autoFix));
        addStep(R.string.metrics_step_voice_edit, stats.voiceEdit, modelDetails(stats.voiceEdit));
        if (stats.switchesByKeyTotal() + stats.switchesAutoTotal() > 0) addSwitches(stats);
        if (stats.ab.runs > 0) addAb(stats.ab);
    }

    // --- The blocks -------------------------------------------------------------------

    private void addStep(int titleRes, Metrics.Step s, String details) {
        LinearLayout block = addBlock();
        String title = ctx.getString(titleRes);
        block.addView(text(title, TITLE, 0));
        int[] labels = {R.string.metrics_col_uses, R.string.metrics_col_words,
                R.string.metrics_col_success, R.string.metrics_col_time};
        String[] values = {String.valueOf(s.runs), number("%.0f", s.avgWords), percent(s.successRate()),
                number("%.1f s", s.avgSecs)};
        LinearLayout row = new LinearLayout(ctx);
        StringBuilder spoken = new StringBuilder(title);
        for (int i = 0; i < labels.length; i++) {
            String label = ctx.getString(labels[i]);
            LinearLayout cell = column();
            cell.addView(text(values[i], BIG_NUMBER, 0));
            cell.addView(text(label, LABEL, quiet));
            row.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            spoken.append(". ").append(label).append(": ").append(values[i]);
        }
        block.addView(row, below(4));
        block.addView(text(details, SMALL_TEXT, quiet));
        readAsOne(block, spoken.append(". ").append(details));
    }

    /** "Applied 90% · 18.2 tokens/s" for the language model's steps. */
    private String modelDetails(Metrics.Step s) {
        String applied = ctx.getString(R.string.metrics_applied,
                percent(s.runs == 0 ? Double.NaN : (double) s.applied / s.runs));
        if (Double.isNaN(s.avgTokPerSec)) return applied;
        return applied + " · " + ctx.getString(R.string.metrics_tok_s, number("%.1f", s.avgTokPerSec));
    }

    /**
     * The layout switches: the total, a bar splitting it into switches made
     * with a key and those the keyboard made by itself, then a row per layout
     * switched to (none for layouts without switches) with both counts.
     */
    private void addSwitches(Metrics.Stats stats) {
        int keyColor = color(androidx.appcompat.R.attr.colorPrimary);
        int autoColor = color(com.google.android.material.R.attr.colorTertiary);
        int byKey = stats.switchesByKeyTotal();
        int auto = stats.switchesAutoTotal();
        int total = byKey + auto;
        LinearLayout block = addBlock();

        // Title, with the total on the right.
        LinearLayout header = new LinearLayout(ctx);
        header.setGravity(Gravity.CENTER_VERTICAL);
        String title = ctx.getString(R.string.metrics_step_switches);
        header.addView(text(title, TITLE, 0),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(text(String.valueOf(total), TEXT, quiet));
        block.addView(header);

        // The split: by key, then automatic.
        LinearLayout.LayoutParams splitParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        splitParams.topMargin = dp(8);
        splitParams.bottomMargin = dp(6);
        block.addView(bar(total, byKey, keyColor, auto, autoColor, 5), splitParams);

        // Legend.
        String keyText = ctx.getString(R.string.metrics_switch_by_key, byKey, percent((double) byKey / total));
        String autoText = ctx.getString(R.string.metrics_switch_auto, auto, percent((double) auto / total));
        LinearLayout legend = column();
        legend.addView(legendItem(keyText, keyColor));
        legend.addView(legendItem(autoText, autoColor));
        block.addView(legend);

        // A row per layout: name, bar (both parts on one scale), counts.
        TableLayout table = new TableLayout(ctx);
        table.setColumnStretchable(1, true);
        table.setColumnShrinkable(0, true);
        String colKey = ctx.getString(R.string.metrics_switch_col_key);
        String colAuto = ctx.getString(R.string.metrics_switch_col_auto);
        table.addView(tableRow(text(ctx.getString(R.string.metrics_switch_col_to), TEXT, quiet),
                new View(ctx), count(colKey, quiet), count(colAuto, quiet)));
        String[] names = ctx.getResources().getStringArray(R.array.metrics_layouts);
        int max = 0;
        for (Metrics.Layout l : Metrics.Layout.values()) {
            max = Math.max(max, stats.switchesByKey[l.ordinal()] + stats.switchesAuto[l.ordinal()]);
        }
        StringBuilder spoken = new StringBuilder(title).append(": ").append(total)
                .append(". ").append(keyText).append(". ").append(autoText);
        for (Metrics.Layout l : Metrics.Layout.values()) {
            int k = stats.switchesByKey[l.ordinal()];
            int a = stats.switchesAuto[l.ordinal()];
            if (k + a == 0) continue;
            String name = l.ordinal() < names.length ? names[l.ordinal()] : l.name();
            TextView label = text(name, TEXT, 0);
            label.setPadding(0, 0, dp(8), 0);
            table.addView(tableRow(label, bar(max, k, keyColor, a, autoColor, 4),
                    count(k == 0 ? "–" : String.valueOf(k), keyColor),
                    count(a == 0 ? "–" : String.valueOf(a), autoColor)));
            spoken.append(". ").append(name).append(": ").append(colKey).append(' ').append(k)
                    .append(", ").append(colAuto).append(' ').append(a);
        }
        block.addView(table, below(6));
        readAsOne(block, spoken);
    }

    /** Auto Fix A/B (debug): how often each side was picked, and its average model time. */
    private void addAb(Metrics.Ab ab) {
        LinearLayout block = addBlock();
        block.addView(text(ctx.getString(R.string.ab_dashboard_title), TITLE, 0));
        String[] lines = {
                ctx.getString(R.string.ab_dashboard_line, "A", ab.pickedA, ab.runs, abSecs(ab.avgSecsA)),
                ctx.getString(R.string.ab_dashboard_line, "B", ab.pickedB, ab.runs, abSecs(ab.avgSecsB)),
                ctx.getString(R.string.ab_dashboard_same, ab.same, ab.runs),
                ctx.getString(R.string.ab_dashboard_no_edit, ab.noEdit, ab.runs),
                ctx.getString(R.string.ab_dashboard_neither, ab.neither, ab.runs),
        };
        for (String line : lines) block.addView(text(line, TEXT, quiet));
    }

    // --- Its parts --------------------------------------------------------------------

    private LinearLayout addBlock() {
        LinearLayout block = column();
        block.setPadding(dp(12), dp(10), dp(12), dp(10));
        block.setBackground(rounded(color(com.google.android.material.R.attr.colorSurfaceContainerHighest), 12));
        box.addView(block, below(8));
        return block;
    }

    /** Read as one item by screen readers. */
    private static void readAsOne(LinearLayout block, CharSequence spoken) {
        block.setContentDescription(spoken);
        block.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (int i = 0; i < block.getChildCount(); i++) {
            block.getChildAt(i).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(ctx);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private LinearLayout.LayoutParams below(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    /** Text in one of the styles above; {@code color} 0 keeps the theme's. */
    private TextView text(String text, int style, int color) {
        TextView view = new TextView(ctx);
        view.setText(text);
        view.setTextAppearance(style);
        if (color != 0) view.setTextColor(color);
        return view;
    }

    /** A number in a column of numbers. */
    private TextView count(String text, int color) {
        TextView view = text(text, TEXT, color);
        view.setGravity(Gravity.END);
        view.setFontFeatureSettings("tnum");
        view.setPadding(dp(10), 0, 0, 0);
        return view;
    }

    /** "■ By key 88 · 56%": a colour square, then the text. */
    private TextView legendItem(String text, int color) {
        TextView item = text(text, TEXT, quiet);
        GradientDrawable square = rounded(color, 3);
        square.setSize(dp(10), dp(10));
        item.setCompoundDrawablesRelativeWithIntrinsicBounds(square, null, null, null);
        item.setCompoundDrawablePadding(dp(6));
        return item;
    }

    /** A bar {@code full} long, with {@code first} and then {@code second} of it filled. */
    private LinearLayout bar(int full, int first, int firstColor, int second, int secondColor, int radiusDp) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setWeightSum(full);
        addPart(bar, first, firstColor, radiusDp, second > 0);
        addPart(bar, second, secondColor, radiusDp, false);
        return bar;
    }

    private void addPart(LinearLayout bar, int weight, int color, int radiusDp, boolean gapAfter) {
        if (weight <= 0) return;
        View part = new View(ctx);
        part.setBackground(rounded(color, radiusDp));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, weight);
        if (gapAfter) lp.setMarginEnd(dp(2));
        bar.addView(part, lp);
    }

    private TableRow tableRow(View label, View bar, View key, View auto) {
        TableRow row = new TableRow(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(2), 0, dp(2));
        row.addView(label);
        TableRow.LayoutParams barParams = new TableRow.LayoutParams(0, dp(8));
        barParams.gravity = Gravity.CENTER_VERTICAL;
        row.addView(bar, barParams);
        row.addView(key);
        row.addView(auto);
        return row;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radiusDp));
        shape.setColor(color);
        return shape;
    }

    private int color(int attr) {
        return MaterialColors.getColor(box, attr);
    }

    private int dp(int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    // --- Numbers ----------------------------------------------------------------------

    /** In the user's locale, or "—" when there is none. */
    static String number(String format, double n) {
        return Double.isNaN(n) ? "—" : String.format(Locale.getDefault(), format, n);
    }

    /** A share as a percentage in the user's locale, or "—" when there is none. */
    static String percent(double share) {
        if (Double.isNaN(share)) return "—";
        NumberFormat f = NumberFormat.getPercentInstance();
        f.setMaximumFractionDigits(0);
        return f.format(share);
    }

    private static String abSecs(double secs) {
        return Double.isNaN(secs) ? "–" : String.format(Locale.ROOT, "%.1f s", secs);
    }
}
