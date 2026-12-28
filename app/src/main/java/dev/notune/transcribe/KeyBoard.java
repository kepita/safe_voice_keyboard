package dev.notune.transcribe;

import static dev.notune.transcribe.KeyboardLayouts.DOT_COM;
import static dev.notune.transcribe.KeyboardLayouts.DOT_FR;
import static dev.notune.transcribe.KeyboardLayouts.K_BACK;
import static dev.notune.transcribe.KeyboardLayouts.K_ENTER;
import static dev.notune.transcribe.KeyboardLayouts.K_HOLE;
import static dev.notune.transcribe.KeyboardLayouts.K_NEXT;
import static dev.notune.transcribe.KeyboardLayouts.K_PAGE;
import static dev.notune.transcribe.KeyboardLayouts.K_PASTE;
import static dev.notune.transcribe.KeyboardLayouts.K_SHIFT;
import static dev.notune.transcribe.KeyboardLayouts.K_SPACE;
import static dev.notune.transcribe.KeyboardLayouts.K_SPEAK;
import static dev.notune.transcribe.KeyboardLayouts.LETTERS;
import static dev.notune.transcribe.KeyboardLayouts.NUMBERS;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import androidx.appcompat.content.res.AppCompatResources;

import dev.notune.transcribe.KeyStyle.Tone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The letters, the numbers and the symbols: tall keys that type when the
 * finger lifts.
 *
 * <p>The keys are drawn, edge to edge with no gaps between their touch
 * areas. Pressing shows the key under the finger in a bubble; sliding
 * moves it; lifting the finger types it. The touch counts a little higher
 * than the finger's centre, where people aim. Holding a vowel offers its
 * accents: slide onto one and lift.
 */
@SuppressLint("ViewConstructor")
final class KeyBoard extends View {
    /** Two taps on shift this close together lock capitals. */
    private static final long CAPS_LOCK_DOUBLE_TAP_MS = 400;
    /** Holding the space bar this long opens the settings. */
    private static final long SETTINGS_HOLD_MS = 800;
    /** The numbers held on the letters' top row, left to right. */
    private static final String DIGITS = "1234567890";
    /** Held on the number pad, 0 gives + (as on a phone's dial pad). */
    private static final String PLUS = "+";
    /** A finger this far off the keys, in dp, still means the nearest one. */
    private static final int HOLE_REACH = 14;
    /** "key@width": a width only when a number follows the @, so the @ key itself survives. */
    private static final Pattern KEY_WIDTH = Pattern.compile("^(.+)@([\\d.]+)$");

    private final BigKeysView.Host host;
    private final PanelHost around;
    private final KeyStyle style;
    private final float dp;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** The language of the keys: how its letters become capitals. */
    private final Locale locale;
    private final boolean liftToType;
    /** Held delete: one more word this often (Settings › Keyboard). */
    private final long deleteRepeat;
    private final KeyLayout letters;
    /** The layout shown: this board's (letters, numbers, symbols), or another, which hides it. */
    private int layout = KeyboardLayouts.VOICE;
    /** The symbols page shown: 0 (everyday) or 1 (more). */
    private int symbolPage;
    /** In an e-mail address field: @ . .com keys. */
    private boolean email;
    /** A phone number field: the number pad's comma is + . */
    private boolean phone;
    /** A freshly copied code's label ("📋 482 913"): the number pad's space key pastes it; null for none. */
    private String pasteOffer;

    private String[][] rows;
    private RectF[][] rects;
    private String[][] values;
    private int pressedRow = -1;
    private int pressedKey = -1;
    private boolean shift;
    /** Shift double-tapped: capitals until it is tapped again. */
    private boolean capsLock;
    private long lastShiftTap;
    private String[] accents;
    private RectF[] accentRects;
    private int accent = -1;
    /** The first option was lit when they opened: lifting without sliding types it. */
    private boolean accentLit;
    /** The held key's sides. */
    private float heldLeft;
    private float heldRight;
    private boolean typedOnPress;
    private final float aim;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmp = new RectF();
    /** Delete held: the word before the cursor, then one more every so often (Settings). */
    private boolean wordsDeleted;
    private final Runnable repeat = new Runnable() {
        @Override
        public void run() {
            wordsDeleted = true;
            host.deleteWord();
            handler.postDelayed(this, deleteRepeat);
        }
    };
    private final Runnable showAccents = this::openAccents;
    /** The space bar held: the settings, and the finger's lift types nothing. */
    private final Runnable openSettings = this::openSettings;
    /** The paste key held: the space it replaces, and the finger's lift does nothing. */
    private final Runnable pasteHeld = this::pasteHeld;
    /** The corner key held: the layout menu, and the finger's lift does nothing. */
    private final Runnable layoutMenu = this::openLayoutMenu;

    /** @param letters the letters of the keys' language */
    KeyBoard(Context c, BigKeysView.Host host, PanelHost around, KeyStyle style, KeyLayout letters) {
        super(c);
        this.host = host;
        this.around = around;
        this.style = style;
        this.letters = letters;
        rows = letterBoard();
        dp = style.dp;
        locale = getResources().getConfiguration().getLocales().get(0);
        liftToType = BigKeysPrefs.liftToType(c);
        deleteRepeat = BigKeysPrefs.deleteRepeatMs(c);
        aim = 6 * dp;
        text.setTextAlign(Paint.Align.CENTER);
        setVisibility(GONE);
        setClickable(true);
        setFocusable(true);
        setContentDescription(getResources().getString(R.string.big_board_desc) + ". "
                + getResources().getString(R.string.big_space_desc));
    }

    /** Shows a layout of its own, on its first page; any other hides it. */
    void show(int layout) {
        this.layout = layout;
        symbolPage = 0;
        boolean mine = KeyboardLayouts.isBoard(layout);
        setVisibility(mine ? VISIBLE : GONE);
        if (mine) refreshRows();
        else cancel();
    }

    /** An e-mail address field (or not): @ . .com in place of comma and space. */
    void setEmailMode(boolean on) {
        email = on;
        if (layout == LETTERS) refreshRows();
    }

    /** A phone number field (or not): the number pad's comma becomes + there. */
    void setPhoneMode(boolean on) {
        if (phone == on) return;
        phone = on;
        if (layout == NUMBERS) refreshRows();
    }

    /** See {@link BigKeysView#setPasteOffer}. */
    void setPasteOffer(String label) {
        if (Objects.equals(pasteOffer, label)) return;
        pasteOffer = label;
        if (layout == NUMBERS) refreshRows();
    }

    /** The keys of the layout shown, as the field and the page want them; shift goes off. */
    private void refreshRows() {
        if (layout == LETTERS) rows = letterBoard();
        else if (layout == NUMBERS && style.sideways) rows = KeyboardLayouts.sideNumbers(symbolPage, pasteOffer != null);
        else if (layout == NUMBERS) rows = KeyboardLayouts.numberPad(phone, pasteOffer != null);
        else rows = KeyboardLayouts.symbols(symbolPage);
        shift = false;
        capsLock = false;
        cancel();
        layoutKeys();
        invalidate();
    }

    private String[][] letterBoard() {
        if (style.sideways) return KeyboardLayouts.sideLetters(letters, email);
        String[][] board = KeyboardLayouts.letterBoard(letters);
        return email ? KeyboardLayouts.emailBoard(board) : board;
    }

    /** Letters: shift set by the text before the cursor (caps lock stays as it is). */
    void autoShift(boolean on) {
        if (capsLock || shift == on) return;
        shift = on;
        invalidate();
    }

    void cancel() {
        handler.removeCallbacks(repeat);
        handler.removeCallbacks(showAccents);
        handler.removeCallbacks(openSettings);
        handler.removeCallbacks(layoutMenu);
        handler.removeCallbacks(pasteHeld);
        pressedRow = -1;
        pressedKey = -1;
        if (accents != null) around.optionsShown(false);
        accents = null;
        accent = -1;
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacksAndMessages(null);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutKeys();
    }

    private void layoutKeys() {
        int w = getWidth();
        int h = getHeight();
        rects = new RectF[rows.length][];
        values = new String[rows.length][];
        float rowH = h / (float) rows.length;
        for (int r = 0; r < rows.length; r++) {
            float total = 0;
            float[] widths = new float[rows[r].length];
            values[r] = new String[rows[r].length];
            for (int k = 0; k < rows[r].length; k++) {
                Matcher m = KEY_WIDTH.matcher(rows[r][k]);
                if (m.matches()) {
                    values[r][k] = m.group(1);
                    widths[k] = Float.parseFloat(m.group(2));
                } else {
                    values[r][k] = rows[r][k];
                    widths[k] = 1f;
                }
                total += widths[k];
            }
            rects[r] = new RectF[rows[r].length];
            float x = 0;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            for (int k = 0; k < rows[r].length; k++) {
                float kw = w * widths[k] / total;
                float left = rtl ? w - x - kw : x;
                rects[r][k] = new RectF(left, r * rowH, left + kw, (r + 1) * rowH);
                x += kw;
            }
        }
    }

    private int[] hit(float x, float y) {
        if (rects == null || rects.length == 0) return null;
        float rowH = getHeight() / (float) rects.length;
        int r = Math.max(0, Math.min(rects.length - 1, (int) ((y - aim) / rowH)));
        for (int k = 0; k < rects[r].length; k++) {
            if (!rects[r][k].contains(x, rects[r][k].centerY())) continue;
            return K_HOLE.equals(values[r][k]) ? besideHole(r, k, x) : new int[] {r, k};
        }
        // Past the edge: the nearest key of the row.
        return new int[] {r, x < getWidth() / 2f ? 0 : rects[r].length - 1};
    }

    /** Just off a key, in the room beside it: that key. Further off: none. */
    private int[] besideHole(int r, int k, float x) {
        RectF hole = rects[r][k];
        boolean leftSide = x < hole.centerX();
        if ((leftSide ? x - hole.left : hole.right - x) > HOLE_REACH * dp) return null;
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        return new int[] {r, leftSide != rtl ? k - 1 : k + 1};
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                around.keyUsed();
                int[] k = hit(e.getX(), e.getY());
                if (k == null) return true;
                press(k[0], k[1]);
                String v = values[k[0]][k[1]];
                if (v.equals(K_BACK)) {
                    // As on the Speak screen: a tap is a letter (on lift), held is word by word.
                    wordsDeleted = false;
                    handler.postDelayed(repeat, DeleteHold.WORD_MS);
                } else if (!liftToType && !v.equals(K_NEXT) && !v.equals(K_PASTE) && !v.equals(K_SPEAK)
                        && !(layout == LETTERS && (v.equals(".") || v.equals(DOT_COM)))) {
                    // (The Speak key, the corner key, the letters' full stop and .com
                    // go on lift even here: held, they open the menu, the punctuation and
                    // the endings.)
                    typedOnPress = true;
                    act(v);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (pressedRow < 0) return true;
                if (accents != null) {
                    accent = accentAt(e.getX(), e.getY());
                    invalidate();
                    return true;
                }
                if (!liftToType || K_BACK.equals(values[pressedRow][pressedKey])) return true;
                int[] k = hit(e.getX(), e.getY());
                if (k != null && (k[0] != pressedRow || k[1] != pressedKey)) press(k[0], k[1]);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (pressedRow < 0) return true;
                String v = values[pressedRow][pressedKey];
                String[] shown = accents;
                int chosen = accents != null ? accentAt(e.getX(), e.getY()) : -1;
                boolean pressed = typedOnPress;
                boolean held = wordsDeleted;
                cancel();
                typedOnPress = false;
                if (shown != null) {
                    if (chosen >= 0) {
                        // The letter typed on press gives way to the accent (or number).
                        if (pressed) host.deleteBackward();
                        String c = shown[chosen];
                        if (".".equals(v)) {
                            if (".".equals(c)) host.punctuation(".");
                            else host.typeMark(c);
                        } else if (DOT_COM.equals(v) || isDigit(c)) {
                            host.type(c);
                        } else {
                            typeLetter(c);
                        }
                    }
                } else if (v.equals(K_BACK)) {
                    if (!held) host.deleteBackward();
                } else if (!pressed) {
                    act(v);
                }
                performClick();
                if (email && layout == LETTERS) around.refreshEmail();
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                cancel();
                typedOnPress = false;
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void press(int r, int k) {
        pressedRow = r;
        pressedKey = k;
        handler.removeCallbacks(showAccents);
        handler.removeCallbacks(openSettings);
        handler.removeCallbacks(layoutMenu);
        if (KeyboardLayouts.ACCENTS.containsKey(values[r][k])
                || (layout == LETTERS && (".".equals(values[r][k]) || DOT_COM.equals(values[r][k])))
                || digitFor(r, k) != null || plusHold(r, k)) {
            // The phone's long-press time
            // (Settings → Accessibility → Touch & hold delay).
            handler.postDelayed(showAccents, ViewConfiguration.getLongPressTimeout());
        } else if (K_SPACE.equals(values[r][k])) {
            handler.postDelayed(openSettings, SETTINGS_HOLD_MS);
        } else if (K_PASTE.equals(values[r][k])) {
            handler.postDelayed(pasteHeld, ViewConfiguration.getLongPressTimeout());
        } else if (K_NEXT.equals(values[r][k])) {
            handler.postDelayed(layoutMenu, ViewConfiguration.getLongPressTimeout());
        }
        invalidate();
    }

    /**
     * The held key's options, in a row over it: a top-row letter's number
     * first (lit: hold and lift types it), then the plain letter when
     * lifting types, then a vowel's (or c's) accents; the full stop's
     * punctuation; .com's other endings.
     */
    private void openAccents() {
        if (pressedRow < 0) return;
        String base = values[pressedRow][pressedKey];
        String digit = digitFor(pressedRow, pressedKey);
        if (plusHold(pressedRow, pressedKey)) {
            // The number pad's 0: + first and lit, so hold and lift types it; 0 beside it.
            openOptions(liftToType ? new String[]{PLUS, base} : new String[]{PLUS}, 0);
            return;
        }
        String[] marks = ".".equals(base) ? KeyboardLayouts.PUNCTUATION
                : DOT_COM.equals(base) ? Arrays.copyOfRange(EmailAddresses.ENDINGS, 1,
                        EmailAddresses.ENDINGS.length)
                : KeyboardLayouts.ACCENTS.get(base);
        if (marks == null) marks = new String[0];
        if (marks.length == 0 && digit == null) return;
        List<String> list = new ArrayList<>();
        if (digit != null) list.add(digit);
        // The plain key, so lifting without sliding can still type it (.com
        // and the full stop act on lift in both modes).
        if (liftToType || DOT_COM.equals(base) || ".".equals(base)) {
            if (digit == null || liftToType) list.add(base);
        }
        list.addAll(Arrays.asList(marks));
        // The number (or, lifting, the plain key) is lit: lifting without sliding types it.
        openOptions(list.toArray(new String[0]),
                liftToType || digit != null || DOT_COM.equals(base) || ".".equals(base) ? 0 : -1);
    }

    /** The held key's options {@code opts} in a row over it, {@code lit} lit (-1: none). */
    private void openOptions(String[] opts, int lit) {
        RectF key = rects[pressedRow][pressedKey];
        float cw = optionWidth(key.left, key.right, getWidth(), opts.length);
        float ch = key.height();
        float top = Math.max(0, key.top - ch);
        float[] lefts = optionLefts(key.left, key.right, getWidth(), opts.length, cw);
        accentRects = new RectF[opts.length];
        for (int i = 0; i < opts.length; i++) {
            accentRects[i] = new RectF(lefts[i], top, lefts[i] + cw, top + ch);
        }
        accents = opts;
        accent = lit;
        accentLit = lit == 0;
        heldLeft = key.left;
        heldRight = key.right;
        around.optionsShown(true);
        // A buzz says the accents are there.
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    /** Where a bubble over {@code key} may go: sideways, the letters' own half, beside the words over the board. */
    private RectF half(RectF key) {
        RectF all = new RectF(0, 0, getWidth(), getHeight());
        if (!style.sideways || layout != LETTERS) return all;
        float side = getWidth() * KeyboardLayouts.HALF / (2 * KeyboardLayouts.HALF + KeyboardLayouts.MIDDLE);
        if (key.centerX() < all.centerX()) all.right = side;
        else all.left = all.right - side;
        return all;
    }

    /**
     * How wide each of a held key's {@code n} options is: as the key, or
     * narrower when they wouldn't fit on the board (the wide .com key's
     * endings). A little narrower too if that keeps them all on their side of
     * the key, each where it is known to be (the full stop's marks).
     */
    static float optionWidth(float keyLeft, float keyRight, float width, int n) {
        float w = Math.min(keyRight - keyLeft, width / n);
        float snug = keyRight / n;
        return keyLeft + n * w > width && snug < w && snug > w * 0.9f ? snug : w;
    }

    /**
     * Where a held key's {@code n} options go in the row over it, each
     * {@code cw} wide: the first over the key, the others away from the
     * nearer edge of the board. Those that don't fit on that side go on past
     * the key's other side, and the row moves over if it must.
     */
    static float[] optionLefts(float keyLeft, float keyRight, float width, int n, float cw) {
        boolean rightwards = keyLeft + n * cw <= width;
        float first = rightwards ? keyLeft : keyRight - cw;
        // The first one, and those beside it on the usual side.
        int beside = rightwards ? n : Math.max(1, Math.min(n, (int) (keyRight / cw + 0.0001f)));
        float end = first + (n - beside + 1) * cw;
        float shift = rightwards ? 0 : Math.min(0, width - end);
        float[] lefts = new float[n];
        for (int i = 0; i < n; i++) {
            float steps = rightwards ? i : i < beside ? -i : i - beside + 1;
            lefts[i] = first + steps * cw + shift;
        }
        return lefts;
    }

    private void openSettings() {
        cancel();
        typedOnPress = false;
        host.openSettings();
    }

    private void pasteHeld() {
        cancel();
        typedOnPress = false;
        host.type(" ");
    }

    private void openLayoutMenu() {
        cancel();
        typedOnPress = false;
        around.openMenu();
    }

    private int accentAt(float x, float y) {
        if (accentRects == null) return -1;
        RectF first = accentRects[0];
        // Anywhere from the row's top to the bottom of the held key counts.
        if (y < first.top - first.height() || y > first.bottom + first.height() * 1.5f) return -1;
        // Still on the held key itself: its first option, also where narrower ones share its place.
        if (accentLit && y > first.bottom && x >= heldLeft && x < heldRight) return 0;
        for (int i = 0; i < accentRects.length; i++) {
            if (x >= accentRects[i].left && x < accentRects[i].right) return i;
        }
        return -1;
    }

    private void act(String v) {
        switch (v) {
            case K_SHIFT: {
                // Tap: one capital. Double-tap: capitals until shift is tapped again.
                long now = SystemClock.uptimeMillis();
                if (capsLock) {
                    capsLock = false;
                    shift = false;
                } else if (shift && now - lastShiftTap <= CAPS_LOCK_DOUBLE_TAP_MS) {
                    capsLock = true;
                } else {
                    shift = !shift;
                }
                lastShiftTap = now;
                invalidate();
                break;
            }
            case K_NEXT:
                around.nextLayout();
                break;
            case K_PAGE:
                symbolPage = 1 - symbolPage;
                refreshRows();
                break;
            case K_SPACE:
                host.type(" ");
                break;
            case K_PASTE:
                host.pasteOffer();
                break;
            case K_ENTER:
                host.pressEnter();
                break;
            case K_SPEAK:
                host.speakFromKeys();
                break;
            case K_BACK:
                host.deleteBackward();
                break;
            default:
                if (layout == LETTERS && (v.equals(",") || v.equals("."))) host.punctuation(v);
                else if (DOT_COM.equals(v) || DOT_FR.equals(v) || "@".equals(v)) host.type(v);
                else typeLetter(v);
                break;
        }
        if (email && layout == LETTERS) around.refreshEmail();
    }

    private void typeLetter(String v) {
        boolean capital = shift && layout == LETTERS;
        host.type(capital ? v.toUpperCase(locale) : v);
        if (capital && !capsLock) {
            shift = false;
            invalidate();
        }
    }

    private String label(String v) {
        switch (v) {
            case K_SPACE: return getResources().getString(R.string.big_space);
            case K_PASTE: return pasteOffer;
            case K_NEXT: return around.nextLabel();
            case K_PAGE: return symbolPage == 0 ? "1/2" : "2/2";
            case K_ENTER: return null;
            case K_BACK: return null;
            case K_SHIFT: return null;
            case K_SPEAK: return null;
            default: return shift && layout == LETTERS ? v.toUpperCase(locale) : v;
        }
    }

    private int icon(String v) {
        switch (v) {
            case K_BACK: return R.drawable.ic_backspace;
            case K_ENTER: return R.drawable.ic_enter;
            case K_SPEAK: return R.drawable.ic_mic;
            case K_SHIFT: return capsLock ? R.drawable.ic_shift_lock
                    : shift ? R.drawable.ic_shift_on : R.drawable.ic_shift;
            default: return 0;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (rects == null) return;
        float inset = 2.5f * dp;
        float radius = KeyStyle.ROUND_SMALL * dp;
        float rowH = getHeight() / (float) rects.length;
        // Sideways the keys are low: what is on them takes more of their height.
        float big = style.sideways ? 1.25f : 1f;
        for (int r = 0; r < rects.length; r++) {
            for (int k = 0; k < rects[r].length; k++) {
                String v = values[r][k];
                if (K_HOLE.equals(v)) continue;
                boolean pressed = r == pressedRow && k == pressedKey;
                Tone tone = tone(v, pressed);
                int fg = style.text(tone);
                tmp.set(rects[r][k]);
                tmp.inset(inset, inset);
                fill.setColor(style.key(tone));
                canvas.drawRoundRect(tmp, radius, radius, fill);
                int ic = icon(v);
                if (ic != 0) {
                    drawIcon(canvas, ic, tmp, fg, Math.min(rowH * 0.36f * big, 34 * dp));
                } else {
                    String l = label(v);
                    float max = v.length() == 1 ? Math.min(rowH * 0.42f * big, tmp.width() * 0.62f)
                            : Math.min(rowH * 0.26f * big, 22 * dp);
                    drawText(canvas, l, tmp, fg, max);
                }
                int hintColor = pressed ? fg : style.quietText();
                String digit = digitFor(r, k);
                if (digit != null) drawCornerHint(canvas, tmp, digit, hintColor);
                else if (plusHold(r, k)) drawCornerHint(canvas, tmp, PLUS, hintColor);
                else if (layout == LETTERS && v.equals(".")) {
                    drawCornerHint(canvas, tmp, getResources().getString(R.string.ime_dot_more), hintColor);
                } else if (layout == LETTERS && v.equals(DOT_COM)) {
                    drawCornerHint(canvas, tmp, "…", hintColor);
                }
            }
        }
        if (accents != null) {
            drawAccents(canvas, radius);
        } else if (liftToType && pressedRow >= 0) {
            drawBubble(canvas, radius);
        }
    }

    private Tone tone(String v, boolean pressed) {
        if (pressed) return Tone.PRESSED;
        if (v.equals(K_ENTER) || v.equals(K_SPEAK)) return Tone.MAIN;
        if (v.equals(K_NEXT) || v.equals(K_PAGE) || v.equals(K_PASTE) || (v.equals(K_SHIFT) && shift)) {
            return Tone.REPLY;
        }
        return v.length() > 1 && v.startsWith("{") ? Tone.TOOL : Tone.TYPE;
    }

    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * What holding a key gives, small in its top-right corner: a top-row
     * letter's number, the full stop's "!?", .com's "…".
     */
    private void drawCornerHint(Canvas canvas, RectF box, String hint, int color) {
        hintPaint.setTypeface(Typeface.DEFAULT_BOLD);
        hintPaint.setTextAlign(Paint.Align.RIGHT);
        hintPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11,
                getResources().getDisplayMetrics()));
        hintPaint.setColor(color);
        canvas.drawText(hint, box.right - 5 * dp, box.top + 4 * dp - hintPaint.ascent(), hintPaint);
    }

    /** A top-row letter's number on the letters layout (1 to 0), or null. */
    private String digitFor(int r, int k) {
        if (layout != LETTERS || r != 0 || values == null) return null;
        String v = values[r][k];
        if (v.length() != 1 || !Character.isLetter(v.charAt(0))) return null;
        // Sideways, the room for the words is in between.
        if (style.sideways && k > KeyboardLayouts.HALF) k--;
        return k < DIGITS.length() ? String.valueOf(DIGITS.charAt(k)) : null;
    }

    /** The number pad's 0: held, it gives + . */
    private boolean plusHold(int r, int k) {
        return layout == NUMBERS && values != null && "0".equals(values[r][k]);
    }

    private boolean isDigit(String s) {
        return s.length() == 1 && Character.isDigit(s.charAt(0));
    }

    private void drawText(Canvas canvas, String l, RectF box, int color, float maxPx) {
        if (l == null) return;
        text.setColor(color);
        text.setTextSize(maxPx);
        float w = text.measureText(l);
        if (w > box.width() * 0.9f) text.setTextSize(maxPx * box.width() * 0.9f / w);
        Paint.FontMetrics fm = text.getFontMetrics();
        canvas.drawText(l, box.centerX(), box.centerY() - (fm.ascent + fm.descent) / 2f, text);
    }

    private void drawIcon(Canvas canvas, int res, RectF box, int color, float size) {
        Drawable d = AppCompatResources.getDrawable(getContext(), res);
        if (d == null) return;
        d = d.mutate();
        d.setTint(color);
        int s = Math.round(size);
        int x = Math.round(box.centerX() - s / 2f);
        int y = Math.round(box.centerY() - s / 2f);
        d.setBounds(x, y, x + s, y + s);
        d.draw(canvas);
    }

    /** The pressed key, big, above the finger. */
    private void drawBubble(Canvas canvas, float radius) {
        String v = values[pressedRow][pressedKey];
        RectF key = rects[pressedRow][pressedKey];
        float bw = Math.max(key.width() * 1.3f, 60 * dp);
        float bh = key.height() * 1.05f;
        RectF room = K_SPEAK.equals(v) ? new RectF(0, 0, getWidth(), 0) : half(key);
        float left = Math.max(room.left, Math.min(room.right - bw, key.centerX() - bw / 2f));
        float top = Math.max(0, key.top - bh * 0.85f);
        tmp.set(left, top, left + bw, top + bh);
        fill.setColor(style.key(Tone.PRESSED));
        fill.setShadowLayer(8 * dp, 0, 2 * dp, 0x55000000);
        canvas.drawRoundRect(tmp, radius * 1.4f, radius * 1.4f, fill);
        fill.clearShadowLayer();
        int fg = style.text(Tone.PRESSED);
        int ic = icon(v);
        if (ic != 0) {
            drawIcon(canvas, ic, tmp, fg, Math.min(bh * 0.45f, 40 * dp));
        } else {
            String l = label(v);
            drawText(canvas, l, tmp, fg, l != null && l.length() <= 2 ? bh * 0.55f : Math.min(bh * 0.3f, 24 * dp));
        }
    }

    private void drawAccents(Canvas canvas, float radius) {
        tmp.set(accentRects[0]);
        for (RectF r : accentRects) tmp.union(r);
        fill.setColor(style.key(Tone.MAIN));
        fill.setShadowLayer(8 * dp, 0, 2 * dp, 0x55000000);
        canvas.drawRoundRect(tmp, radius, radius, fill);
        fill.clearShadowLayer();
        for (int i = 0; i < accents.length; i++) {
            RectF r = accentRects[i];
            int fg = style.text(Tone.MAIN);
            if (i == accent) {
                tmp.set(r);
                tmp.inset(3 * dp, 3 * dp);
                fill.setColor(style.key(Tone.PRESSED));
                canvas.drawRoundRect(tmp, radius, radius, fill);
                fg = style.text(Tone.PRESSED);
            }
            String a = shift ? accents[i].toUpperCase(locale) : accents[i];
            drawText(canvas, a, r, fg, Math.min(r.height() * 0.45f, r.width() * 0.6f));
        }
    }
}
