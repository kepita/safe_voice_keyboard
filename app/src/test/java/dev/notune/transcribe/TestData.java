package dev.notune.transcribe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The app's own word lists, read from the source tree (loaded once per test run). */
final class TestData {
    private static final Map<String, WordSuggest> suggest = new HashMap<>();
    private static final Map<String, Set<String>> common = new HashMap<>();
    private static final Map<String, Set<String>> clues = new HashMap<>();

    private TestData() {}

    private static Path assets() {
        // Gradle runs the tests in the module directory (app/).
        Path p = Paths.get("src/main/assets");
        if (!Files.isDirectory(p)) p = Paths.get("app/src/main/assets");
        return p;
    }

    private static List<String> lines(String name) {
        try {
            return Files.readAllLines(assets().resolve(name), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("Missing " + name, e);
        }
    }

    /** The suggestion data of "en" or "fr", as the keyboard loads it. */
    static synchronized WordSuggest words(String language) {
        return suggest.computeIfAbsent(language, l -> new WordSuggest(l,
                lines("suggest/" + l + "_words.txt"),
                lines("suggest/" + l + "_pairs.txt"),
                lines("suggest/" + l + "_triples.txt")));
    }

    /** The common words of a language (what CommonWords.isCommon reads). */
    static synchronized boolean isCommon(String language, String phrase) {
        Set<String> set = common.computeIfAbsent(language, l -> {
            Set<String> s = new HashSet<>();
            for (String line : lines("common_words/" + l + ".txt")) {
                if (!line.trim().isEmpty()) s.add(line.trim());
            }
            return s;
        });
        String p = phrase.trim().toLowerCase(Locale.ROOT);
        return !p.isEmpty() && !p.matches(".*\\s.*") && set.contains(p);
    }

    /** A language's clue words for LanguageCheck (empty without a list), as the keyboard loads them. */
    static synchronized Set<String> clues(String language) {
        return clues.computeIfAbsent(language, l -> Files.exists(assets().resolve("common_words/" + l + ".txt"))
                ? LanguageCheck.top(lines("common_words/" + l + ".txt")) : new HashSet<>());
    }
}
