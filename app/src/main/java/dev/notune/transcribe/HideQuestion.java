package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

/**
 * "Don't suggest «word»?", with Remove and Keep: a suggestion was held. It
 * shows in the suggestions' place over the letters, or over the Speak
 * screen's reply keys ({@link Shape}).
 */
@SuppressLint("ViewConstructor")
final class HideQuestion extends LinearLayout {
    private final TextView question;
    private final Runnable onClose;
    /** The word it asks about; null while closed. */
    private String word;

    /** How it is laid out, for where it shows. */
    enum Shape {
        /** The question over its two answers, covering keys. */
        TALL,
        /** All in one row, in the place of keys that make room. */
        ROW,
        /** The same, covering keys. */
        ROW_OVER_KEYS
    }

    HideQuestion(Context ctx, BigKeysView.Host host, KeyStyle style, Shape shape, Runnable onClose) {
        super(ctx);
        boolean tall = shape == Shape.TALL;
        this.onClose = onClose;
        setOrientation(tall ? VERTICAL : HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setVisibility(GONE);
        question = new TextView(ctx);
        question.setTextColor(style.text(Tone.TOOL));
        float textPx = tall ? style.cell * 0.30f : 18 * style.dp;
        TextView remove = style.textKey(ctx.getString(R.string.suggest_hide_remove), Tone.REMOVE, textPx, false);
        remove.setOnClickListener(v -> {
            String w = word;
            close();
            if (w != null) host.hideSuggestion(w);
        });
        TextView keep = style.textKey(ctx.getString(R.string.suggest_hide_keep), Tone.TYPE, textPx, false);
        keep.setOnClickListener(v -> close());
        if (shape != Shape.ROW) {
            setBackground(style.shape(Tone.TOOL, KeyStyle.ROUND_TILE));
            setClickable(true);
        }
        if (tall) {
            int p = style.px(style.sideways ? 6 : 10);
            setPadding(p, p, p, p);
            question.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.sideways ? 15 : 20);
            question.setGravity(Gravity.CENTER);
            addView(question, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
            LinearLayout answers = new LinearLayout(ctx);
            answers.addView(remove, answer(0));
            answers.addView(keep, answer(style.px(KeyStyle.GAP)));
            addView(answers, new LayoutParams(LayoutParams.MATCH_PARENT, Math.round(style.cell * 0.9f)));
        } else {
            int gap = style.px(SuggestionBar.GAP);
            question.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            question.setMaxLines(2);
            question.setPadding(style.px(10), 0, gap, 0);
            addView(question, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.6f));
            addView(remove, answer(gap));
            addView(keep, answer(gap));
        }
    }

    private static LayoutParams answer(int marginStart) {
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
        lp.setMarginStart(marginStart);
        return lp;
    }

    void ask(String word) {
        this.word = word;
        question.setText(getContext().getString(R.string.suggest_hide_question, word));
        setVisibility(VISIBLE);
    }

    boolean isOpen() {
        return word != null;
    }

    void close() {
        word = null;
        setVisibility(GONE);
        onClose.run();
    }
}
