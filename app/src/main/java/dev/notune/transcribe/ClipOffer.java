package dev.notune.transcribe;

/**
 * A freshly copied code offered for one tap: on the letters as the main
 * suggestion, on the number pad in place of the space key. A code is 4 to
 * 8 digits, or letters and digits with at least one digit (spaces and
 * hyphens ignored: "482 913", "AB-12CD"). A clip a password manager marks
 * as sensitive is offered whatever it is, shown as "📋 ***". Offered for
 * {@link #FRESH_MS} after it was copied, and only until it is used.
 * Plain Java, for the JVM tests.
 */
final class ClipOffer {
    /** How long after it was copied a clip is offered. */
    static final long FRESH_MS = 5 * 60_000L;
    /** Longest sensitive clip offered (a password, not a document). */
    static final int MAX_SENSITIVE = 128;
    static final String MASK = "📋 ***";

    /** What goes in. */
    final String text;
    /** What the key shows. */
    final String label;
    /** This clip, to offer it once: when it was copied, and its text. */
    final String id;
    /** When the offer ends (the clip's copy time + {@link #FRESH_MS}). */
    final long until;

    private ClipOffer(String text, String label, String id, long until) {
        this.text = text;
        this.label = label;
        this.id = id;
        this.until = until;
    }

    /**
     * The offer for a clip copied at {@code copiedAt} (ms since the epoch),
     * or null: no code, too old, unknown time, or already used ({@code usedId}).
     */
    static ClipOffer of(String clip, boolean sensitive, long copiedAt, long now, String usedId) {
        String t = fresh(clip, copiedAt, now, usedId);
        if (t == null) return null;
        String id = id(t, copiedAt);
        String code = t.replaceAll("[\\s-]", "");
        if (code.matches("[A-Za-z0-9]{4,8}") && code.matches(".*\\d.*")) {
            return new ClipOffer(code, sensitive ? MASK : "📋 " + group(code), id, copiedAt + FRESH_MS);
        }
        if (sensitive && t.length() <= MAX_SENSITIVE && t.indexOf('\n') < 0) {
            return new ClipOffer(t, MASK, id, copiedAt + FRESH_MS);
        }
        return null;
    }

    /**
     * For e-mail fields: a copied e-mail address ("mailto:" left out), offered
     * the same way, or null.
     */
    static ClipOffer email(String clip, boolean sensitive, long copiedAt, long now, String usedId) {
        String t = fresh(clip, copiedAt, now, usedId);
        if (t == null) return null;
        String id = id(t, copiedAt);
        String a = t.regionMatches(true, 0, "mailto:", 0, 7) ? t.substring(7).trim() : t;
        if (!EmailAddresses.isComplete(a)) return null;
        return new ClipOffer(a, sensitive ? MASK : "📋 " + a, id, copiedAt + FRESH_MS);
    }

    /** The clip's text, trimmed, if copied in the last {@link #FRESH_MS} and not used yet; else null. */
    private static String fresh(String clip, long copiedAt, long now, String usedId) {
        if (clip == null || copiedAt <= 0 || now - copiedAt > FRESH_MS || now < copiedAt - 60_000L) return null;
        String t = clip.trim();
        if (t.isEmpty() || id(t, copiedAt).equals(usedId)) return null;
        return t;
    }

    private static String id(String text, long copiedAt) {
        return copiedAt + ":" + text.hashCode();
    }

    /** Digits in groups, easier to read and compare: 482913 → "482 913", 12345678 → "1234 5678". */
    static String group(String code) {
        if (!code.matches("\\d+")) return code;
        switch (code.length()) {
            case 6: return code.substring(0, 3) + " " + code.substring(3);
            case 8: return code.substring(0, 4) + " " + code.substring(4);
            default: return code;
        }
    }
}
