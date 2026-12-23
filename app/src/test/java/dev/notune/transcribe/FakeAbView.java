package dev.notune.transcribe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The A/B panel for the JVM tests: writes down what it is told to show. */
final class FakeAbView implements AbView {
    final List<String> shown = new ArrayList<>();

    /** What it shows now. */
    String last() {
        return shown.isEmpty() ? "" : shown.get(shown.size() - 1);
    }

    private static String secs(double secs) {
        return Double.isNaN(secs) ? "-" : String.format(Locale.ROOT, "%.1f", secs);
    }

    @Override
    public void use(boolean transcription, String nameA, String nameB) {
        shown.add(transcription ? "compares " + nameA + " and " + nameB : "compares answers");
    }

    @Override
    public void show() {
        shown.add("open");
    }

    @Override
    public void setResult(boolean b, String text, double secs, boolean noChange) {
        shown.add((b ? "B: " : "A: ") + text + " (" + secs(secs) + ")" + (noChange ? " no change" : ""));
    }

    @Override
    public void showSame(double secsA, double secsB) {
        shown.add("same " + secs(secsA) + " " + secs(secsB));
    }

    @Override
    public void showNoEdit(double secsA, double secsB) {
        shown.add("nothing to change " + secs(secsA) + " " + secs(secsB));
    }

    @Override
    public void showApplied(boolean b, boolean same) {
        shown.add(same ? "both applied" : b ? "B applied" : "A applied");
    }

    @Override
    public void showKept(boolean b) {
        shown.add(b ? "B kept" : "A kept");
    }

    @Override
    public void showChanged() {
        shown.add("text changed");
    }

    @Override
    public void hide() {
        shown.add("hidden");
    }
}
