package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

import java.util.ArrayList;
import java.util.List;

/**
 * Over the letters in an e-mail address field: the endings that fit what
 * follows the @ (gmail.com…), or how the address is so far. On a phone held
 * sideways, three keys between the letters' two halves: your addresses, those
 * that go on with what you type, and the endings.
 */
@SuppressLint("ViewConstructor")
final class EmailEndings extends FrameLayout {
    /** Its height, in dp. */
    static final int HEIGHT = 46;
    /** How many keys there are sideways. */
    private static final int KEYS = 3;

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    /** The endings in a row that scrolls, or the three keys. */
    private final LinearLayout strip;
    /** Sideways: the user's and remembered addresses, and which are the user's. */
    private List<String> addresses = new ArrayList<>();
    private List<String> mine = new ArrayList<>();

    EmailEndings(Context ctx, BigKeysView.Host host, PanelHost around, KeyStyle style) {
        super(ctx);
        this.host = host;
        this.around = around;
        this.style = style;
        setVisibility(GONE);
        strip = new LinearLayout(ctx);
        if (style.sideways) {
            strip.setOrientation(LinearLayout.VERTICAL);
            addView(strip, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            return;
        }
        strip.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView scroll = new HorizontalScrollView(ctx);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(strip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    /** Reads the addresses again: an e-mail address field was opened. */
    void loadAddresses() {
        if (!style.sideways) return;
        addresses = EmailAddresses.forKeys(getContext());
        mine = EmailAddresses.load(getContext()).mine;
    }

    /**
     * For the text before the cursor, {@code check} of it, and a freshly
     * copied address to offer first ({@code clip}, shown as {@code clipLabel};
     * null for none).
     */
    void show(CharSequence before, EmailAddresses.Check check, String clip, String clipLabel) {
        strip.removeAllViews();
        List<String> domains = EmailAddresses.domainsFor(EmailAddresses.domainPart(before));
        if (style.sideways) {
            showKeys(EmailAddresses.typed(before), domains, check, clip, clipLabel);
            return;
        }
        if (domains.isEmpty()) {
            // A freshly copied address, first: one tap writes it.
            if (clip != null) {
                add(clipLabel != null ? clipLabel : "📋 " + clip, Tone.MAIN, () -> {
                    host.pasteClipEmail();
                    around.refreshEmail();
                });
            }
            TextView message = new TextView(getContext());
            String text = checkText(getContext(), check);
            message.setText(text != null ? text : getContext().getString(R.string.email_chips_hint));
            message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            message.setTextColor(check == EmailAddresses.Check.OK ? style.accent() : style.quietText());
            message.setPadding(style.px(14), 0, style.px(14), 0);
            strip.addView(message);
            return;
        }
        for (String d : domains) add("@" + d, Tone.REPLY, () -> complete(d));
    }

    /**
     * Sideways, at most three: how the address is so far, once there is one,
     * then the addresses it may become (a freshly copied one first), then
     * the endings.
     */
    private void showKeys(String typed, List<String> domains, EmailAddresses.Check check, String clip, String clipLabel) {
        List<View> keys = new ArrayList<>();
        String text = checkText(getContext(), check);
        if (domains.isEmpty() && text != null) keys.add(message(text, check));
        if (clip != null && typed.isEmpty()) {
            keys.add(key(clipLabel != null ? clipLabel : "📋 " + clip, Tone.MAIN, () -> {
                host.pasteClipEmail();
                around.refreshEmail();
            }));
        }
        for (String a : EmailAddresses.startingWith(addresses, typed)) {
            // The endings keep two of the three.
            if (keys.size() == (domains.isEmpty() ? KEYS : 1)) break;
            if (a.equalsIgnoreCase(clip) && typed.isEmpty()) continue;
            TextView key = key(SpeakScreen.twoSizes(a), mine.contains(a) ? Tone.MAIN : Tone.REPLY, () -> {
                host.replaceBefore(typed.length(), a);
                around.refreshEmail();
            });
            key.setContentDescription(a);
            keys.add(key);
        }
        for (String d : domains) if (keys.size() < KEYS) keys.add(key("@" + d, Tone.REPLY, () -> complete(d)));
        if (keys.isEmpty()) keys.add(message(getContext().getString(R.string.email_chips_hint), check));
        // As far apart as the letters beside them.
        int gap = style.px(SuggestionBar.GAP) / 2;
        for (int i = 0; i < KEYS; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            lp.setMargins(gap, gap, gap, gap);
            strip.addView(i < keys.size() ? keys.get(i) : new View(getContext()), lp);
        }
    }

    private TextView message(String text, EmailAddresses.Check check) {
        TextView message = new FitTextView(getContext(), 15 * style.dp, 2);
        message.setText(text);
        message.setGravity(Gravity.CENTER);
        message.setTextColor(check == EmailAddresses.Check.OK ? style.accent() : style.quietText());
        return message;
    }

    private TextView key(CharSequence text, Tone tone, Runnable tap) {
        TextView key = style.textKey("", tone, 16 * style.dp, true);
        key.setText(text);
        key.setIncludeFontPadding(false);
        style.paint(key, tone, KeyStyle.ROUND_KEY);
        key.setOnClickListener(v -> tap.run());
        return key;
    }

    private void add(String text, Tone tone, Runnable tap) {
        TextView key = style.textKey(text, tone, 18 * style.dp, false);
        key.setPadding(style.px(14), 0, style.px(14), 0);
        key.setOnClickListener(v -> tap.run());
        int gap = style.px(6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, style.px(HEIGHT) - gap);
        lp.setMarginEnd(gap);
        strip.addView(key, lp);
    }

    /** The ending in place of what follows the @ now. */
    private void complete(String domain) {
        InputConnection ic = host.ic();
        if (ic == null) return;
        String typed = EmailAddresses.domainPart(ic.getTextBeforeCursor(120, 0));
        if (typed == null) return;
        host.replaceBefore(typed.length(), domain);
        around.refreshEmail();
    }

    /** What {@code check} says of an address; null for nothing. */
    static String checkText(Context ctx, EmailAddresses.Check check) {
        switch (check) {
            case OK: return ctx.getString(R.string.email_check_ok);
            case NO_AT: return ctx.getString(R.string.email_check_no_at);
            case NO_END: return ctx.getString(R.string.email_check_no_end);
            default: return null;
        }
    }
}
