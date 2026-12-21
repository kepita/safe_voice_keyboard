package dev.notune.transcribe;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Tells from a dictation's text whether it came out in a language that isn't
 * one of the user's ("Only my languages"). Speech models that guess the
 * language by themselves sometimes write a sentence in the wrong one; the
 * keyboard then asks before typing it.
 *
 * <p>Two clues, both on the phone and on the text only:
 * <ul>
 *   <li>the writing system: Cyrillic, Greek, Chinese characters, Arabic… when
 *       none of the user's languages is written in it, the text is foreign;</li>
 *   <li>for the Latin and Cyrillic alphabets, the most common words of the
 *       languages with a word list ({@link #LISTED}): "the", "und", "de"…
 *       Only sure answers count: at least {@link #MIN_WORDS} words, most of
 *       them common words of one language and clearly fewer of any other.</li>
 * </ul>
 * Unsure means not foreign: a dictation is never held back on a guess.
 */
final class LanguageCheck {
    /** Fewer words than this are checked by their words only strictly ({@link #shortPhrase}). */
    static final int MIN_WORDS = 4;
    /** Fewer letters than this in a script without spaces (Chinese, Japanese) are never checked. */
    static final int MIN_CJK = 4;
    /** The most common words per language that count as its clue words. */
    static final int TOP_WORDS = 1000;

    /** The languages with a common word list (assets/common_words). */
    static final String[] LISTED = {"en", "fr", "de", "es", "it", "pt", "nl", "ru"};

    private LanguageCheck() {}

    /** A writing system, as far as the check needs it. */
    enum Script { LATIN, CYRILLIC, GREEK, ARABIC, HEBREW, HAN, KANA, HANGUL, THAI, DEVANAGARI, BENGALI, TAMIL, TELUGU, GEORGIAN, ARMENIAN, OTHER }

    /** The writing system a language is written in. */
    static Script scriptOf(String language) {
        switch (primary(language)) {
            case "ru": case "uk": case "bg": case "be": case "mk": case "kk": case "ky": case "mn": case "tg":
                return Script.CYRILLIC;
            case "el": return Script.GREEK;
            case "ar": case "fa": case "ur": case "ps": return Script.ARABIC;
            case "he": case "yi": return Script.HEBREW;
            case "zh": case "yue": return Script.HAN;
            case "ja": return Script.KANA;
            case "ko": return Script.HANGUL;
            case "th": return Script.THAI;
            case "hi": case "mr": case "ne": return Script.DEVANAGARI;
            case "bn": return Script.BENGALI;
            case "ta": return Script.TAMIL;
            case "te": return Script.TELUGU;
            case "ka": return Script.GEORGIAN;
            case "hy": return Script.ARMENIAN;
            default: return Script.LATIN;
        }
    }

    /** True if text in {@code script} can be in {@code language} (Serbian: both alphabets; Japanese: kanji too). */
    private static boolean writes(String language, Script script) {
        Script own = scriptOf(language);
        if (own == script) return true;
        String p = primary(language);
        if (p.equals("sr")) return script == Script.CYRILLIC;
        if (p.equals("ja")) return script == Script.HAN;
        return false;
    }

    private static Script scriptOf(int cp) {
        Character.UnicodeScript s;
        try {
            s = Character.UnicodeScript.of(cp);
        } catch (IllegalArgumentException e) {
            return Script.OTHER;
        }
        switch (s) {
            case LATIN: return Script.LATIN;
            case CYRILLIC: return Script.CYRILLIC;
            case GREEK: return Script.GREEK;
            case ARABIC: return Script.ARABIC;
            case HEBREW: return Script.HEBREW;
            case HAN: return Script.HAN;
            case HIRAGANA: case KATAKANA: return Script.KANA;
            case HANGUL: return Script.HANGUL;
            case THAI: return Script.THAI;
            case DEVANAGARI: return Script.DEVANAGARI;
            case BENGALI: return Script.BENGALI;
            case TAMIL: return Script.TAMIL;
            case TELUGU: return Script.TELUGU;
            case GEORGIAN: return Script.GEORGIAN;
            case ARMENIAN: return Script.ARMENIAN;
            default: return Script.OTHER;
        }
    }

    /**
     * The writing system of most of the text's letters (Japanese: Chinese
     * characters with any kana), or null when no system has 70 % of them.
     */
    static Script script(String text) {
        int[] counts = new int[Script.values().length];
        int letters = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            letters++;
            counts[scriptOf(cp).ordinal()]++;
        }
        if (letters == 0) return null;
        int kana = counts[Script.KANA.ordinal()];
        if (kana > 0) {
            // Japanese mixes kana and kanji.
            counts[Script.KANA.ordinal()] += counts[Script.HAN.ordinal()];
            counts[Script.HAN.ordinal()] = 0;
        }
        for (Script s : Script.values()) {
            if (s != Script.OTHER && counts[s.ordinal()] * 10 >= letters * 7) return s;
        }
        return null;
    }

    /** The language a script stands for when it is all there is to go on. */
    private static String languageOfScript(Script s) {
        switch (s) {
            case CYRILLIC: return "ru";
            case GREEK: return "el";
            case ARABIC: return "ar";
            case HEBREW: return "he";
            case HAN: return "zh";
            case KANA: return "ja";
            case HANGUL: return "ko";
            case THAI: return "th";
            case DEVANAGARI: return "hi";
            case BENGALI: return "bn";
            case TAMIL: return "ta";
            case TELUGU: return "te";
            case GEORGIAN: return "ka";
            case ARMENIAN: return "hy";
            default: return UNKNOWN;
        }
    }

    /** "Another language": foreign by its letters, with no word list to name it. */
    static final String UNKNOWN = "und";

    /** The text's words, lower case: letters with apostrophes and hyphens inside. */
    static String[] words(String text) {
        String t = text.toLowerCase(Locale.ROOT).replace('\u2019', '\'');
        t = t.replaceAll("[^\\p{L}'\\-]+", " ").trim();
        return t.isEmpty() ? new String[0] : t.split(" ");
    }

    /**
     * The words that can tell the language, lower case: names are left out
     * (a capital inside a sentence: "Amsterdam", "Paul"), they belong to
     * every language.
     */
    static String[] clueWords(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[\\p{L}][\\p{L}'\u2019\\-]*|[.!?\u2026]").matcher(text);
        boolean start = true;
        while (m.find()) {
            String w = m.group();
            if (!Character.isLetter(w.charAt(0))) {
                start = true;
                continue;
            }
            if (start || !Character.isUpperCase(w.codePointAt(0))) {
                out.add(w.toLowerCase(Locale.ROOT).replace('\u2019', '\''));
            }
            start = false;
        }
        return out.toArray(new String[0]);
    }

    /**
     * The listed language the text's words are surely in, or null. {@code top}
     * gives a language's clue words (its {@link #TOP_WORDS} most common ones).
     */
    static String detect(String text, Function<String, Set<String>> top) {
        String[] words = clueWords(text);
        if (words.length < MIN_WORDS) return null;
        String best = null;
        int bestHits = 0;
        int second = 0;
        for (String language : LISTED) {
            Set<String> clues = top.apply(language);
            if (clues == null || clues.isEmpty()) continue;
            int hits = 0;
            for (String w : words) {
                if (clues.contains(w)) hits++;
            }
            if (hits > bestHits) {
                second = bestHits;
                bestHits = hits;
                best = language;
            } else if (hits > second) {
                second = hits;
            }
        }
        // Most words are clue words of one language (half of them in a
        // short text, 40 % in a long one), and clearly more than of any
        // other (close languages share many: "la", "a", "por").
        int needed = words.length <= 6 ? (words.length + 1) / 2 : (words.length * 2 + 4) / 5;
        int lead = Math.max(2, words.length / 4);
        if (best == null || bestHits < Math.max(3, needed) || bestHits - second < lead) return null;
        return best;
    }

    /**
     * The language the text came out in when it is surely none of the
     * user's ({@code mine}, language codes), else null. {@link #UNKNOWN}
     * when the letters say foreign but no word list names the language.
     */
    static String foreign(String text, Collection<String> mine, Function<String, Set<String>> top) {
        if (text == null || mine == null || mine.isEmpty()) return null;
        // Any word in a writing system none of yours uses, however short the text.
        String odd = otherAlphabet(text, mine);
        if (odd != null) return odd;
        Script script = script(text);
        if (script == null) return null;
        if (script == Script.HAN || script == Script.KANA) {
            if (letters(text) < MIN_CJK) return null;
        } else if (words(text).length < MIN_WORDS) {
            return script == Script.LATIN || script == Script.CYRILLIC ? shortPhrase(text, mine, script, top) : null;
        }
        boolean written = false;
        for (String language : mine) {
            if (writes(language, script)) written = true;
        }
        if (!written) {
            // No language of yours is written like this.
            if (script == Script.LATIN || script == Script.CYRILLIC) {
                String heard = detect(text, top);
                if (heard != null) return heard;
            }
            return languageOfScript(script);
        }
        if (script != Script.LATIN && script != Script.CYRILLIC) return null;
        String heard = detect(text, top);
        if (heard == null || contains(mine, heard)) return null;
        // A language of yours with no word list may share the alphabet and
        // some words with the one heard ("de", "a", "in"): only a clear
        // majority of the heard language's own words counts then.
        for (String language : mine) {
            if (writes(language, script) && !listed(language) && !surely(text, heard, top)) return null;
        }
        return heard;
    }

    /**
     * A word (two letters or more) in a writing system none of your
     * languages is written in, even one word inside a sentence of yours
     * ("Bonjour привет"): the language it stands for, else null. Not the
     * Latin alphabet: names and brands in it belong to every language
     * ("Я купил iPhone").
     */
    static String otherAlphabet(String text, Collection<String> mine) {
        int[] counts = new int[Script.values().length];
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isLetter(cp)) continue;
            Script s = scriptOf(cp);
            if (s == Script.LATIN || s == Script.OTHER) continue;
            counts[s.ordinal()]++;
        }
        if (counts[Script.KANA.ordinal()] > 0) {
            // Japanese mixes kana and kanji.
            counts[Script.KANA.ordinal()] += counts[Script.HAN.ordinal()];
            counts[Script.HAN.ordinal()] = 0;
        }
        Script found = null;
        for (Script s : Script.values()) {
            if (counts[s.ordinal()] < 2) continue;
            boolean yours = false;
            for (String language : mine) {
                if (writes(language, s)) yours = true;
            }
            if (!yours && (found == null || counts[s.ordinal()] > counts[found.ordinal()])) found = s;
        }
        if (found == null) return null;
        // Cyrillic: Ukrainian has letters of its own (і ї є ґ).
        if (found == Script.CYRILLIC && text.matches("(?s).*[\u0456\u0457\u0454\u0491\u0406\u0407\u0404\u0490].*")) {
            return "uk";
        }
        return languageOfScript(found);
    }

    /** Fewer words than this are never checked ("Merci", a name). */
    static final int MIN_SHORT = 2;

    /**
     * A short text (2 or 3 words) in your alphabet is foreign only when every
     * word is a clue word of one listed language, and none is a clue word of
     * any of yours ("Danke schön", "Muchas gracias"; never "Bon appétit" or
     * "Ok merci"). Never with a language of yours that has no word list.
     */
    private static String shortPhrase(String text, Collection<String> mine, Script script,
                                      Function<String, Set<String>> top) {
        String[] words = clueWords(text);
        if (words.length < MIN_SHORT || words.length >= MIN_WORDS) return null;
        for (String language : mine) {
            if (writes(language, script) && !listed(language)) return null;
        }
        String only = null;
        for (String language : LISTED) {
            Set<String> clues = top.apply(language);
            if (clues == null || clues.isEmpty()) continue;
            boolean all = true;
            for (String w : words) {
                if (!clues.contains(w)) all = false;
            }
            if (!all) continue;
            if (only != null) return null; // two languages fit: unsure
            only = language;
        }
        if (only == null || contains(mine, only)) return null;
        for (String language : mine) {
            Set<String> clues = top.apply(primary(language));
            if (clues == null) continue;
            for (String w : words) {
                if (clues.contains(w)) return null;
            }
        }
        return only;
    }

    /** Two thirds of the words are clue words of {@code language}. */
    private static boolean surely(String text, String language, Function<String, Set<String>> top) {
        String[] words = clueWords(text);
        Set<String> clues = top.apply(language);
        int hits = 0;
        for (String w : words) {
            if (clues.contains(w)) hits++;
        }
        return hits * 3 >= words.length * 2;
    }

    private static boolean contains(Collection<String> mine, String language) {
        for (String l : mine) {
            if (primary(l).equals(language)) return true;
        }
        return false;
    }

    static boolean listed(String language) {
        String p = primary(language);
        for (String l : LISTED) {
            if (l.equals(p)) return true;
        }
        return false;
    }

    private static int letters(String text) {
        int n = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetter(cp)) n++;
        }
        return n;
    }

    /** "pt-BR" → "pt". */
    static String primary(String language) {
        int dash = language.indexOf('-');
        return (dash < 0 ? language : language.substring(0, dash)).toLowerCase(Locale.ROOT);
    }

    /** The first {@link #TOP_WORDS} lines of a most-common-first word list. */
    static Set<String> top(List<String> mostCommonFirst) {
        Set<String> out = new java.util.HashSet<>();
        for (String w : mostCommonFirst) {
            if (out.size() >= TOP_WORDS) break;
            out.add(w.trim());
        }
        return out;
    }
}
