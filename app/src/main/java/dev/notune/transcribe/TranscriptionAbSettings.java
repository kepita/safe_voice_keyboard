package dev.notune.transcribe;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * Developer mode's transcription A/B ({@link TranscriptionAb}): its switch,
 * model B (another installed model, or the same model without the phrase or
 * the language hint), and the results per model.
 */
final class TranscriptionAbSettings extends HomeCard {
    /** B as last chosen, also while the test is off. */
    private static final String LAST_B = "tab_b";

    TranscriptionAbSettings(AppCompatActivity home) {
        super(home);
        onTap(R.id.text_tab_b, this::chooseB);
    }

    void show() {
        bindSwitch(R.id.switch_tab, TranscriptionAb.isOn(home), on -> {
            TranscriptionAb.set(home, on ? lastB() : null);
            showB();
        });
        showB();
        // Read off the main thread.
        new Thread(() -> {
            String text = ModelMatrix.of(Metrics.events(home)).text();
            home.runOnUiThread(() -> ((TextView) find(R.id.text_tab_results)).setText(
                    text.isEmpty() ? home.getString(R.string.tab_results_empty)
                            : text.replace("builtin", "Parakeet Ultra (built in)").replace(".gguf", "")));
        }, "ab-results").start();
    }

    private SharedPreferences prefs() {
        return home.getSharedPreferences("developer", Context.MODE_PRIVATE);
    }

    /** B as last chosen, or the first model that isn't the key language's own. */
    private String lastB() {
        String saved = prefs().getString(LAST_B, null);
        if (saved != null) return saved;
        String a = Languages.model(home, Languages.current(home));
        for (String m : models()) if (!m.equals(a)) return m;
        return TranscriptionAb.NO_PHRASE;
    }

    /** B of the test that is on, or as it would be. */
    private String b() {
        return TranscriptionAb.isOn(home) ? TranscriptionAb.b(home) : lastB();
    }

    /** The installed models, the bundled one first. */
    private List<String> models() {
        List<String> out = new ArrayList<>();
        if (ModelStore.hasBuiltinModel(home)) out.add(Languages.BUILTIN);
        out.addAll(ModelStore.importedModels(home));
        return out;
    }

    private String label(String b) {
        if (TranscriptionAb.NO_PHRASE.equals(b)) return home.getString(R.string.tab_b_no_phrase);
        if (TranscriptionAb.NO_HINT.equals(b)) return home.getString(R.string.tab_b_no_hint);
        return TranscriptionAb.display(Languages.BUILTIN.equals(b) ? "builtin" : b);
    }

    private void showB() {
        ((TextView) find(R.id.text_tab_b)).setText(home.getString(R.string.tab_b_row, label(b())));
    }

    private void chooseB() {
        List<String> choices = models();
        choices.add(TranscriptionAb.NO_PHRASE);
        choices.add(TranscriptionAb.NO_HINT);
        String[] names = new String[choices.size()];
        for (int i = 0; i < names.length; i++) names[i] = label(choices.get(i));
        new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.tab_b_title)
                .setSingleChoiceItems(names, Math.max(0, choices.indexOf(b())), (d, which) -> {
                    String b = choices.get(which);
                    prefs().edit().putString(LAST_B, b).apply();
                    if (TranscriptionAb.isOn(home)) TranscriptionAb.set(home, b);
                    showB();
                    d.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
