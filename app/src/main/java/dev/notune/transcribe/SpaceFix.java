package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * Fix on space: the space bar replaces a clear slip in the word before the
 * cursor with the right word. Worked out when the space is pressed (not
 * from the bar's list, which may still be on its way). Plain Java, for the
 * JVM tests.
 *
 * <p>A word is fixed when the typed letters make no word you use, and one
 * word clearly fits:
 * <ul>
 * <li>the same letters with their accents or apostrophe (apres → après,
 * aujourdhui → aujourd'hui), if that is much more common;</li>
 * <li>or one slip away (a wrong key, two letters swapped, a letter missing
 * or extra: teh → the, bonjoir → bonjour), and better than every other word
 * by a clear lead.</li>
 * </ul>
 * Never fixed: words of the list (unless a rare misspelling of a much more
 * common word, with two letters swapped or one doubled: teh, becuase, realy), My words, words you've written, names
 * typed with a capital inside a sentence, and words under three letters.
 */
final class SpaceFix {
    /** How many words are compared. */
    static final int CANDIDATES = 8;
    /** One slip, in WordSuggest's units (a far key is 1.0). */
    static final double MAX_COST = 1.0;
    /** The fix's lead over the next word (other than the same word longer). */
    static final double CLEAR_LEAD = 1.0;
    /** A list word rarer than this (Zipf) may be a common misspelling (teh, becuase). */
    static final double RARE = 3.5;
    /** ...when the fix is this much more common (Zipf), */
    static final double MUCH_MORE_COMMON = 1.5;
    static final int MIN_LETTERS = 3;

    private SpaceFix() {}

    /**
     * The word to put in place of {@code typed} (after {@code prev2 prev1},
     * as for the suggestions), or null to leave it. {@code nameLike}: typed
     * with a capital inside a sentence.
     */
    static WordSuggest.Suggestion decide(WordSuggest data, String prev2, String prev1, String typed,
                                         KeyLayout layout, Collection<String> myWords, LearnedWords.Data mine,
                                         Set<String> hidden, boolean nameLike) {
        return decide(data, prev2, prev1, typed, null, layout, myWords, mine, hidden, nameLike);
    }

    /** As above, typed before {@code next} (the word after the cursor, or null), as the suggestions weigh it. */
    static WordSuggest.Suggestion decide(WordSuggest data, String prev2, String prev1, String typed, String next,
                                         KeyLayout layout, Collection<String> myWords, LearnedWords.Data mine,
                                         Set<String> hidden, boolean nameLike) {
        if (data == null || typed == null || nameLike || typed.codePointCount(0, typed.length()) < MIN_LETTERS) {
            return null;
        }
        String norm = WordSuggest.norm(typed);
        if (myWords != null) {
            for (String w : myWords) {
                if (WordSuggest.norm(w.trim()).equals(norm)) return null;
            }
        }
        String lower = LearnedWords.lower(typed);
        if (mine != null && mine.count(lower) >= LearnedWords.KNOWN_AFTER) return null;
        List<WordSuggest.Suggestion> list = data.typing(prev2, prev1, typed, next, layout, myWords, mine, hidden,
                CANDIDATES);
        return pick(data, typed, list);
    }

    /**
     * What the space bar writes for {@code typed} (and the bar's middle key
     * shows): the clear fix of {@link #decide} if there is one; else the word
     * as typed if it exists (a word of the list, in any case or accents, one
     * of My words, or written twice); else the best word for it, so the space
     * bar never writes a word that doesn't exist unless you pick it (the bar
     * keeps it on its left key): a word the letters start (bonj → bonjour), or
     * else the closest one. Null to leave the word as typed. A name typed
     * with a capital inside a sentence stays.
     */
    static WordSuggest.Suggestion spaceWord(WordSuggest data, String prev2, String prev1, String typed,
                                            KeyLayout layout, Collection<String> myWords, LearnedWords.Data mine,
                                            Set<String> hidden, boolean nameLike) {
        return spaceWord(data, prev2, prev1, typed, null, layout, myWords, mine, hidden, nameLike);
    }

    /** As above, typed before {@code next} (the word after the cursor, or null). */
    static WordSuggest.Suggestion spaceWord(WordSuggest data, String prev2, String prev1, String typed, String next,
                                            KeyLayout layout, Collection<String> myWords, LearnedWords.Data mine,
                                            Set<String> hidden, boolean nameLike) {
        if (data == null || typed == null || typed.isEmpty() || nameLike) return null;
        String norm = WordSuggest.norm(typed);
        if (myWords != null) {
            for (String w : myWords) {
                if (WordSuggest.norm(w.trim()).equals(norm)) return null;
            }
        }
        String lower = LearnedWords.lower(typed);
        if (mine != null && mine.count(lower) >= LearnedWords.KNOWN_AFTER) return null;
        WordSuggest.Suggestion fix = decide(data, prev2, prev1, typed, next, layout, myWords, mine, hidden, false);
        // A real word: only the careful fixes (teh, realy, apres).
        if (data.knows(typed)) return fix;
        // Not a word: finished if the letters start real words (bonj → bonjour,
        // aujourdhui → aujourd'hui), else the clear fix, else the nearest word.
        WordSuggest.Suggestion near = null;
        for (WordSuggest.Suggestion s : data.typing(prev2, prev1, typed, next, layout, myWords, mine, hidden,
                CANDIDATES)) {
            if (LearnedWords.lower(s.word).equals(lower)) continue;
            if (!s.fix) return s;
            if (near == null) near = s;
        }
        return fix != null ? fix : near;
    }

    /** The rules above, on the candidate list. */
    static WordSuggest.Suggestion pick(WordSuggest data, String typed, List<WordSuggest.Suggestion> list) {
        String lower = LearnedWords.lower(typed);
        String loose = loose(typed);
        double own = data.frequency(typed);
        WordSuggest.Suggestion best = null;
        for (WordSuggest.Suggestion s : list) {
            if (LearnedWords.lower(s.word).equals(lower)) continue;
            // A whole word, not one still being typed (the space ends it),
            // and no more than one slip away (the words before can lift a
            // far one to the top: "said thnak" has "that" first).
            if (s.left > 0 || (s.fix && s.cost > MAX_COST + 1e-9)) continue;
            best = s;
            break;
        }
        if (best == null) return null;
        if (loose(best.word).equals(loose)) {
            // The same letters with their accents or apostrophe added (never
            // taken off: dès, sûr and l'a stay); also when the list has them
            // without (people type "apres"), if that is far rarer.
            if (!plain(typed)) return null;
            if (own >= 0 && data.frequency(best.word) - own < MUCH_MORE_COMMON) return null;
            return best;
        }
        if (!best.fix || best.cost > MAX_COST + 1e-9) return null;
        if (own >= 0) {
            // A word of the list: only a rare misspelling of a much more
            // common word, with two letters swapped or one doubled (teh,
            // becuase, realy); a different key makes another real word
            // (boon, plated) more often than a slip.
            if (own >= RARE || !swappedOrDoubled(lower, LearnedWords.lower(best.word))) return null;
            if (data.frequency(best.word) - own < MUCH_MORE_COMMON) return null;
        }
        String bestLoose = loose(best.word);
        for (WordSuggest.Suggestion s : list) {
            // Only other whole words within one slip compete.
            if (s == best || s.left > 0 || s.cost > MAX_COST + 1e-9
                    || LearnedWords.lower(s.word).equals(lower)) continue;
            // The same word longer or shorter (friends for friend) isn't another choice.
            String other = loose(s.word);
            if (other.startsWith(bestLoose) || bestLoose.startsWith(other)) continue;
            if (best.score - s.score < CLEAR_LEAD) return null;
            break;
        }
        return best;
    }

    /**
     * True if {@code typed} may be a slip of a word you'd write: a whole
     * word of the list (or yours) is one slip away from it.
     */
    static boolean looksLikeSlip(WordSuggest data, String prev2, String prev1, String typed, KeyLayout layout,
                                 Collection<String> myWords, LearnedWords.Data mine, Set<String> hidden) {
        String lower = LearnedWords.lower(typed);
        for (WordSuggest.Suggestion s : data.typing(prev2, prev1, typed, layout, myWords, mine, hidden,
                CANDIDATES)) {
            if (s.fix && s.left == 0 && s.cost <= MAX_COST + 1e-9 && !LearnedWords.lower(s.word).equals(lower)) {
                return true;
            }
        }
        return false;
    }

    /** True for a word without accents or apostrophes. */
    static boolean plain(String word) {
        return WordSuggest.norm(word).equals(LearnedWords.lower(word)) && word.indexOf('\'') < 0
                && word.indexOf('\u2019') < 0;
    }

    /**
     * True if {@code a} is {@code b} with two letters next to each other
     * swapped (teh, the), or one letter written twice or once instead
     * (realy, really; tommorrow, tomorrow).
     */
    static boolean swappedOrDoubled(String a, String b) {
        if (a.length() == b.length()) {
            int i = 0;
            while (i < a.length() && a.charAt(i) == b.charAt(i)) i++;
            return i + 1 < a.length() && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i)
                    && a.substring(i + 2).equals(b.substring(i + 2));
        }
        String longer = a.length() > b.length() ? a : b;
        String shorter = longer == a ? b : a;
        if (longer.length() != shorter.length() + 1) return false;
        int i = 0;
        while (i < shorter.length() && longer.charAt(i) == shorter.charAt(i)) i++;
        // longer has an extra letter at i: the same as the one before or after it.
        boolean doubled = (i > 0 && longer.charAt(i) == longer.charAt(i - 1))
                || (i + 1 < longer.length() && longer.charAt(i) == longer.charAt(i + 1));
        return doubled && longer.substring(i + 1).equals(shorter.substring(i));
    }

    /** Lower case, without accents or apostrophes: apres, après and aprés are the same letters. */
    static String loose(String word) {
        return WordSuggest.norm(word).replace("'", "");
    }

    /**
     * With Fix on space: the bar's words in their keys' order (middle, left,
     * right): what the space bar writes in the middle ({@code spaceWord}, or
     * the word as typed when it stays), the word as typed on the left when
     * the space bar would change it (so a new word is one tap away), then
     * the next best.
     */
    static List<WordSuggest.Suggestion> spaceFirst(List<WordSuggest.Suggestion> list, String typed,
                                                   WordSuggest.Suggestion spaceWord) {
        WordSuggest.Suggestion asTyped = new WordSuggest.Suggestion(typed, false, 0);
        List<WordSuggest.Suggestion> out = new ArrayList<>();
        out.add(spaceWord != null ? spaceWord : asTyped);
        if (spaceWord != null) out.add(asTyped);
        for (WordSuggest.Suggestion s : list) {
            if (out.size() == WordSuggest.SHOWN) break;
            String key = LearnedWords.lower(s.word);
            boolean shown = false;
            for (WordSuggest.Suggestion o : out) shown |= LearnedWords.lower(o.word).equals(key);
            if (!shown) out.add(s);
        }
        return out;
    }
}
