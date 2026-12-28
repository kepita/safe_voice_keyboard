package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

import java.util.List;

/**
 * The clipboard list, over the keys: a tap puts a copy in the text, its ✕
 * deletes it, and Clear all asks first.
 */
@SuppressLint("ViewConstructor")
final class ClipboardPanel extends LinearLayout {
    private final BigKeysView.Host host;
    private final KeyStyle style;
    /** The list's title, or the "Delete all N items?" question. */
    private final TextView title;
    private final LinearLayout list;
    private final TextView empty;
    /** Back and Clear all; Cancel and Delete while asking. */
    private final LinearLayout bar;
    private final LinearLayout confirmBar;
    private final TextView clear;

    ClipboardPanel(Context ctx, BigKeysView.Host host, KeyStyle style) {
        super(ctx);
        this.host = host;
        this.style = style;
        // Sideways the list keeps the whole height: its keys go beside it.
        LinearLayout copies = this;
        setOrientation(style.sideways ? HORIZONTAL : VERTICAL);
        if (style.sideways) {
            copies = new LinearLayout(ctx);
            copies.setOrientation(VERTICAL);
            addView(copies, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        }
        setBackgroundColor(style.background());
        setClickable(true);
        setVisibility(GONE);
        title = new TextView(ctx);
        title.setText(R.string.big_clip_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTextColor(style.quietText());
        title.setPadding(style.px(4), 0, 0, style.px(6));
        copies.addView(title);
        ScrollView scroll = new ScrollView(ctx);
        list = new LinearLayout(ctx);
        list.setOrientation(VERTICAL);
        scroll.addView(list);
        copies.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        empty = new TextView(ctx);
        empty.setText(R.string.big_clip_empty);
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        empty.setGravity(Gravity.CENTER);
        empty.setTextColor(style.quietText());
        copies.addView(empty, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        // Back, and Clear all (asked first, with the number of copies).
        TextView back = style.textKey(ctx.getString(R.string.big_clip_back), Tone.REPLY, style.cell * 0.32f, false);
        back.setOnClickListener(v -> close());
        clear = style.textKey(ctx.getString(R.string.clipboard_clear_all), Tone.TOOL, style.cell * 0.28f, false);
        clear.setOnClickListener(v -> askClear(true));
        bar = addBar(back, 2f, clear);
        TextView keep = style.textKey(ctx.getString(android.R.string.cancel), Tone.REPLY, style.cell * 0.32f, false);
        keep.setOnClickListener(v -> askClear(false));
        TextView clearAll = style.textKey(ctx.getString(R.string.clipboard_confirm_delete), Tone.ALERT,
                style.cell * 0.32f, false);
        clearAll.setOnClickListener(v -> {
            ClipboardHistory.clear(getContext());
            askClear(false);
            fill();
        });
        confirmBar = addBar(keep, 1f, clearAll);
        confirmBar.setVisibility(GONE);
    }

    /**
     * Two keys side by side along the bottom, the first {@code width} times as
     * wide as the second; sideways, one under the other beside the list.
     */
    private LinearLayout addBar(View first, float width, View second) {
        LinearLayout row = new LinearLayout(getContext());
        if (style.sideways) {
            row.setOrientation(VERTICAL);
            row.addView(first, new LayoutParams(LayoutParams.MATCH_PARENT, 0, width));
            LayoutParams under = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            under.topMargin = style.px(KeyStyle.GAP);
            row.addView(second, under);
            LayoutParams beside = new LayoutParams(Math.round(style.cell * 2.8f), LayoutParams.MATCH_PARENT);
            beside.setMarginStart(style.px(KeyStyle.GAP));
            addView(row, beside);
            return row;
        }
        row.addView(first, new LayoutParams(0, LayoutParams.MATCH_PARENT, width));
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        lp.setMarginStart(style.px(KeyStyle.GAP));
        row.addView(second, lp);
        LayoutParams rowParams = new LayoutParams(LayoutParams.MATCH_PARENT, Math.round(style.cell));
        rowParams.topMargin = style.px(KeyStyle.GAP);
        addView(row, rowParams);
        return row;
    }

    boolean isOpen() {
        return getVisibility() == VISIBLE;
    }

    void open() {
        if (isOpen()) return;
        fill();
        show(true);
    }

    void close() {
        if (isOpen()) show(false);
    }

    private void show(boolean on) {
        askClear(false);
        setVisibility(on ? VISIBLE : GONE);
        host.clipboardShown(on);
    }

    /** There is a new copy. */
    void refresh() {
        if (isOpen()) fill();
    }

    /** Clear all asks first: "Delete all N items?" with Cancel and Delete, in place of Back. */
    private void askClear(boolean ask) {
        int count = ClipboardHistory.load(getContext()).size();
        if (count == 0) ask = false;
        title.setText(ask ? getResources().getQuantityString(R.plurals.clipboard_clear_confirm, count, count)
                : getContext().getString(R.string.big_clip_title));
        title.setTextColor(ask ? style.text(Tone.TYPE) : style.quietText());
        bar.setVisibility(ask ? GONE : VISIBLE);
        confirmBar.setVisibility(ask ? VISIBLE : GONE);
    }

    private void fill() {
        list.removeAllViews();
        List<String> items = ClipboardHistory.load(getContext());
        empty.setVisibility(items.isEmpty() ? VISIBLE : GONE);
        clear.setVisibility(items.isEmpty() ? INVISIBLE : VISIBLE);
        for (String item : items) {
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = style.px(6);
            list.addView(line(item), lp);
        }
    }

    private LinearLayout line(String item) {
        LinearLayout line = new LinearLayout(getContext());
        TextView copy = new TextView(getContext());
        copy.setText(item);
        copy.setMaxLines(2);
        copy.setEllipsize(TextUtils.TruncateAt.END);
        copy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        style.paint(copy, Tone.TYPE, KeyStyle.ROUND_KEY);
        int p = style.px(14);
        copy.setPadding(p, p, p, p);
        copy.setMinHeight(style.px(64));
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setClickable(true);
        copy.setFocusable(true);
        copy.setOnClickListener(v -> {
            close();
            insert(item);
        });
        line.addView(copy, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        // A big ✕ of its own, a gap away from the copy: deletes this copy only.
        KeyView delete = new KeyView(getContext(), style, 0);
        delete.set(R.drawable.ic_close, null, null);
        delete.setContentDescription(getContext().getString(R.string.clipboard_delete));
        delete.setBackground(style.shape(Tone.TOOL, KeyStyle.ROUND_KEY));
        delete.setColors(style.quietText());
        delete.setOnClickListener(v -> {
            ClipboardHistory.remove(getContext(), item);
            fill();
        });
        LayoutParams lp = new LayoutParams(style.px(64), LayoutParams.MATCH_PARENT);
        lp.setMarginStart(style.px(10));
        line.addView(delete, lp);
        return line;
    }

    /** With a space before it, unless there is one or the text starts here. */
    private void insert(String item) {
        InputConnection ic = host.ic();
        if (ic == null) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        boolean spaced = before == null || before.length() == 0 || Character.isWhitespace(before.charAt(0));
        host.insertClip(spaced ? item : " " + item);
    }
}
