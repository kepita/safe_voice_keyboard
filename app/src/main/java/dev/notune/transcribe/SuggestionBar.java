package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat;

import dev.notune.transcribe.KeyStyle.Tone;

import java.util.ArrayList;
import java.util.List;

/**
 * Word suggestions over the letters: three keys, the best in the middle.
 * Held, one asks whether to stop suggesting that word.
 */
@SuppressLint("ViewConstructor")
final class SuggestionBar extends LinearLayout {
    /** Its height, and the gaps between its keys, in dp. */
    static final int HEIGHT = 52;
    static final int GAP = 5;

    private final KeyStyle style;
    private final TextView[] keys = new TextView[3];
    private final List<String> words = new ArrayList<>();
    private final HideQuestion question;

    SuggestionBar(Context ctx, BigKeysView.Host host, KeyStyle style) {
        super(ctx);
        this.style = style;
        setVisibility(GONE);
        int gap = style.px(GAP);
        setPadding(gap, 0, gap, gap);
        for (int i = 0; i < keys.length; i++) {
            int index = indexIn(i);
            TextView key = style.textKey("", Tone.TYPE, 22 * style.dp, false);
            key.setOnClickListener(v -> {
                if (index < words.size()) host.pickSuggestion(words.get(index));
            });
            key.setOnLongClickListener(v -> {
                if (index >= words.size()) return false;
                ask(words.get(index));
                return true;
            });
            nameHold(key, true);
            LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.setMarginStart(gap);
            addView(key, lp);
            keys[i] = key;
        }
        question = new HideQuestion(ctx, host, style, false, () -> showKeys(true));
        addView(question, new LayoutParams(0, LayoutParams.MATCH_PARENT, 3f));
    }

    /** The best suggestion goes in the middle key, the next two on its sides. */
    private static int indexIn(int slot) {
        return slot == 1 ? 0 : slot == 0 ? 1 : 2;
    }

    /** See {@link BigKeysView#setSuggestions}. */
    void set(List<String> words, List<Boolean> fixes) {
        // Typing on: the question about a word no longer shown goes away.
        if (question.isOpen() && !words.equals(this.words)) question.close();
        this.words.clear();
        this.words.addAll(words);
        for (int i = 0; i < keys.length; i++) put(keys[i], words, fixes, indexIn(i), style, KeyStyle.ROUND_KEY);
    }

    boolean isEmpty() {
        return words.isEmpty();
    }

    private void ask(String word) {
        showKeys(false);
        question.ask(word);
    }

    private void showKeys(boolean on) {
        for (TextView k : keys) k.setVisibility(on ? VISIBLE : GONE);
    }

    // --- A suggestion's key, here and on the Speak screen -----------------------------

    /**
     * Shows suggestion {@code i} on {@code key}, or nothing if there are
     * fewer: the best one stands out, and one that fixes a slip has a line
     * under it. TalkBack: "Suggestion: maison", or "Fix: maison".
     */
    static void put(TextView key, List<String> words, List<Boolean> fixes, int i, KeyStyle style, int roundDp) {
        boolean has = i < words.size();
        boolean fix = has && i < fixes.size() && fixes.get(i);
        key.setText(has ? words.get(i) : "");
        key.setEnabled(has);
        key.setContentDescription(!has ? "" : key.getResources().getString(
                fix ? R.string.suggest_fix_desc : R.string.suggest_desc, words.get(i)));
        Tone tone = i == 0 && has ? Tone.REPLY : Tone.TYPE;
        key.setBackground(fix ? style.fixShape(tone) : style.shape(tone, roundDp));
        key.setTextColor(style.text(tone));
    }

    /** TalkBack names the hold on a suggestion "Don't suggest" (none on a quick reply). */
    static void nameHold(View key, boolean suggestion) {
        ViewCompat.replaceAccessibilityAction(key, AccessibilityActionCompat.ACTION_LONG_CLICK,
                suggestion ? key.getResources().getString(R.string.suggest_hide_action) : null, null);
    }
}
