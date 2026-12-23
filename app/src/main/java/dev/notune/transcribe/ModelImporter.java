package dev.notune.transcribe;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.IntConsumer;

/**
 * Copies a speech model the user picked (a .gguf file from the system file
 * picker) into the models folder, with its SHA-256 worked out on the way so
 * it can be checked against the published one ({@link KnownModels}). Used by
 * the models screen and the first start.
 */
final class ModelImporter {
    private static final String TAG = "ModelImporter";
    /** Room kept free besides the model itself. */
    static final long FREE_SPACE_MARGIN = 64L * 1024 * 1024;

    private ModelImporter() {}

    /** The picked file's name as its provider gives it, made safe ({@link ModelsActivity#safeFileName}); null if none. */
    static String name(Context c, Uri uri) {
        String name = null;
        try (Cursor cursor = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = cursor.getString(idx);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query display name", e);
        }
        // Only the last path component, so "../x.gguf" can't land outside the models folder.
        return ModelsActivity.safeFileName(name != null ? name : uri.getLastPathSegment());
    }

    /** The picked file's size in bytes, -1 if its provider doesn't say. */
    static long size(Context c, Uri uri) {
        try (Cursor cursor = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query size", e);
        }
        return -1;
    }

    /**
     * True if there is room for a file of {@code size} bytes (with a margin),
     * counting cache Android would clear. Unknown size or free space: true
     * (a copy that runs out of space still fails cleanly).
     */
    static boolean hasRoom(Context c, long size) {
        if (size <= 0) return true;
        try {
            StorageManager sm = c.getSystemService(StorageManager.class);
            return sm.getAllocatableBytes(sm.getUuidForPath(c.getFilesDir())) >= size + FREE_SPACE_MARGIN;
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Failed to query free space", e);
            return true;
        }
    }

    /** Where {@code name} goes in the models folder; null if that would be anywhere else. */
    static File destination(Context c, String name) {
        return destination(ModelStore.modelsDir(c), name);
    }

    /** Where {@code name} goes in {@code dir}; null if that would be anywhere else. */
    static File destination(File dir, String name) {
        File dest = new File(dir, name);
        try {
            return dir.getCanonicalFile().equals(dest.getCanonicalFile().getParentFile()) ? dest : null;
        } catch (IOException e) {
            Log.e(TAG, "Refusing model file name", e);
            return null;
        }
    }

    /**
     * Copies {@code uri} to {@code tmp}, reporting the percentage done when
     * the size is known. Returns the copy's SHA-256 in hex, or null if it
     * failed. Off the main thread.
     */
    static String copy(Context c, Uri uri, File tmp, long size, IntConsumer percent) {
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1024 * 1024];
            long copied = 0;
            int read;
            int last = -1;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                digest.update(buf, 0, read);
                copied += read;
                if (size > 0) {
                    int pct = (int) Math.min(100, copied * 100 / size);
                    if (pct != last) {
                        last = pct;
                        percent.accept(pct);
                    }
                }
            }
            return KnownModels.hex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            Log.e(TAG, "Model import failed", e);
            return null;
        }
    }
}
