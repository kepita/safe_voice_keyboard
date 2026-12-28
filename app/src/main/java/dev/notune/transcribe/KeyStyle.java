package dev.notune.transcribe;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.TextView;

import com.google.android.material.color.MaterialColors;

/**
 * How the Big keys look: the one place for their colours, shapes and sizes.
 * Every panel ({@link SpeakScreen}, {@link KeyBoard}, {@link EmojiPanel}…)
 * makes its keys with it.
 */
final class KeyStyle {

    /** A key's colours, by what it is for: its own, and that of its text and icon. */
    enum Tone {
        /** Types something: a letter, a mark, an emoji, a space, a suggestion. */
        TYPE(com.google.android.material.R.attr.colorSurfaceContainerHighest,
                com.google.android.material.R.attr.colorOnSurface),
        /** Does something: paste, undo, delete… */
        TOOL(com.google.android.material.R.attr.colorSurfaceContainerHigh,
                com.google.android.material.R.attr.colorOnSurface),
        /** Stands out a little: a quick reply, the best suggestion, the corner key, what is chosen. */
        REPLY(com.google.android.material.R.attr.colorSecondaryContainer,
                com.google.android.material.R.attr.colorOnSecondaryContainer),
        /** The keys that matter most: Speak, Enter, your own address. */
        MAIN(com.google.android.material.R.attr.colorPrimaryContainer,
                com.google.android.material.R.attr.colorOnPrimaryContainer),
        /** Apart from the rest: the language, another keyboard, reading aloud. */
        OTHER(com.google.android.material.R.attr.colorTertiaryContainer,
                com.google.android.material.R.attr.colorOnTertiaryContainer),
        /** Throws something away: a recording, a suggestion. */
        REMOVE(com.google.android.material.R.attr.colorErrorContainer,
                com.google.android.material.R.attr.colorOnErrorContainer),
        /** It is recording; or deletes everything. */
        ALERT(androidx.appcompat.R.attr.colorError,
                com.google.android.material.R.attr.colorOnError),
        /** Under the finger. */
        PRESSED(androidx.appcompat.R.attr.colorPrimary,
                com.google.android.material.R.attr.colorOnPrimary);

        private final int key;
        private final int text;

        Tone(int key, int text) {
            this.key = key;
            this.text = text;
        }
    }

    /** How round the corners are, in dp: a quick reply (and any key of two lines)… */
    static final int ROUND_REPLY = 20;
    static final int ROUND_SPEAK = 18;
    /** …a tile of the layout menu, the language key, the question over the replies… */
    static final int ROUND_TILE = 16;
    /** …most keys… */
    static final int ROUND_KEY = 14;
    static final int ROUND_EMOJI = 12;
    /** …the letters, and the emoji's tabs. */
    static final int ROUND_SMALL = 10;
    /** Between the Speak screen's keys, in dp. */
    static final int GAP = 6;

    final float dp;
    /** The height of a key of the Speak screen (a sixth of the keyboard, or a third): the text sizes follow it. */
    final float cell;
    /** The phone is held sideways ({@link Sideways}): every panel is wide and low. */
    final boolean sideways;
    private final Context ctx;

    /** For a keyboard {@code height} pixels tall. */
    KeyStyle(Context ctx, int height, boolean sideways) {
        this.ctx = ctx;
        this.sideways = sideways;
        dp = ctx.getResources().getDisplayMetrics().density;
        int rows = SpeakPlaces.rows(sideways);
        cell = (height - (rows - 1) * GAP * dp) / rows;
    }

    /** {@code dps} in whole pixels. */
    int px(float dps) {
        return Math.round(dps * dp);
    }

    // --- Colours ----------------------------------------------------------------------

    /** The key itself. */
    int key(Tone tone) {
        return color(tone.key);
    }

    /** What is on it. */
    int text(Tone tone) {
        return color(tone.text);
    }

    /** Smaller print: titles, hints, the space bar's name. */
    int quietText() {
        return color(com.google.android.material.R.attr.colorOnSurfaceVariant);
    }

    /** Good news in the text: an address that is complete. */
    int accent() {
        return color(androidx.appcompat.R.attr.colorPrimary);
    }

    /** Behind the keys: of a panel that covers others. */
    int background() {
        return color(com.google.android.material.R.attr.colorSurface);
    }

    private int color(int attr) {
        return MaterialColors.getColor(ctx, attr, "KeyStyle");
    }

    // --- Shapes -----------------------------------------------------------------------

    /** A rounded key, with the touch ripple. */
    Drawable shape(Tone tone, int roundDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(roundDp * dp);
        shape.setColor(key(tone));
        int ripple = color(androidx.appcompat.R.attr.colorControlHighlight);
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape, null);
    }

    /** The same with a line along its bottom: the suggestion fixes a slip. */
    Drawable fixShape(Tone tone) {
        GradientDrawable line = new GradientDrawable();
        line.setColor(key(Tone.ALERT));
        line.setCornerRadius(2 * dp);
        LayerDrawable layers = new LayerDrawable(new Drawable[]{shape(tone, ROUND_KEY), line});
        int inset = px(14);
        layers.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        layers.setLayerHeight(1, px(3));
        layers.setLayerInset(1, inset, 0, inset, 0);
        return layers;
    }

    // --- Keys -------------------------------------------------------------------------

    /** A key that is only text (a quick reply, an emoji, the space bar), at most {@code maxPx} big. */
    TextView textKey(String text, Tone tone, float maxPx, boolean twoLines) {
        TextView key = new FitTextView(ctx, maxPx, twoLines ? 2 : 1);
        key.setText(text);
        key.setGravity(Gravity.CENTER);
        paint(key, tone, twoLines ? ROUND_REPLY : ROUND_KEY);
        int p = px(6);
        key.setPadding(p, 0, p, 0);
        key.setClickable(true);
        key.setFocusable(true);
        return key;
    }

    /** The space bar of the Speak screen and the emoji. */
    TextView spaceKey() {
        TextView key = textKey(ctx.getString(R.string.big_space), Tone.TYPE, cell * 0.28f, false);
        key.setTextColor(quietText());
        key.setContentDescription(ctx.getString(R.string.big_space_desc));
        return key;
    }

    /** A key with an icon over its name ({@code label}, 0 for none). */
    KeyView toolKey(int icon, int label) {
        KeyView key = new KeyView(ctx, this, cell * 0.22f);
        key.set(icon, label == 0 ? "" : ctx.getString(label), null);
        paint(key, Tone.TOOL);
        return key;
    }

    void paint(KeyView key, Tone tone) {
        key.setBackground(shape(tone, ROUND_KEY));
        key.setColors(text(tone));
    }

    void paint(TextView key, Tone tone, int roundDp) {
        key.setBackground(shape(tone, roundDp));
        key.setTextColor(text(tone));
    }
}
