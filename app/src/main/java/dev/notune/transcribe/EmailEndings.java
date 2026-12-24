package dev.notune.transcribe;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.InputConnection;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.notune.transcribe.KeyStyle.Tone;

import java.util.List;

/**
 * Over the letters in an e-mail address field: the endings that fit what
 * follows the @ (gmail.com…), or how the address is so far.
 */
@SuppressLint("ViewConstructor")
final class EmailEndings extends HorizontalScrollView {
    /** Its height, in dp. */
    static final int HEIGHT = 46;

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    private final LinearLayout strip;

    EmailEndings(Context ctx, BigKeysView.Host host, PanelHost around, KeyStyle style) {
        super(ctx);
        this.host = host;
        this.around = around;
        this.style = style;
        setHorizontalScrollBarEnabled(false);
        setVisibility(GONE);
        strip = new LinearLayout(ctx);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        addView(strip, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
    }

    /**
     * For the text before the cursor, {@code check} of it, and a freshly
     * copied address to offer first ({@code clip}, shown as {@code clipLabel};
     * null for none).
     */
    void show(CharSequence before, EmailAddresses.Check check, String clip, String clipLabel) {
        strip.removeAllViews();
        List<String> domains = EmailAddresses.domainsFor(EmailAddresses.domainPart(before));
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
