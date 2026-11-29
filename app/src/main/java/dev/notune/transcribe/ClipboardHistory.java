package dev.notune.transcribe;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.os.PersistableBundle;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The voice keyboard's clipboard list: the last {@link #MAX_ITEMS} texts that
 * were on the clipboard while the keyboard was active (or when it opened),
 * newest first, kept until the user deletes them.
 *
 * Android only lets the active keyboard read the clipboard, so copies made
 * while another keyboard is in use show up only as the clip that's current
 * when this keyboard opens. Clips that apps mark as sensitive (passwords from
 * a password manager) are never stored. The file lives in the app's private
 * storage and is excluded from Android backups (res/xml/backup_rules.xml,
 * data_extraction_rules.xml).
 */
final class ClipboardHistory {
    private static final String TAG = "ClipboardHistory";
    static final String FILE_NAME = "clipboard_history.json";
    private static final int MAX_ITEMS = 20;
    /** Longer texts are kept, but cut to this many characters. */
    private static final int MAX_CHARS = 10_000;
    /** ClipDescription.EXTRA_IS_SENSITIVE (Android 13+; the key is plain text). */
    private static final String EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE";

    private ClipboardHistory() {}

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), FILE_NAME);
    }

    /** The saved texts, newest first. */
    static List<String> load(Context ctx) {
        List<String> items = new ArrayList<>();
        File f = file(ctx);
        if (!f.exists()) return items;
        try {
            JSONArray array = new JSONArray(
                    new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                items.add(array.getString(i));
            }
        } catch (IOException | JSONException e) {
            Log.w(TAG, "Failed to read the clipboard list", e);
        }
        return items;
    }

    private static void save(Context ctx, List<String> items) {
        JSONArray array = new JSONArray();
        for (String item : items) array.put(item);
        try {
            Files.write(file(ctx).toPath(), array.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Failed to write the clipboard list", e);
        }
    }

    /**
     * Adds the text of {@code clip} at the top (moving it up if it's already
     * listed). Returns false if nothing was added: no text, or marked
     * sensitive.
     */
    static boolean add(Context ctx, ClipData clip) {
        if (clip == null || clip.getItemCount() == 0 || isSensitive(clip.getDescription())) {
            return false;
        }
        CharSequence raw = clip.getItemAt(0).coerceToText(ctx);
        if (raw == null) return false;
        String text = raw.toString();
        if (text.trim().isEmpty()) return false;
        if (text.length() > MAX_CHARS) text = text.substring(0, MAX_CHARS);

        List<String> items = load(ctx);
        if (!items.isEmpty() && items.get(0).equals(text)) return false;
        items.remove(text);
        items.add(0, text);
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
        save(ctx, items);
        return true;
    }

    static void remove(Context ctx, String text) {
        List<String> items = load(ctx);
        if (items.remove(text)) save(ctx, items);
    }

    static void clear(Context ctx) {
        //noinspection ResultOfMethodCallIgnored
        file(ctx).delete();
    }

    private static boolean isSensitive(ClipDescription description) {
        if (description == null) return false;
        PersistableBundle extras = description.getExtras();
        return extras != null && extras.getBoolean(EXTRA_IS_SENSITIVE, false);
    }
}
