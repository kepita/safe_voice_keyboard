package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * E-mail address fields: the user's own addresses (set in Settings), the
 * ones typed before (remembered unless turned off), turning a dictation into
 * an address, and checking one. Kept in email_addresses.json, on the phone
 * only: left out of backups, and never in the metrics.
 */
final class EmailAddresses {
    private static final String TAG = "EmailAddresses";
    static final String FILE = "email_addresses.json";
    /** Remembered addresses kept, newest first. */
    static final int RECENT_MAX = 8;
    /** Address keys on the Speak screen: the five quick replies' places. */
    static final int KEYS = 5;
    /** The endings offered after the @, in this order. */
    static final String[] DOMAINS = {"gmail.com", "outlook.com", "hotmail.com", "hotmail.fr",
            "icloud.com", "orange.fr", "free.fr", "yahoo.fr", "ziggo.nl", "kpn.nl"};
    /** What holding .com offers. */
    static final String[] ENDINGS = {".com", ".fr", ".nl", ".be", ".org", ".net"};

    static final class Data {
        final List<String> mine = new ArrayList<>();
        final List<String> recent = new ArrayList<>();
        boolean remember = true;
    }

    private EmailAddresses() {}

    // --- Storage ------------------------------------------------------------------

    static Data load(Context ctx) {
        Data d = new Data();
        String text = SecureStore.read(ctx, FILE);
        if (text == null) return d;
        try {
            JSONObject o = new JSONObject(text);
            readList(o.optJSONArray("mine"), d.mine);
            readList(o.optJSONArray("recent"), d.recent);
            d.remember = o.optBoolean("remember", true);
        } catch (JSONException e) {
            Log.w(TAG, "Could not read " + FILE, e);
        }
        return d;
    }

    private static void readList(JSONArray a, List<String> out) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "").trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
    }

    static boolean save(Context ctx, Data d) {
        try {
            JSONObject o = new JSONObject();
            o.put("mine", new JSONArray(d.mine));
            o.put("recent", new JSONArray(d.recent));
            o.put("remember", d.remember);
            return SecureStore.write(ctx, FILE, o.toString());
        } catch (JSONException e) {
            Log.w(TAG, "Could not save " + FILE, e);
            return false;
        }
    }

    /** The Speak screen's address keys: the user's own first, then remembered ones. */
    static List<String> forKeys(Context ctx) {
        Data d = load(ctx);
        List<String> out = new ArrayList<>();
        for (String a : d.mine) if (out.size() < KEYS && !out.contains(a)) out.add(a);
        if (d.remember) {
            for (String a : d.recent) if (out.size() < KEYS && !out.contains(a)) out.add(a);
        }
        return out;
    }

    static boolean isMine(Context ctx, String address) {
        return load(ctx).mine.contains(address);
    }

    /** Keeps the complete addresses found in an e-mail field's text, newest first. */
    static void remember(Context ctx, CharSequence fieldText) {
        if (fieldText == null) return;
        List<String> found = findAll(fieldText.toString());
        if (found.isEmpty()) return;
        Data d = load(ctx);
        if (!d.remember) return;
        boolean changed = false;
        for (String a : found) {
            if (d.mine.contains(a)) continue;
            if (!d.recent.isEmpty() && d.recent.get(0).equals(a)) continue;
            d.recent.remove(a);
            d.recent.add(0, a);
            changed = true;
        }
        while (d.recent.size() > RECENT_MAX) d.recent.remove(d.recent.size() - 1);
        if (changed) save(ctx, d);
    }

    // --- Addresses ------------------------------------------------------------------

    private static final Pattern ADDRESS = Pattern.compile(
            "[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}");

    /** Every complete address in the text, lower case, once each. */
    static List<String> findAll(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = ADDRESS.matcher(text);
        while (m.find()) {
            String a = m.group().toLowerCase(Locale.ROOT);
            if (!out.contains(a)) out.add(a);
        }
        return out;
    }

    /** True for one complete address (and nothing else). */
    static boolean isComplete(String text) {
        return text != null && ADDRESS.matcher(text.trim()).matches();
    }

    /** What {@link #check} found: nothing to say, complete, no @, no ending. */
    enum Check { NONE, OK, NO_AT, NO_END }

    /**
     * The address being written: the text before the cursor back to the
     * last space, comma or semicolon (recipients are separated by them).
     */
    static String typed(CharSequence before) {
        if (before == null) return "";
        String s = before.toString();
        return s.substring(Math.max(s.lastIndexOf(','), Math.max(s.lastIndexOf(';'), lastSpace(s))) + 1);
    }

    /** Those of {@code addresses} that start with what is {@code typed} and go on: all of them for nothing yet. */
    static List<String> startingWith(List<String> addresses, String typed) {
        String t = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String a : addresses) {
            if (a.length() > t.length() && a.toLowerCase(Locale.ROOT).startsWith(t)) out.add(a);
        }
        return out;
    }

    /** What there is to say of the address before the cursor. */
    static Check check(CharSequence before) {
        String a = typed(before);
        if (a.isEmpty()) return Check.NONE;
        if (a.indexOf('@') < 0) return Check.NO_AT;
        return isComplete(a) ? Check.OK : Check.NO_END;
    }

    private static int lastSpace(String s) {
        for (int i = s.length() - 1; i >= 0; i--) if (Character.isWhitespace(s.charAt(i))) return i;
        return -1;
    }

    /**
     * What has been typed after the @ of the address before the cursor, or
     * null when there is no @ there (then no ending is offered).
     */
    static String domainPart(CharSequence before) {
        if (before == null) return null;
        String s = before.toString();
        int at = s.lastIndexOf('@');
        if (at < 0) return null;
        String part = s.substring(at + 1);
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == ';') return null;
        }
        return part.toLowerCase(Locale.ROOT);
    }

    /** The endings that start with what was typed after the @ (not the one already complete). */
    static List<String> domainsFor(String part) {
        List<String> out = new ArrayList<>();
        if (part == null) return out;
        for (String d : DOMAINS) if (d.startsWith(part) && !d.equals(part)) out.add(d);
        return out;
    }

    // --- Dictation ------------------------------------------------------------------

    /** Spoken signs, longest first: French, English, Dutch. */
    private static final String[][] SIGNS = {
            {"tiret bas", "_"}, {"liggend streepje", "_"}, {"underscore", "_"}, {"under score", "_"},
            {"trait d'union", "-"}, {"a commercial", "@"},
            {"apenstaartje", "@"}, {"arrobase", "@"}, {"arobase", "@"}, {"at", "@"},
            {"point", "."}, {"punt", "."}, {"dot", "."},
            {"streepje", "-"}, {"tiret", "-"}, {"dash", "-"}, {"hyphen", "-"},
    };

    /**
     * A dictation in an e-mail field, as an address: "jean point dupont
     * arobase gmail point com" → "jean.dupont@gmail.com". The spoken signs
     * become signs, letters spelled one by one join up ("j e a n" → "jean"),
     * and the result is lower case, without spaces or a final full stop.
     */
    static String fromSpeech(String text) {
        if (text == null) return "";
        String t = " " + text.toLowerCase(Locale.ROOT).replaceAll("[,;:!?…]", " ") + " ";
        // A full stop the speech model added (its own "point" was already a word).
        t = t.replaceAll("\\.(\\s|$)", " ");
        for (String[] s : SIGNS) {
            t = t.replaceAll("(?<![\\p{L}\\p{N}])" + Pattern.quote(s[0]) + "(?![\\p{L}\\p{N}])", " " + s[1] + " ");
        }
        return t.replaceAll("\\s+", "").replaceAll("\\.+$", "");
    }
}
