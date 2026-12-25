package dev.notune.transcribe;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import com.google.android.material.card.MaterialCardView;

import java.io.IOException;
import java.io.InputStream;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * The first start: used the app before? A backup brings back your languages,
 * words and settings. It shows what the picked file holds before anything
 * changes.
 */
final class OnboardingRestore extends OnboardingPage {
    private static final String TAG = "Onboarding";

    /** The choice, a backup's contents, restoring, done. */
    private enum Stage { CHOOSE, PREVIEW, RESTORING, RESTORED }

    private Stage stage = Stage.CHOOSE;
    /** The backup picked, and what it holds; null before. */
    private Uri backup;
    private Backup.Preview preview;
    /** The file picked last wasn't a backup. */
    private boolean wrong;
    private final ActivityResultLauncher<String[]> pick;

    OnboardingRestore(OnboardingActivity screen, OnboardingState state) {
        super(screen, state);
        pick = screen.registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
            if (uri != null) read(uri);
        });
    }

    /** The app started again after a restore, to read everything afresh: carry on from "done". */
    void restored() {
        stage = Stage.RESTORED;
        state.restored = true;
    }

    @Override
    void save(Bundle out) {
        out.putInt("restore", stage.ordinal());
    }

    @Override
    void load(Bundle saved) {
        stage = Stage.values()[saved.getInt("restore")];
        if (stage == Stage.PREVIEW || stage == Stage.RESTORING) stage = Stage.CHOOSE;
    }

    @Override
    boolean onNext() {
        if (stage != Stage.PREVIEW) return false;
        restore();
        return true;
    }

    @Override
    boolean onBack() {
        // Not while a backup is being written in.
        if (stage == Stage.RESTORING) return true;
        if (stage != Stage.PREVIEW) return false;
        // From a backup's contents back to the choice.
        stage = Stage.CHOOSE;
        screen.show();
        return true;
    }

    @Override
    void show() {
        switch (stage) {
            case CHOOSE:
                add(title(R.string.onboarding_restore_title, 28));
                add(body(R.string.onboarding_restore_body, 18));
                add(choice(R.string.onboarding_restore_new, R.string.onboarding_restore_new_body, () -> {
                    state.restored = false;
                    screen.forward();
                }), 20);
                add(choice(R.string.onboarding_restore_yes, R.string.onboarding_restore_yes_body, this::openPicker), 12);
                add(note(R.string.onboarding_restore_where), 16);
                if (wrong) add(warning(R.string.onboarding_restore_wrong), 12);
                // The two choices are the buttons.
                next.setVisibility(View.GONE);
                break;
            case PREVIEW:
                showPreview();
                break;
            case RESTORING:
                add(title(R.string.onboarding_restoring, 28));
                add(progress(-1), 20);
                next.setEnabled(false);
                break;
            case RESTORED:
                add(roundIcon(R.drawable.ic_check_circle), 8);
                add(title(R.string.onboarding_restored_title, 28));
                add(body(R.string.onboarding_restored_body, 18));
                add(note(R.string.onboarding_restored_file), 12);
                next.setEnabled(true);
                break;
        }
    }

    /** One of the two big choices. */
    private View choice(int titleRes, int bodyRes, Runnable tap) {
        MaterialCardView card = card(false);
        LinearLayout row = new LinearLayout(screen);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(96));
        row.setPadding(dp(16), dp(14), dp(12), dp(14));
        LinearLayout labels = column(0);
        labels.addView(medium(text(titleRes, 20)));
        labels.addView(body(bodyRes, 16), marginTop(match(), 4));
        row.addView(labels, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(row);
        card.setOnClickListener(v -> tap.run());
        return card;
    }

    private void openPicker() {
        wrong = false;
        try {
            pick.launch(new String[]{"application/zip", "application/octet-stream"});
        } catch (ActivityNotFoundException e) {
            say(R.string.backup_import_failed);
        }
    }

    /** Reads what the picked file holds, changing nothing; a file that isn't a backup says so. */
    private void read(Uri uri) {
        Context app = screen.getApplicationContext();
        new Thread(() -> {
            Backup.Preview p;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                p = Backup.preview(app.getPackageName(), app.getFilesDir(), in);
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Not a backup", e);
                p = null;
            }
            Backup.Preview read = p;
            screen.runOnUiThread(() -> {
                if (read == null) {
                    wrong = true;
                    stage = Stage.CHOOSE;
                } else {
                    backup = uri;
                    preview = read;
                    stage = Stage.PREVIEW;
                }
                screen.show();
            });
        }, "onboarding-backup").start();
    }

    private void showPreview() {
        add(title(R.string.onboarding_preview_title, 28));
        add(body(preview.madeAt > 0 && !preview.version.isEmpty()
                ? screen.getString(R.string.onboarding_preview_made,
                        DateFormat.getDateInstance(DateFormat.LONG).format(new Date(preview.madeAt)), preview.version)
                : screen.getString(R.string.onboarding_preview_made_unknown), 18));
        MaterialCardView card = card(true);
        LinearLayout box = column(dp(16));
        List<String> names = new ArrayList<>();
        for (String code : preview.languages) names.add(Languages.name(code));
        if (!names.isEmpty()) {
            box.addView(okRow(screen.getString(R.string.onboarding_preview_languages,
                    Onboarding.list(names, screen.getString(R.string.onboarding_and)))));
        }
        addCount(box, R.plurals.onboarding_preview_words, preview.words);
        addCount(box, R.plurals.onboarding_preview_never, preview.never);
        addCount(box, R.plurals.onboarding_preview_learned, preview.learned);
        if (preview.settings) box.addView(okRow(R.string.onboarding_preview_settings), marginTop(match(), 12));
        card.addView(box);
        add(card, 16);
        add(callout(R.string.onboarding_preview_not, false), 16);
        next.setText(R.string.onboarding_preview_restore);
        next.setEnabled(true);
        showSkip(R.string.onboarding_preview_other, () -> {
            stage = Stage.CHOOSE;
            openPicker();
            screen.show();
        });
    }

    private void addCount(LinearLayout box, int plural, int n) {
        if (n > 0) box.addView(okRow(screen.getResources().getQuantityString(plural, n, n)), marginTop(match(), 12));
    }

    /**
     * Replaces this phone's settings and data with the backup's (a fresh
     * install has nothing to lose, so no question first), then starts the
     * app again from the files, on this step's "done".
     */
    private void restore() {
        Uri uri = backup;
        if (uri == null) return;
        stage = Stage.RESTORING;
        screen.show();
        Context app = screen.getApplicationContext();
        new Thread(() -> {
            boolean ok;
            try (InputStream in = app.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("no input stream");
                Backup.restore(app.getPackageName(), app.getFilesDir(), in);
                ok = true;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Restore failed", e);
                ok = false;
            }
            boolean done = ok;
            screen.runOnUiThread(() -> {
                if (!done) {
                    stage = Stage.CHOOSE;
                    screen.show();
                    say(R.string.backup_import_failed);
                    return;
                }
                // Everything read before is from before the restore: start again from the files.
                screen.startActivity(new Intent(app, OnboardingActivity.class)
                        .putExtra(OnboardingActivity.EXTRA_RESTORED, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
                Runtime.getRuntime().exit(0);
            });
        }, "onboarding-restore").start();
    }
}
