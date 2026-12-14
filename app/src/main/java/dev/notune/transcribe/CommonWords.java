package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The ~10,000 most common words of each app language (assets/common_words,
 * from wordfreq; see NOTICE.txt there), read once per language when first
 * needed. A common word must never become a dictionary "heard as" spelling:
 * it would then be replaced in every dictation.
 */
final class CommonWords {
    private static final String TAG = "CommonWords";
    private static final Map<String, Set<String>> lists = new HashMap<>();

    private CommonWords() {}

    /**
     * True if {@code phrase} is one common word of {@code language}. A phrase
     * of several words never is ("Hoy land"); a language without a list has
     * no common words.
     */
    static boolean isCommon(Context ctx, String language, String phrase) {
        String p = phrase.trim().toLowerCase(Locale.ROOT);
        if (p.isEmpty() || p.matches(".*\\s.*")) return false;
        return list(ctx, language).contains(p);
    }

    private static synchronized Set<String> list(Context ctx, String language) {
        Set<String> words = lists.get(language);
        if (words != null) return words;
        words = new HashSet<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                ctx.getAssets().open("common_words/" + language + ".txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) words.add(line);
            }
        } catch (IOException e) {
            Log.i(TAG, "No common words for " + language);
        }
        lists.put(language, words);
        return words;
    }
}
