package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

/** Holding the corner key: every layout in big tiles, and another keyboard. */
@SuppressLint("ViewConstructor")
final class LayoutMenu extends LinearLayout {
    private static final int OTHER_KEYBOARD = -1;
    private static final int[] LAYOUTS = {KeyboardLayouts.VOICE, KeyboardLayouts.LETTERS, KeyboardLayouts.NUMBERS,
            KeyboardLayouts.SYMBOLS, KeyboardLayouts.EMOJI, OTHER_KEYBOARD};
    private static final int[] NAMES = {R.string.big_speak, R.string.layout_name_letters,
            R.string.layout_name_numbers, R.string.layout_name_symbols, R.string.layout_name_emoji,
            R.string.layout_other_keyboard};

    private final BigKeysView.Host host;
    private final KeyStyle style;
    /** By {@link #LAYOUTS}; null for the symbols sideways, where they are on the numbers' board. */
    private final TextView[] tiles = new TextView[LAYOUTS.length];

    LayoutMenu(Context ctx, BigKeysView.Host host, KeyStyle style) {
        super(ctx);
        this.host = host;
        this.style = style;
        setOrientation(VERTICAL);
        setBackgroundColor(style.background());
        setClickable(true);
        setVisibility(GONE);
        TextView title = new TextView(ctx);
        title.setText(R.string.big_menu_title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTextColor(style.quietText());
        title.setPadding(style.px(4), 0, 0, style.px(4));
        addView(title);
        for (int i = 0; i < tiles.length; i++) {
            if (KeyboardLayouts.shown(LAYOUTS[i], style.sideways) == LAYOUTS[i]) tiles[i] = tile(LAYOUTS[i], NAMES[i]);
        }
        TextView cancel = style.textKey(ctx.getString(R.string.layout_menu_cancel), Tone.TOOL,
                style.cell * 0.32f, false);
        cancel.setOnClickListener(v -> close());
        int gap = style.px(4);
        if (style.sideways) {
            // Five to choose from, and Cancel, in two rows of three.
            addRow(gap, 0, tiles[0], tiles[1], tiles[2]);
            addRow(gap, gap, tiles[4], tiles[5], cancel);
            return;
        }
        addRow(gap, 0, tiles[0], tiles[1]);
        addRow(gap, gap, tiles[2], tiles[3]);
        addRow(gap, gap, tiles[4], tiles[5]);
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.round(style.cell * 0.85f));
        lp.topMargin = gap;
        addView(cancel, lp);
    }

    private TextView tile(int layout, int name) {
        String icon = layout == KeyboardLayouts.VOICE ? "🎤" : layout == OTHER_KEYBOARD ? "⌨"
                : shortName(getResources(), layout);
        if (style.sideways && layout == KeyboardLayouts.NUMBERS) {
            icon += " " + shortName(getResources(), KeyboardLayouts.SYMBOLS);
        }
        TextView tile = style.textKey(icon + "\n" + getContext().getString(name), Tone.TYPE, style.cell * 0.36f, true);
        tile.setTypeface(Typeface.DEFAULT_BOLD);
        tile.setOnClickListener(v -> pick(layout));
        return tile;
    }

    private void addRow(int gap, int top, View... keys) {
        LinearLayout line = new LinearLayout(getContext());
        for (int i = 0; i < keys.length; i++) {
            LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(gap);
            line.addView(keys[i], lp);
        }
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        lp.topMargin = top;
        addView(line, lp);
    }

    /** Opens it, with the layout shown now lit. */
    void open(int current) {
        for (int i = 0; i < tiles.length; i++) {
            if (tiles[i] == null) continue;
            boolean lit = LAYOUTS[i] == current;
            style.paint(tiles[i], lit ? Tone.REPLY : LAYOUTS[i] == OTHER_KEYBOARD ? Tone.OTHER : Tone.TYPE,
                    KeyStyle.ROUND_TILE);
            tiles[i].setSelected(lit);
        }
        setVisibility(VISIBLE);
    }

    void close() {
        setVisibility(GONE);
    }

    private void pick(int layout) {
        close();
        if (layout == OTHER_KEYBOARD) host.switchKeyboard();
        else host.switchLayout(layout);
    }

    /** A layout's short name, as the corner key shows it: ABC, 123, @#€, 😊 or Speak. */
    static String shortName(Resources r, int layout) {
        switch (layout) {
            case KeyboardLayouts.LETTERS: return r.getString(R.string.ime_layout_letters_short);
            case KeyboardLayouts.NUMBERS: return r.getString(R.string.ime_layout_numbers_short);
            case KeyboardLayouts.SYMBOLS: return r.getString(R.string.big_layout_symbols_short);
            case KeyboardLayouts.EMOJI: return "😊";
            default: return r.getString(R.string.big_speak);
        }
    }
}
