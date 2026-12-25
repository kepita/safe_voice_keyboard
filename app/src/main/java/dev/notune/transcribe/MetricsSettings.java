package dev.notune.transcribe;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.PersistableBundle;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Date;

/**
 * Settings › Advanced: usage metrics (on by default, on the phone only, never
 * text): the switch, how many events are kept, the {@link MetricsDashboard}
 * for the last 7 days, Copy summary, Export CSV (every event, to a file the
 * user picks) and Reset.
 */
final class MetricsSettings extends HomeCard {
    private static final String TAG = "MetricsSettings";

    private final MetricsDashboard dashboard;

    MetricsSettings(AppCompatActivity home) {
        super(home);
        dashboard = new MetricsDashboard(find(R.id.metrics_dashboard));
        bindSwitch(R.id.switch_metrics, Metrics.isEnabled(home), on -> Metrics.setEnabled(home, on));
        onTap(R.id.btn_metrics_copy, this::copySummary);
        Context app = home.getApplicationContext();
        ActivityResultLauncher<String> export = home.registerForActivityResult(
                new ActivityResultContracts.CreateDocument("text/csv"),
                uri -> saveTo(uri, out -> Metrics.writeCsv(app, out),
                        R.string.metrics_exported, R.string.metrics_export_failed));
        onTap(R.id.btn_metrics_export, () -> askWhere(export,
                "safe-voice-metrics-" + Metrics.day(new Date()) + ".csv", R.string.metrics_export_failed));
        onTap(R.id.btn_metrics_reset, this::askToReset);
    }

    /** The event count and the dashboard, read off the main thread. */
    @Override
    void refresh() {
        Context app = home.getApplicationContext();
        new Thread(() -> {
            int n = Metrics.count(app);
            Metrics.Stats stats = Metrics.dashboard(app);
            home.runOnUiThread(() -> {
                if (home.isFinishing() || home.isDestroyed()) return;
                ((TextView) find(R.id.text_metrics_count)).setText(
                        home.getResources().getQuantityString(R.plurals.metrics_count, n, n));
                dashboard.show(stats);
            });
        }).start();
    }

    private void askToReset() {
        new MaterialAlertDialogBuilder(home)
                .setTitle(R.string.metrics_reset_title)
                .setMessage(R.string.metrics_reset_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.metrics_reset, (d, w) ->
                        Metrics.reset(home, () -> home.runOnUiThread(() -> {
                            refresh();
                            say(R.string.metrics_reset_done);
                        })))
                .show();
    }

    /**
     * Copies the summary (per version, per step; small enough for the
     * clipboard). Marked sensitive, so it isn't shown in the copy preview
     * nor added to the keyboard's clipboard list.
     */
    private void copySummary() {
        Context app = home.getApplicationContext();
        new Thread(() -> {
            String summary = Metrics.summary(app);
            home.runOnUiThread(() -> {
                try {
                    ClipData clip = ClipData.newPlainText("metrics", summary);
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                    clip.getDescription().setExtras(extras);
                    home.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                    say(R.string.metrics_copied);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Copying the metrics failed", e);
                    say(R.string.metrics_export_failed);
                }
            });
        }).start();
    }
}
