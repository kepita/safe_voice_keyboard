package dev.notune.transcribe;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.util.Log;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ImageView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.widget.ImageViewCompat;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.snackbar.Snackbar;

import java.io.IOException;
import java.io.OutputStream;
import java.util.function.Consumer;

/**
 * A part of the home screen ({@link MainActivity}): one or more of its
 * cards, or a group of its settings, with the views of its own layout file.
 */
abstract class HomeCard {
    final AppCompatActivity home;

    HomeCard(AppCompatActivity home) {
        this.home = home;
    }

    /** The home screen shows (again): what it says may have changed elsewhere meanwhile. */
    void refresh() {}

    final <T extends View> T find(int id) {
        return home.findViewById(id);
    }

    final void onTap(int id, Runnable action) {
        find(id).setOnClickListener(v -> action.run());
    }

    /** A button that opens a page of its own. */
    final void opens(int id, Class<?> page) {
        onTap(id, () -> home.startActivity(new Intent(home, page)));
    }

    /** A switch, on or off now, and what a change of it does. */
    final void bindSwitch(int id, boolean on, Consumer<Boolean> change) {
        CompoundButton sw = find(id);
        // Bound again (developer mode): showing it is no change.
        sw.setOnCheckedChangeListener(null);
        sw.setChecked(on);
        sw.setOnCheckedChangeListener((button, checked) -> change.accept(checked));
    }

    /** A message along the bottom of the screen. */
    final void say(int message) {
        Snackbar.make(find(android.R.id.content), message, Snackbar.LENGTH_LONG).show();
    }

    /** What {@link #saveTo} writes. */
    interface Contents {
        void write(OutputStream out) throws IOException;
    }

    /** Asks where to save a file of this name (a "create document" launcher). */
    final void askWhere(ActivityResultLauncher<String> launcher, String name, int failed) {
        try {
            launcher.launch(name);
        } catch (ActivityNotFoundException e) {
            say(failed);
        }
    }

    /** Writes to the file picked (null: none was), off the main thread, then says how it went. */
    final void saveTo(Uri uri, Contents contents, int done, int failed) {
        if (uri == null) return;
        Context app = home.getApplicationContext();
        new Thread(() -> {
            int message = done;
            try (OutputStream out = app.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("no output stream");
                contents.write(out);
            } catch (IOException | RuntimeException e) {
                Log.w("HomeCard", "Could not write the file", e);
                message = failed;
            }
            int said = message;
            home.runOnUiThread(() -> say(said));
        }).start();
    }

    /** Green tick when done, red error mark otherwise. */
    final void setStatusIcon(int id, boolean ready, int description) {
        ImageView icon = find(id);
        icon.setImageResource(ready ? R.drawable.ic_check_circle : R.drawable.ic_error);
        int tint = ready ? ContextCompat.getColor(home, R.color.status_ok)
                : MaterialColors.getColor(home, androidx.appcompat.R.attr.colorError, 0);
        ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(tint));
        icon.setContentDescription(home.getString(description));
    }
}
