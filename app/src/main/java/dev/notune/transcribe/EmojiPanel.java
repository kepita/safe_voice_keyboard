package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

/**
 * The emoji: tabs for the categories, a scrolling grid of big emoji, and the
 * usual bottom row. On a phone held sideways the grid scrolls sideways too,
 * with the usual keys in a column at each end.
 */
@SuppressLint("ViewConstructor")
final class EmojiPanel extends LinearLayout {
    private static final int PER_ROW = 6;
    /** Sideways: rows of emoji. */
    private static final int ROWS = 3;

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    private final TextView[] tabs = new TextView[EmojiData.ICONS.length];
    private final FrameLayout scroll;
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
        setVisibility(GONE);
        int gap = style.px(4);
        grid = new LinearLayout(ctx);
        if (style.sideways) {
            scroll = new HorizontalScrollView(ctx);
            scroll.setHorizontalScrollBarEnabled(false);
            scroll.addView(grid);
            cellHeight = (height - tabHeight(height) - ROWS * gap) / ROWS;
            addSideways(height, gap);
            return;
        }
        setOrientation(VERTICAL);
        addView(tabRow(height), new LayoutParams(LayoutParams.MATCH_PARENT, tabHeight(height)));
        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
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

    /** Undo, Speak and the corner key, the tabs over the emoji, and delete, space and send. */
    private void addSideways(int height, int gap) {
        LinearLayout middle = new LinearLayout(getContext());
        middle.setOrientation(VERTICAL);
        middle.addView(tabRow(height), new LayoutParams(LayoutParams.MATCH_PARENT, tabHeight(height)));
        LayoutParams scrollParams = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        scrollParams.topMargin = gap;
        middle.addView(scroll, scrollParams);

        KeyView speak = style.toolKey(R.drawable.ic_mic, R.string.big_speak);
        style.paint(speak, Tone.MAIN);
        speak.setOnClickListener(v -> {
            around.keyUsed();
            host.speakFromKeys();
        });
        KeyView undo = style.toolKey(R.drawable.ic_undo, R.string.big_undo);
        undo.setOnClickListener(v -> {
            around.keyUsed();
            host.undoRedo(false);
        });
        int width = Math.round(style.cell * 1.3f);
        int apart = style.px(KeyStyle.GAP);
        addView(column(apart, undo, speak, nextKey()), new LayoutParams(width, LayoutParams.MATCH_PARENT));
        LayoutParams middleParams = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        middleParams.setMarginStart(apart);
        middleParams.setMarginEnd(apart);
        addView(middle, middleParams);
        addView(column(apart, deleteKey(), spaceKey(), enterKey()),
                new LayoutParams(width, LayoutParams.MATCH_PARENT));
    }

    /** Keys one under the other, equally tall. */
    private LinearLayout column(int gap, View... keys) {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        for (int i = 0; i < keys.length; i++) {
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            if (i > 0) lp.topMargin = gap;
            column.addView(keys[i], lp);
        }
        return column;
    }

    private int tabHeight(int height) {
        return Math.round(height * (style.sideways ? 0.2f : 0.15f));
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

    private KeyView nextKey() {
        KeyView next = style.toolKey(R.drawable.ic_layout_cycle, R.string.big_speak);
        style.paint(next, Tone.REPLY);
        next.setContentDescription(SpeakScreen.cornerDescription(getContext(), getContext().getString(R.string.big_speak)));
        next.setOnClickListener(v -> around.nextLayout());
        next.setOnLongClickListener(v -> {
            around.openMenu();
            return true;
        });
        return next;
    }

    private TextView spaceKey() {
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
        return space;
    }

    private KeyView deleteKey() {
        KeyView back = style.toolKey(R.drawable.ic_backspace, 0);
        around.bindDelete(back);
        return back;
    }

    private KeyView enterKey() {
        KeyView enter = style.toolKey(R.drawable.ic_enter, 0);
        style.paint(enter, Tone.MAIN);
        enter.setContentDescription(getContext().getString(R.string.ime_enter));
        enter.setOnClickListener(v -> {
            around.keyUsed();
            host.pressEnter();
        });
        return enter;
    }

    /** The corner key, space, delete and enter, as wide as on the letters. */
    private LinearLayout bottomRow(int gap) {
        LinearLayout row = new LinearLayout(getContext());
        View[] keys = {nextKey(), spaceKey(), deleteKey(), enterKey()};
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

    /** The emoji of one category, six big ones a row (sideways, columns of three). */
    private void showCategory(int index) {
        category = index;
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setBackground(style.shape(i == index ? Tone.REPLY : Tone.TOOL, KeyStyle.ROUND_SMALL));
            tabs[i].setSelected(i == index);
        }
        grid.removeAllViews();
        String[] list = EmojiData.EMOJI[index];
        int gap = style.px(3);
        if (style.sideways) {
            showColumns(list, gap);
            return;
        }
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

    private void showColumns(String[] list, int gap) {
        for (int start = 0; start < list.length; start += ROWS) {
            LinearLayout column = new LinearLayout(getContext());
            column.setOrientation(VERTICAL);
            for (int r = 0; r < ROWS && start + r < list.length; r++) {
                LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, cellHeight);
                if (r > 0) lp.topMargin = gap;
                column.addView(emojiKey(list[start + r]), lp);
            }
            LayoutParams lp = new LayoutParams(Math.round(cellHeight * 1.35f), LayoutParams.MATCH_PARENT);
            if (start > 0) lp.setMarginStart(gap);
            grid.addView(column, lp);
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
