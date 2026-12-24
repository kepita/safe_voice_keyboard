package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.util.TypedValue;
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
        int gap = style.px(4);
        for (int row = 0; row < tiles.length / 2; row++) {
            LinearLayout line = new LinearLayout(ctx);
            for (int col = 0; col < 2; col++) {
                int i = row * 2 + col;
                String icon = LAYOUTS[i] == KeyboardLayouts.VOICE ? "🎤"
                        : LAYOUTS[i] == OTHER_KEYBOARD ? "⌨" : shortName(getResources(), LAYOUTS[i]);
                TextView tile = style.textKey(icon + "\n" + ctx.getString(NAMES[i]), Tone.TYPE,
                        style.cell * 0.36f, true);
                tile.setTypeface(Typeface.DEFAULT_BOLD);
                tile.setOnClickListener(v -> pick(LAYOUTS[i]));
                LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
                if (col > 0) lp.setMarginStart(gap);
                line.addView(tile, lp);
                tiles[i] = tile;
            }
            LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
            if (row > 0) lp.topMargin = gap;
            addView(line, lp);
        }
        TextView cancel = style.textKey(ctx.getString(R.string.layout_menu_cancel), Tone.TOOL,
                style.cell * 0.32f, false);
        cancel.setOnClickListener(v -> close());
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, Math.round(style.cell * 0.85f));
        lp.topMargin = gap;
        addView(cancel, lp);
    }

    /** Opens it, with the layout shown now lit. */
    void open(int current) {
        for (int i = 0; i < tiles.length; i++) {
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
