package dev.notune.transcribe;

import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

/**
 * Importing a model on a models screen (speech or language): the Import
 * button, the progress while a file is copied, and what it says about it.
 */
abstract class ImportArea implements ModelImport.Screen {
    private final AppCompatActivity activity;
    private final View button;
    /** The progress bar and the line over it, shown while a file is copied. */
    private final View area;
    private final ProgressBar bar;
    private final TextView text;
    private final int wrongFile;
    private final ModelImporter importer;

    /** @param wrongFile what to pick instead, after a file that isn't a model's */
    ImportArea(AppCompatActivity activity, ModelImporter.Kind kind, int buttonId, int areaId, int barId, int textId,
               int wrongFile) {
        this.activity = activity;
        this.wrongFile = wrongFile;
        button = activity.findViewById(buttonId);
        area = activity.findViewById(areaId);
        bar = activity.findViewById(barId);
        text = activity.findViewById(textId);
        importer = new ModelImporter(activity, kind, ModelStore::isGguf, this);
        button.setOnClickListener(v -> importer.pick());
    }

    /** The model is in its place; maybe the screen was left meanwhile ({@link ModelImporter#isGone}). */
    abstract void onImported(String name);

    @Override
    public final void onWrongFile() {
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.models_import_bad_title)
                .setMessage(wrongFile)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    @Override
    public final void onNoRoom() {
        say(activity.getString(R.string.models_import_no_space));
    }

    @Override
    public final void onCopying(String name, int percent) {
        button.setEnabled(false);
        area.setVisibility(View.VISIBLE);
        bar.setIndeterminate(percent < 0);
        bar.setMax(100);
        bar.setProgress(Math.max(0, percent));
        text.setText(activity.getString(R.string.models_importing, name));
    }

    @Override
    public final void onCopied() {
        button.setEnabled(true);
        area.setVisibility(View.GONE);
    }

    @Override
    public final void onFailed() {
        say(activity.getString(R.string.models_import_failed));
    }

    @Override
    public final boolean askToKeep(String name, Runnable keep, Runnable delete) {
        return importer.askToKeep(name, keep, delete);
    }

    @Override
    public void onDeleted() {}

    @Override
    public final void onImported(String name, boolean checked) {
        say(activity.getString(checked ? R.string.models_import_verified : R.string.models_import_done, name));
        onImported(name);
    }

    private void say(String message) {
        if (ModelImporter.isGone(activity)) return;
        Snackbar.make(activity.findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show();
    }
}
