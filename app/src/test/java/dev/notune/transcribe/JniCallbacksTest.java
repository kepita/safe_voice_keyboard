package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.Test;

/**
 * The Rust code calls the app back by name ("onTextTranscribed"), which the
 * release build's shrinker can't see: every such method must be in
 * proguard-rules.pro with the same parameters, or release builds lose it and
 * the call fails without a word (0.28.0's first test build: transcription
 * A/B showed nothing).
 */
public class JniCallbacksTest {

    private static Path root() {
        // Gradle runs the tests in the module directory (app/).
        return Files.isDirectory(Paths.get("src/main")) ? Paths.get("..") : Paths.get(".");
    }

    /** JNI type letters to Java types, as proguard-rules.pro writes them. */
    private static List<String> params(String sig) {
        List<String> out = new ArrayList<>();
        String s = sig.substring(1, sig.indexOf(')'));
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case 'I': out.add("int"); break;
                case 'F': out.add("float"); break;
                case 'J': out.add("long"); break;
                case 'Z': out.add("boolean"); break;
                case 'D': out.add("double"); break;
                case 'L': {
                    int end = s.indexOf(';', i);
                    out.add(s.substring(i + 1, end).replace('/', '.'));
                    i = end;
                    break;
                }
                default: throw new AssertionError("type " + c + " in " + sig);
            }
        }
        return out;
    }

    /** Each "on…" method the Rust sources call, with its JNI signature. */
    private static Map<String, String> callbacks() throws IOException {
        Map<String, String> out = new TreeMap<>();
        Pattern call = Pattern.compile("\"(on[A-Z]\\w+)\"\\s*,\\s*\"(\\([^\"]*\\)V)\"");
        try (Stream<Path> files = Files.list(root().resolve("src"))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".rs"))::iterator) {
                Matcher m = call.matcher(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                while (m.find()) out.put(m.group(1), m.group(2));
            }
        }
        return out;
    }

    @Test
    public void everyMethodRustCallsIsKept() throws IOException {
        Map<String, String> calls = callbacks();
        // The ones known today, so a change in how Rust writes the call can't make this test see none.
        assertTrue(calls.toString(), calls.keySet().containsAll(List.of(
                "onStatusUpdate", "onAudioLevel", "onTextTranscribed", "onAbTranscribed", "onBenchmarkResult")));
        String rules = new String(Files.readAllBytes(root().resolve("app/proguard-rules.pro")), StandardCharsets.UTF_8)
                .replaceAll("\\s+", " ");
        for (Map.Entry<String, String> e : calls.entrySet()) {
            String kept = "void " + e.getKey() + "(" + String.join(", ", params(e.getValue())) + ");";
            assertTrue("proguard-rules.pro must keep " + kept, rules.contains(kept));
        }
    }

    /** A class that declares such a method with other parameters would fail on every call. */
    @Test
    public void everyClassHasThemAsRustCallsThem() throws IOException {
        Map<String, String> calls = callbacks();
        Map<String, Integer> found = new TreeMap<>();
        Pattern declared = Pattern.compile("void (on[A-Z]\\w+)\\(([^)]*)\\)");
        try (Stream<Path> files = Files.list(root().resolve("app/src/main/java/dev/notune/transcribe"))) {
            for (Path p : (Iterable<Path>) files::iterator) {
                Matcher m = declared.matcher(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                while (m.find()) {
                    String signature = calls.get(m.group(1));
                    if (signature == null) continue;
                    List<String> types = new ArrayList<>();
                    for (String param : m.group(2).split(",")) types.add(param.trim().replaceAll("\\s+\\w+$", ""));
                    String expected = String.join(", ", params(signature)).replace("java.lang.String", "String");
                    assertEquals(p.getFileName() + " " + m.group(1), expected, String.join(", ", types));
                    found.merge(m.group(1), 1, Integer::sum);
                }
            }
        }
        // The keyboard, the main screen and the models screen are told the status; the rest has one listener.
        assertEquals(Map.of("onStatusUpdate", 3, "onAudioLevel", 1, "onTextTranscribed", 1,
                "onAbTranscribed", 1, "onBenchmarkResult", 1), found);
    }

    @Test
    public void signatures() {
        assertEquals(List.of("int", "java.lang.String", "float"), params("(ILjava/lang/String;F)V"));
        assertEquals(List.of(), params("()V"));
    }
}
