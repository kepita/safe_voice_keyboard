package dev.notune.transcribe;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.color.MaterialColors;

/**
 * The speech models in use. Without any (F-Droid builds start without one),
 * nothing that transcribes can work: it says so in red and leads to the
 * models screen.
 */
final class SpeechModelCard extends HomeCard {
    /** True while the engine's last status is an error: only errors are shown, under the models. */
    private boolean error;

    SpeechModelCard(AppCompatActivity home) {
        super(home);
        opens(R.id.btn_models, ModelsActivity.class);
    }

    @Override
    void refresh() {
        boolean hasModel = ModelStore.hasAnyModel(home);
        find(R.id.text_no_model).setVisibility(hasModel ? View.GONE : View.VISIBLE);
        TextView models = find(R.id.text_active_models);
        models.setVisibility(hasModel ? View.VISIBLE : View.GONE);
        if (hasModel) models.setText(modelsInUse());
        find(R.id.text_status).setVisibility(hasModel && error ? View.VISIBLE : View.GONE);
        ((TextView) find(R.id.btn_models)).setText(hasModel ? R.string.btn_models : R.string.btn_add_model);
        setStatusIcon(R.id.img_model_status, hasModel, hasModel ? R.string.models_section : R.string.no_model_short);
    }

    /** What the engine is doing now ("Ready" and loading need no line of their own). */
    void onStatus(EngineStatus status, String text) {
        // No model at all is explained by its own text in the card.
        error = status == EngineStatus.ERROR;
        TextView line = find(R.id.text_status);
        line.setText(text);
        line.setVisibility(error ? View.VISIBLE : View.GONE);
    }

    /** One line per language of yours: "French: <model>", names in bold. */
    private CharSequence modelsInUse() {
        SpannableStringBuilder text = new SpannableStringBuilder();
        int color = MaterialColors.getColor(home, com.google.android.material.R.attr.colorOnSurface, 0);
        for (String code : Languages.chosen(home)) {
            if (text.length() > 0) text.append('\n');
            text.append(home.getString(R.string.main_model_role, Languages.name(code)));
            int start = text.length();
            text.append(displayName(Languages.model(home, code)));
            text.setSpan(new StyleSpan(Typeface.BOLD), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(color), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }

    /** An imported file without ".gguf", or the bundled model's name. */
    private String displayName(String model) {
        if (Languages.BUILTIN.equals(model) || model.isEmpty()) return home.getString(R.string.models_builtin);
        return ModelStore.isGguf(model) ? model.substring(0, model.length() - 5) : model;
    }
}
