package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

/** The emoji: tabs for the categories, a scrolling grid of big emoji, and the usual bottom row. */
@SuppressLint("ViewConstructor")
final class EmojiPanel extends LinearLayout {
    private static final int PER_ROW = 6;

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    private final TextView[] tabs = new TextView[EmojiData.ICONS.length];
    private final ScrollView scroll;
    private final LinearLayout grid;
    private final int cellHeight;
    /** The category shown; -1 before it was ever opened. */
    private int category = -1;

    /** @param height the whole keyboard's, in pixels */
    EmojiPanel(Context ctx, BigKeysView.Host host, PanelHost around, KeyStyle style, int height) {
        super(ctx);
        this.host = host;
        this.around = around;
        this.style = style;
        setOrientation(VERTICAL);
        setVisibility(GONE);
        addView(tabRow(height), new LayoutParams(LayoutParams.MATCH_PARENT, tabHeight(height)));
        int gap = style.px(4);
        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new LinearLayout(ctx);
        grid.setOrientation(VERTICAL);
        scroll.addView(grid);
        LayoutParams scrollParams = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = gap;
        addView(scroll, scrollParams);
        // About three and a half rows show, so the list visibly scrolls.
        cellHeight = Math.round(height * 0.62f / 3.5f);
        LayoutParams bottomParams = new LayoutParams(LayoutParams.MATCH_PARENT, Math.round(height * 0.2f));
        bottomParams.topMargin = gap;
        addView(bottomRow(gap), bottomParams);
    }

    private static int tabHeight(int height) {
        return Math.round(height * 0.15f);
    }

    private LinearLayout tabRow(int height) {
        LinearLayout row = new LinearLayout(getContext());
        for (int i = 0; i < tabs.length; i++) {
            int index = i;
            TextView tab = new TextView(getContext());
            tab.setText(EmojiData.ICONS[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(tabHeight(height) * 0.5f, 26 * style.dp));
            tab.setContentDescription(getContext().getString(EmojiData.NAMES[i]));
            tab.setClickable(true);
            tab.setFocusable(true);
            tab.setOnClickListener(v -> {
                around.keyUsed();
                showCategory(index);
            });
            LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(style.px(3));
            row.addView(tab, lp);
            tabs[i] = tab;
        }
        return row;
    }

    /** The corner key, space, delete and enter, as wide as on the letters. */
    private LinearLayout bottomRow(int gap) {
        KeyView next = style.toolKey(R.drawable.ic_layout_cycle, R.string.big_speak);
        style.paint(next, Tone.REPLY);
        next.setContentDescription(SpeakScreen.cornerDescription(getContext(), getContext().getString(R.string.big_speak)));
        next.setOnClickListener(v -> around.nextLayout());
        next.setOnLongClickListener(v -> {
            around.openMenu();
            return true;
        });
        TextView space = style.spaceKey();
        space.setOnClickListener(v -> {
            around.keyUsed();
            host.type(" ");
        });
        space.setOnLongClickListener(v -> {
            around.keyUsed();
            host.openSettings();
            return true;
        });
        KeyView back = style.toolKey(R.drawable.ic_backspace, 0);
        around.bindDelete(back);
        KeyView enter = style.toolKey(R.drawable.ic_enter, 0);
        style.paint(enter, Tone.MAIN);
        enter.setContentDescription(getContext().getString(R.string.ime_enter));
        enter.setOnClickListener(v -> {
            around.keyUsed();
            host.pressEnter();
        });
        LinearLayout row = new LinearLayout(getContext());
        View[] keys = {next, space, back, enter};
        float[] widths = {2.1f, 4.6f, 1.5f, 1.7f};
        for (int i = 0; i < keys.length; i++) {
            LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, widths[i]);
            if (i > 0) lp.setMarginStart(gap);
            row.addView(keys[i], lp);
        }
        return row;
    }

    /** Shows it, at the category it was left at, or hides it. */
    void show(boolean on) {
        setVisibility(on ? VISIBLE : GONE);
        if (on && category < 0) showCategory(0);
    }

    /** The emoji of one category, six big ones a row. */
    private void showCategory(int index) {
        category = index;
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(style.shape(i == index ? Tone.REPLY : Tone.TOOL, KeyStyle.ROUND_SMALL));
            tabs[i].setSelected(i == index);
        }
        grid.removeAllViews();
        String[] list = EmojiData.EMOJI[index];
        int gap = style.px(3);
        for (int start = 0; start < list.length; start += PER_ROW) {
            LinearLayout row = new LinearLayout(getContext());
            for (int c = 0; c < PER_ROW; c++) {
                LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
                if (c > 0) lp.setMarginStart(gap);
                row.addView(start + c < list.length ? emojiKey(list[start + c]) : new View(getContext()), lp);
            }
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, cellHeight);
            if (start > 0) lp.topMargin = gap;
            grid.addView(row, lp);
        }
        scroll.scrollTo(0, 0);
    }

    private TextView emojiKey(String emoji) {
        TextView key = new TextView(getContext());
        key.setText(emoji);
        key.setGravity(Gravity.CENTER);
        key.setTextSize(TypedValue.COMPLEX_UNIT_PX, cellHeight * 0.55f);
        key.setBackground(style.shape(Tone.TYPE, KeyStyle.ROUND_EMOJI));
        key.setClickable(true);
        key.setFocusable(true);
        key.setOnClickListener(v -> {
            around.keyUsed();
            host.typeEmoji(emoji);
        });
        return key;
    }
}
