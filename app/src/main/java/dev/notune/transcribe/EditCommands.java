package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A voice edit as commands: the model gets the text as numbered sentences and
 * answers only with what changes ("replace: Monday => Tuesday", "delete: 3"),
 * which this carries out. Writing the whole text again for one word took most
 * of a voice edit's time, and could lose a sentence on the way. An answer
 * that doesn't fit the text gives none: the model then writes the whole text
 * ({@link LlmEngine#EDIT_PROMPT}), as it does for a change of all of it.
 */
final class EditCommands {

    /**
     * The instructions, tested on Gemma 4 E2B with edits in English, French
     * and Dutch (docs/language-model.md). The examples matter most: without
     * them it often wrote the sentences that stay instead of those that go.
     * Twice as many rules and examples did no better. A new sentence without
     * a number goes at the end: with one it put it after the first.
     */
    static final String PROMPT =
            "You are a text editor. You get a text, one numbered sentence per line, and a spoken "
            + "instruction saying how to change it. The instruction was dictated and transcribed "
            + "automatically, so ignore filler words and small transcription mistakes in it.\n"
            + "Reply only with the commands that carry it out, one per line:\n"
            + "rewrite (this word alone, when the instruction is about the whole text: make it "
            + "shorter, more polite, more formal, friendlier, simpler, or translate it)\n"
            + "replace: old words => new words (everywhere in the text; copy the old words exactly, "
            + "and only those that change)\n"
            + "delete: 3 (removes sentence 3)\n"
            + "write 3: the new sentence 3\n"
            + "add: a new sentence at the end, in the text's own language\n"
            + "add 3: a new sentence after sentence 3\n"
            + "Do nothing the instruction does not ask for.\n"
            + "\n"
            + "Examples:\n"
            + "\n"
            + "Text (3 sentences):\n"
            + "[1] Hi Anna, the party is on Friday.\n"
            + "[2] Bring your brother on Friday.\n"
            + "[3] We eat at eight.\n"
            + "Instruction: um change Friday to Saturday\n"
            + "Commands:\n"
            + "replace: Friday => Saturday\n"
            + "Instruction: we eat at nine\n"
            + "Commands:\n"
            + "replace: at eight => at nine\n"
            + "Instruction: make it more formal\n"
            + "Commands:\n"
            + "rewrite\n"
            + "\n"
            + "Text (3 sentences):\n"
            + "[1] Hoi Piet, we vertrekken om negen uur.\n"
            + "[2] Neem brood mee.\n"
            + "[3] Tot dan!\n"
            + "Instruction: verwijder de laatste zin en zeg erbij dat het gaat regenen\n"
            + "Commands:\n"
            + "delete: 3\n"
            + "add: Het gaat regenen.\n"
            + "Instruction: na het brood nog kaas\n"
            + "Commands:\n"
            + "add 2: En kaas.\n"
            + "\n"
            + "Text (2 sentences):\n"
            + "[1] Salut Ben, le train part à deux heures.\n"
            + "[2] Envoie-moi les billets.\n"
            + "Instruction: le train part à trois heures et la dernière phrase plus polie\n"
            + "Commands:\n"
            + "replace: à deux heures => à trois heures\n"
            + "write 2: Pourrais-tu m'envoyer les billets, s'il te plaît ?\n"
            + "Instruction: fais plus court\n"
            + "Commands:\n"
            + "rewrite\n"
            + "Instruction: dis merci à la fin\n"
            + "Commands:\n"
            + "add: Merci !";

    /** The model's word for a change of the whole text. */
    private static final String REWRITE = "rewrite";

    private static final Pattern REPLACE = Pattern.compile("(?i)replace:\\s*(.+?)\\s*=>\\s*(.*)");
    // The numbers also as they stand in the text: [3].
    private static final Pattern DELETE = Pattern.compile("(?i)delete:\\s*(\\[?\\d+\\]?(?:\\s*,\\s*\\[?\\d+\\]?)*)");
    private static final Pattern WRITE = Pattern.compile("(?i)write\\s*\\[?(\\d+)\\]?:\\s*(.+)");
    private static final Pattern ADD = Pattern.compile("(?i)add\\s*\\[?(\\d*)\\]?:\\s*(.+)");
    /** A sentence as the model got it, number and all. */
    private static final Pattern NUMBERED = Pattern.compile("\\[(\\d+)\\]\\s*(.+)");

    /** Ends as a sentence does. */
    private static final Pattern ENDED = Pattern.compile("[.!?…][\"”»’')]*$");

    private static final String LETTER = "[\\p{L}\\p{M}\\p{N}]";

    /** The text's sentences (a new line ends one too), and the spaces and new lines after each. */
    private final List<String> sentences = new ArrayList<>();
    private final List<String> gaps = new ArrayList<>();
    private final String text;

    EditCommands(String text) {
        this.text = text.trim();
        split(this.text);
    }

    /** The models that do well with commands: Gemma 4. Qwen3.5 2B got half of the test edits wrong with them. */
    static boolean suits(String modelFile) {
        return modelFile.toLowerCase(Locale.ROOT).contains("gemma-4");
    }

    // --- What the model gets ------------------------------------------------------------

    /** The message up to the instruction: known before that is spoken. */
    String start() {
        StringBuilder sb = new StringBuilder("Now edit this text.\n\nText (").append(sentences.size())
                .append(sentences.size() == 1 ? " sentence):\n" : " sentences):\n");
        for (int i = 0; i < sentences.size(); i++) {
            sb.append('[').append(i + 1).append("] ").append(sentences.get(i)).append('\n');
        }
        return sb.append("Instruction:").toString();
    }

    /** The whole message, for the instruction as it was transcribed. */
    String message(String spoken) {
        return start() + " " + spoken.trim().replaceAll("\\s+", " ") + "\nCommands:";
    }

    // --- What it answers ----------------------------------------------------------------

    /** The model asks for the whole text to be written again. */
    static boolean isRewrite(String answer) {
        return answer != null && answer.trim().toLowerCase(Locale.ROOT).startsWith(REWRITE);
    }

    /**
     * The text with the model's commands carried out, or null if they don't
     * fit it (an unknown command, a sentence that isn't there, words that
     * aren't in the text, nothing changed, nothing left) or look like a
     * mistake (see {@link #isDoubtful}). {@code fix} goes over the words that
     * are new; the rest stays as it is.
     */
    String apply(String answer, UnaryOperator<String> fix) {
        if (answer == null) return null;
        List<String> lines = new ArrayList<>();
        for (String line : answer.split("\n")) {
            if (!line.trim().isEmpty()) lines.add(line.trim());
        }
        if (lines.isEmpty()) return null;
        // null: deleted. What is added after each sentence is kept apart.
        List<String> now = new ArrayList<>(sentences);
        List<List<String>> added = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) added.add(new ArrayList<>());
        for (String line : lines) {
            if (!carryOut(line, now, added, fix)) return null;
        }
        if (isDoubtful(now, added)) return null;
        String result = join(now, added);
        return result.isEmpty() || result.equals(text) ? null : result;
    }

    /**
     * What Gemma 4 E2B did where it should have changed a sentence: it added
     * that sentence once more with the change ("The cat has five kittens"),
     * and sometimes made up another one after it.
     */
    private boolean isDoubtful(List<String> now, List<List<String>> added) {
        List<String> all = new ArrayList<>();
        for (List<String> more : added) all.addAll(more);
        if (all.size() > 1) return true;
        for (String more : all) {
            for (int i = 0; i < now.size(); i++) {
                if (isNearly(more, sentences.get(i)) || now.get(i) != null && isNearly(more, now.get(i))) return true;
            }
        }
        return false;
    }

    /** Both have at least three words, and two thirds of the shorter one's are in the other too. */
    private static boolean isNearly(String a, String b) {
        Set<String> x = wordsOf(a);
        Set<String> y = wordsOf(b);
        int fewest = Math.min(x.size(), y.size());
        x.retainAll(y);
        return fewest >= 3 && x.size() * 3 >= fewest * 2;
    }

    private static Set<String> wordsOf(String s) {
        Set<String> out = new HashSet<>(Arrays.asList(s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}\\p{N}]+")));
        out.remove("");
        return out;
    }

    /** One command. False if it isn't one, or doesn't fit the text. */
    private boolean carryOut(String line, List<String> now, List<List<String>> added,
                             UnaryOperator<String> fix) {
        Matcher m = REPLACE.matcher(line);
        if (m.matches()) return replace(m.group(1), m.group(2), now, fix);
        m = DELETE.matcher(line);
        if (m.matches()) {
            for (String number : m.group(1).replaceAll("[\\[\\]\\s]", "").split(",")) {
                int i = index(number);
                if (i < 0 || i >= now.size()) return false;
                now.set(i, null);
            }
            return true;
        }
        m = WRITE.matcher(line);
        if (m.matches()) {
            int i = index(m.group(1));
            if (i < 0 || i >= now.size()) return false;
            now.set(i, fix.apply(withoutNumber(m.group(2))));
            return true;
        }
        m = ADD.matcher(line);
        if (m.matches()) {
            String more = fix.apply(withoutNumber(m.group(2)));
            // No number, or one past the end: at the end.
            int i = m.group(1).isEmpty() || index(m.group(1)) >= now.size() ? end(more) : index(m.group(1));
            if (i < 0) return false;
            added.get(i).add(more);
            return true;
        }
        // A sentence with its number and no command: as it was, written anew, or one more.
        m = NUMBERED.matcher(line);
        if (!m.matches()) return false;
        int i = index(m.group(1));
        if (i < 0) return false;
        if (i >= now.size()) added.get(now.size() - 1).add(fix.apply(m.group(2)));
        else if (!m.group(2).equals(sentences.get(i))) now.set(i, fix.apply(m.group(2)));
        return true;
    }

    /**
     * After which sentence {@code more} goes "at the end": the last one, but
     * a whole sentence goes before a letter's closing ("Kind regards,",
     * "Alex": short lines of their own, without a full stop).
     */
    private int end(String more) {
        int last = sentences.size() - 1;
        if (!ENDED.matcher(more).find()) return last;
        int i = last;
        while (i > 0 && isLine(i) && !ENDED.matcher(sentences.get(i)).find() && wordsOf(sentences.get(i)).size() <= 4) i--;
        // A list, not a letter: nothing in it ends as a sentence.
        return ENDED.matcher(sentences.get(i)).find() ? i : last;
    }

    /** "3" → 2; -1 for a number that can't be one. */
    private static int index(String number) {
        return number.length() > 4 ? -1 : Integer.parseInt(number) - 1;
    }

    private static String withoutNumber(String sentence) {
        return sentence.replaceFirst("^\\[\\d+\\]\\s*", "");
    }

    // --- Replacing words ------------------------------------------------------------------

    /**
     * Replaces {@code old} everywhere, as whole words: as it is written, or
     * with a capital more or less at its start ("Party" for "party": the new
     * word then follows). In any capitals only if it isn't there otherwise,
     * so "US" leaves "us" alone.
     */
    private static boolean replace(String old, String now, List<String> sentences, UnaryOperator<String> fix) {
        if (old.equals(now)) return true;
        // A whole sentence for a word or two of one ("2" => "It is at three."): the rest of it would stay around it.
        if (ENDED.matcher(now).find() && !ENDED.matcher(old).find()
                && wordsOf(now).size() >= wordsOf(old).size() + 3) {
            return false;
        }
        String to = fix.apply(now);
        for (String from : new String[]{old, unquoted(old)}) {
            String with = from.equals(old) ? to : unquoted(to);
            char first = from.charAt(0);
            String either = Character.isLetter(first)
                    ? "[" + Character.toLowerCase(first) + Character.toUpperCase(first) + "]"
                            + Pattern.quote(from.substring(1))
                    : Pattern.quote(from);
            if (replaceAll(Pattern.compile(words(from, either)), from, with, sentences)
                    || replaceAll(Pattern.compile("(?iu)" + words(from, Pattern.quote(from))), from, with, sentences)) {
                return true;
            }
        }
        return false;
    }

    /** {@code pattern} as whole words: no letter or digit right before or after, where {@code from} has one. */
    private static String words(String from, String pattern) {
        boolean start = Character.isLetterOrDigit(from.codePointAt(0));
        boolean end = Character.isLetterOrDigit(from.codePointBefore(from.length()));
        return (start ? "(?<!" + LETTER + ")" : "") + pattern + (end ? "(?!" + LETTER + ")" : "");
    }

    private static boolean replaceAll(Pattern old, String from, String to, List<String> sentences) {
        boolean found = false;
        for (int i = 0; i < sentences.size(); i++) {
            String sentence = sentences.get(i);
            if (sentence == null) continue;
            Matcher m = old.matcher(sentence);
            StringBuffer sb = new StringBuffer();
            boolean here = false;
            while (m.find()) {
                here = true;
                m.appendReplacement(sb, Matcher.quoteReplacement(sameStart(m.group(), from, to)));
            }
            if (!here) continue;
            found = true;
            String result = m.appendTail(sb).toString();
            sentences.set(i, to.isEmpty() ? tidied(result, sentence) : result);
        }
        return found;
    }

    /** The new words, with a capital at their start as the words they replace have here, if the model wrote those otherwise. */
    private static String sameStart(String here, String from, String to) {
        if (to.isEmpty() || here.charAt(0) == from.charAt(0)) return to;
        String first = to.substring(0, 1);
        return (Character.isUpperCase(here.charAt(0)) ? first.toUpperCase(Locale.ROOT)
                : first.toLowerCase(Locale.ROOT)) + to.substring(1);
    }

    /** A sentence some words were taken out of: no two spaces, none before a comma or full stop, its capital back. */
    private static String tidied(String sentence, String before) {
        String s = sentence.replaceAll("\\s{2,}", " ").replaceAll("\\s+([,.])", "$1").replaceFirst("^[\\s,]+", "").trim();
        if (s.isEmpty() || !s.codePoints().anyMatch(Character::isLetterOrDigit)) return null;
        return Character.isUpperCase(before.charAt(0)) ? s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1) : s;
    }

    private static String unquoted(String s) {
        String t = s.trim();
        if (t.length() > 2 && "\"“”«»".indexOf(t.charAt(0)) >= 0 && "\"“”«»".indexOf(t.charAt(t.length() - 1)) >= 0) {
            return t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    // --- Sentences ------------------------------------------------------------------------

    /**
     * Splits at . ! ? … before a space (3.500 and www.nos.nl stay whole) and
     * at new lines. A split too many ("Mr. Brown") does no harm: what isn't
     * changed goes back as it was.
     */
    private void split(String text) {
        int start = 0;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            boolean ends = c == '\n';
            int end = i;
            if (".!?…".indexOf(c) >= 0) {
                end = i + 1;
                while (end < n && ".!?…\"”»’')".indexOf(text.charAt(end)) >= 0) end++;
                ends = end == n || Character.isWhitespace(text.charAt(end));
            }
            if (!ends) continue;
            int next = end;
            while (next < n && Character.isWhitespace(text.charAt(next))) next++;
            add(text, start, end, next);
            start = next;
            i = next - 1;
        }
        if (start < n || sentences.isEmpty()) add(text, start, n, n);
    }

    private void add(String text, int start, int end, int next) {
        // Spaces before a new line go with it.
        while (end > start && Character.isWhitespace(text.charAt(end - 1))) end--;
        sentences.add(text.substring(start, end));
        gaps.add(text.substring(end, next));
    }

    /** The sentence is a line of its own (a greeting, a list's item), in a text of several lines. */
    private boolean isLine(int i) {
        boolean first = i == 0;
        boolean last = i == gaps.size() - 1;
        return !(first && last) && (first || gaps.get(i - 1).contains("\n")) && (last || gaps.get(i).contains("\n"));
    }

    /** Puts the sentences back together with the spaces and new lines they had. */
    private String join(List<String> now, List<List<String>> added) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < now.size(); i++) {
            String gap = gaps.get(i);
            if (now.get(i) == null && added.get(i).isEmpty()) {
                // Gone: its new line stays, for the sentence before it.
                if (gap.contains("\n")) {
                    trimEnd(sb);
                    sb.append(gap);
                }
                continue;
            }
            if (now.get(i) != null) {
                if (sb.length() > 0 && !Character.isWhitespace(sb.charAt(sb.length() - 1))) sb.append(' ');
                sb.append(now.get(i));
            }
            for (String more : added.get(i)) {
                if (sb.length() > 0 && now.get(i) != null && isLine(i)) {
                    sb.append('\n');
                } else if (sb.length() > 0 && !Character.isWhitespace(sb.charAt(sb.length() - 1))) {
                    // A sentence after one without its full stop, as dictations are left.
                    if (Character.isLetterOrDigit(sb.charAt(sb.length() - 1)) && Character.isUpperCase(more.charAt(0))) {
                        sb.append('.');
                    }
                    sb.append(' ');
                }
                sb.append(more);
            }
            sb.append(gap);
        }
        return sb.toString().trim();
    }

    private static void trimEnd(StringBuilder sb) {
        int n = sb.length();
        while (n > 0 && Character.isWhitespace(sb.charAt(n - 1))) n--;
        sb.setLength(n);
    }
}
