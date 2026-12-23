package dev.notune.transcribe;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Settings › Advanced › Export / Import: every setting and the personal
 * data in one zip, to keep or to set up another phone.
 *
 * <p>In the file: the app's own files (settings, the dictionary and its
 * exclusion list, e-mail addresses, the words learned for suggestions, the
 * language model's instructions). The encrypted ones ({@link SecureStore})
 * go in readable, since their key never leaves the phone, and are
 * encrypted again on import. Left out: the clipboard list (codes, copied
 * texts), the speech and language models and which ones are picked (they
 * belong to this phone), the usage metrics and their install ID, and any
 * file over 5 MB. Saved and opened through Android's file picker, so the
 * app needs no storage permission.
 *
 * <p>Import replaces: the files of this kind on the phone are removed,
 * then those in the backup written, so a setting turned on here but off in
 * the backup ends up off. A file that isn't this app's backup, or is
 * damaged, changes nothing.
 */
final class Backup {
    private static final String TAG = "Backup";
    static final String MANIFEST = "manifest.json";
    private static final String PREFIX = "files/";
    private static final int FORMAT = 1;
    private static final long MAX_FILE = 5L * 1024 * 1024;
    private static final long MAX_TOTAL = 20L * 1024 * 1024;

    /**
     * Kept on this phone only: the clipboard, metrics, the picked models, and
     * whether this phone's first start is done (a new phone has its own).
     */
    private static final Set<String> LEFT_OUT = new HashSet<>(Arrays.asList(
            ClipboardHistory.FILE_NAME, Metrics.LOG_FILE, AppSettings.Text.METRICS_ID.file,
            AppSettings.Text.ACTIVE_MODEL.file, AppSettings.Text.OLD_ENGLISH_MODEL.file,
            AppSettings.Text.LLM_MODEL.file, AppSettings.Switch.ONBOARDING_DONE.file));

    /** Stored encrypted on the phone: plain text in the backup. */
    private static final Set<String> ENCRYPTED = new HashSet<>(Arrays.asList(
            Dictionary.FILE, FixedWords.EXCLUSIONS_FILE, EmailAddresses.FILE, LearnedWords.FILE));

    private Backup() {}

    /** A file of the app's that goes in a backup (and is replaced by an import). */
    static boolean backedUp(File f) {
        String name = f.getName();
        return f.isFile() && f.length() <= MAX_FILE && isBackupName(name);
    }

    static boolean isBackupName(String name) {
        return !name.isEmpty() && !name.startsWith(".") && !name.contains("/") && !name.contains("\\")
                && !name.endsWith(".tmp") && !name.endsWith(".unreadable") && !LEFT_OUT.contains(name);
    }

    /** Writes the backup of {@code dir} (the app's files) to {@code out}. */
    static void write(Context ctx, File dir, OutputStream out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            JSONObject m = new JSONObject();
            try {
                m.put("app", ctx.getPackageName());
                m.put("format", FORMAT);
                m.put("version", Metrics.versionName(ctx));
            } catch (JSONException e) {
                throw new IOException(e);
            }
            put(zip, MANIFEST, m.toString().getBytes(StandardCharsets.UTF_8));
            File[] files = dir.listFiles();
            if (files == null) return;
            Arrays.sort(files);
            for (File f : files) {
                if (!backedUp(f)) continue;
                byte[] bytes;
                if (ENCRYPTED.contains(f.getName())) {
                    String text = SecureStore.read(f);
                    if (text == null) continue;
                    bytes = text.getBytes(StandardCharsets.UTF_8);
                } else {
                    bytes = Files.readAllBytes(f.toPath());
                }
                put(zip, PREFIX + f.getName(), bytes);
            }
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(bytes);
        zip.closeEntry();
    }

    /** A backup as read: its manifest, when it was made (-1 if unknown), and its files by name. */
    private static final class Read {
        JSONObject manifest;
        long madeAt = -1;
        final Map<String, byte[]> files = new HashMap<>();
    }

    /**
     * Reads a backup whole, in memory. Throws if it isn't this app's, is of
     * another format, is too large, or names a file outside the app's folder.
     */
    private static Read read(String packageName, File dir, InputStream in) throws IOException {
        Read r = new Read();
        String dirPath = dir.getCanonicalPath() + File.separator;
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                byte[] bytes = readEntry(zip);
                total += bytes.length;
                if (total > MAX_TOTAL) throw new IOException("backup too large");
                String name = e.getName();
                if (MANIFEST.equals(name)) {
                    try {
                        r.manifest = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                    } catch (JSONException x) {
                        throw new IOException("bad manifest", x);
                    }
                    r.madeAt = e.getTime();
                } else if (name.startsWith(PREFIX) && isBackupName(name.substring(PREFIX.length()))) {
                    // Only a file directly in the app's folder ("Zip Slip": never a path out of it).
                    File target = new File(dir, name.substring(PREFIX.length()));
                    String path = target.getCanonicalPath();
                    if (!path.startsWith(dirPath) || path.indexOf(File.separatorChar, dirPath.length()) >= 0) {
                        throw new IOException("bad entry");
                    }
                    r.files.put(target.getName(), bytes);
                }
            }
        }
        if (r.manifest == null || !packageName.equals(r.manifest.optString("app"))
                || r.manifest.optInt("format", 0) != FORMAT) {
            throw new IOException("not a backup of this app");
        }
        return r;
    }

    /** What a backup holds, for showing before it is restored. */
    static final class Preview {
        /** The app version that made it, "" if unknown. */
        String version = "";
        /** When it was made (ms), -1 if unknown. */
        long madeAt = -1;
        final List<String> languages = new ArrayList<>();
        /** My words, and the words never to write. */
        int words, never;
        /** Words learned from typing, over all languages. */
        int learned;
        /** It holds settings besides these (keyboard, Speak screen, Auto Fix…). */
        boolean settings;
    }

    /** Reads a backup without changing anything. Throws as {@link #restore} does for a file that isn't one. */
    static Preview preview(String packageName, File dir, InputStream in) throws IOException {
        Read r = read(packageName, dir, in);
        Preview p = new Preview();
        p.version = r.manifest.optString("version", "");
        p.madeAt = r.madeAt;
        Set<String> personal = new HashSet<>(ENCRYPTED);
        byte[] languages = r.files.get(Languages.FILE_NAME);
        if (languages != null) {
            Properties props = new Properties();
            props.load(new java.io.StringReader(new String(languages, StandardCharsets.UTF_8)));
            p.languages.addAll(Languages.parse(props).languages);
            personal.add(Languages.FILE_NAME);
        }
        byte[] dictionary = r.files.get(Dictionary.FILE);
        if (dictionary != null) {
            try {
                Dictionary.Data d = Dictionary.parse(new String(dictionary, StandardCharsets.UTF_8));
                p.words = d.words.size();
                p.never = d.never.size();
            } catch (JSONException e) {
                Log.w(TAG, "Unreadable dictionary in the backup", e);
            }
        }
        byte[] learned = r.files.get(LearnedWords.FILE);
        if (learned != null) {
            try {
                JSONObject sets = new JSONObject(new String(learned, StandardCharsets.UTF_8)).optJSONObject("sets");
                if (sets != null) {
                    for (java.util.Iterator<String> it = sets.keys(); it.hasNext(); ) {
                        JSONObject set = sets.optJSONObject(it.next());
                        JSONObject words = set == null ? null : set.optJSONObject("words");
                        if (words != null) p.learned += words.length();
                    }
                }
            } catch (JSONException e) {
                Log.w(TAG, "Unreadable learned words in the backup", e);
            }
        }
        for (String name : r.files.keySet()) {
            if (!personal.contains(name)) {
                p.settings = true;
                break;
            }
        }
        return p;
    }

    /**
     * Reads a backup from {@code in} and, only if it is this app's and whole,
     * replaces the app's files in {@code dir} with it. Throws (changing
     * nothing) otherwise.
     */
    static void restore(String packageName, File dir, InputStream in) throws IOException {
        Read r = read(packageName, dir, in);
        Map<File, byte[]> files = new HashMap<>();
        for (Map.Entry<String, byte[]> e : r.files.entrySet()) files.put(new File(dir, e.getKey()), e.getValue());
        // Whole and ours: replace.
        File[] current = dir.listFiles();
        if (current != null) {
            for (File f : current) {
                if (backedUp(f) && !f.delete()) Log.w(TAG, "Could not remove " + f.getName());
            }
        }
        for (Map.Entry<File, byte[]> e : files.entrySet()) {
            File f = e.getKey();
            if (ENCRYPTED.contains(f.getName())) {
                SecureStore.write(f, new String(e.getValue(), StandardCharsets.UTF_8));
            } else {
                Files.write(f.toPath(), e.getValue());
            }
        }
    }

    private static byte[] readEntry(ZipInputStream zip) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = zip.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_FILE) throw new IOException("file too large");
        }
        return out.toByteArray();
    }
}
