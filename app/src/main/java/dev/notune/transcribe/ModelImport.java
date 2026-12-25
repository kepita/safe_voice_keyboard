package dev.notune.transcribe;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;

/**
 * Brings a model file the user picked into the app, the one way for speech
 * and language models: is it a model, is there room, copy it (next to its
 * place, as {@code name.part}), compare it with the published one, ask when
 * it differs, and move it into place. Without Android, for the tests;
 * {@link ModelImporter} connects it to the phone and its file picker.
 */
final class ModelImport {
    private static final String TAG = "ModelImport";
    private static final String PART = ".part";

    /** The file the user picked. */
    interface Picked {
        /** Its name, without folders; null if it has none that will do. */
        String name();

        /** In bytes, -1 if unknown. */
        long size();

        /** Null, or an exception, if it can't be read. */
        InputStream open() throws IOException;
    }

    /** What a screen makes of it. All on the main thread. */
    interface Screen {
        /** Not a model's file. */
        void onWrongFile();

        void onNoRoom();

        /** It is being copied: {@code percent} done, -1 if its size is unknown. */
        void onCopying(String name, int percent);

        /** The copying is over; what came of it follows. */
        void onCopied();

        /** It couldn't be copied, or not moved into place. Nothing is left of it. */
        void onFailed();

        /**
         * It has a published model's name, but isn't identical to it: most
         * likely a download that broke off or got damaged. Keep it, or
         * delete it; false if that can't be asked (the screen was left).
         */
        boolean askToKeep(String name, Runnable keep, Runnable delete);

        /** It was deleted after that question. */
        void onDeleted();

        /**
         * It is in its place. {@code checked}: identical to the published
         * one. Told too when the screen was left meanwhile.
         */
        void onImported(String name, boolean checked);
    }

    /** The parts being written now, by any screen. */
    private static final Set<File> writing = Collections.synchronizedSet(new HashSet<>());

    private final File folder;
    private final Predicate<String> isModel;
    private final LongPredicate hasRoom;
    private final Function<String, KnownModels.Known> published;
    private final Executor background;
    private final Executor main;
    private final Screen screen;

    /**
     * @param folder    where the models are
     * @param isModel   whether a file of this name can be one
     * @param hasRoom   whether so many bytes fit (-1: unknown)
     * @param published what is known of the published model of this name, or null
     */
    ModelImport(File folder, Predicate<String> isModel, LongPredicate hasRoom,
                Function<String, KnownModels.Known> published, Executor background, Executor main, Screen screen) {
        this.folder = folder;
        this.isModel = isModel;
        this.hasRoom = hasRoom;
        this.published = published;
        this.background = background;
        this.main = main;
        this.screen = screen;
    }

    void start(Picked file) {
        String name = file.name();
        long size = file.size();
        if (name == null || !isModel.test(name)) {
            screen.onWrongFile();
            return;
        }
        if (!hasRoom.test(size)) {
            screen.onNoRoom();
            return;
        }
        File dest = inFolder(name);
        if (dest == null) {
            screen.onFailed();
            return;
        }
        File part = new File(folder, name + PART);
        writing.add(part);
        screen.onCopying(name, size > 0 ? 0 : -1);
        background.execute(() -> {
            // SHA-256 while copying, to check the file against the published one.
            String sha256 = copy(file, part, size, percent -> main.execute(() -> screen.onCopying(name, percent)));
            main.execute(() -> {
                screen.onCopied();
                check(name, part, dest, sha256);
                // Only now: until it is in its place, it isn't a leftover.
                writing.remove(part);
            });
        });
    }

    /** Where {@code name} goes; null if that would be outside the folder. */
    private File inFolder(String name) {
        File dest = new File(folder, name);
        try {
            return folder.getCanonicalFile().equals(dest.getCanonicalFile().getParentFile()) ? dest : null;
        } catch (IOException e) {
            Log.e(TAG, "Refusing model file name", e);
            return null;
        }
    }

    private void check(String name, File part, File dest, String sha256) {
        if (sha256 == null) {
            part.delete();
            screen.onFailed();
            return;
        }
        KnownModels.Known known = published.apply(name);
        if (known == null || known.matches(part.length(), sha256)) {
            install(name, part, dest, known != null);
            return;
        }
        Runnable delete = () -> {
            part.delete();
            screen.onDeleted();
        };
        if (!screen.askToKeep(name, () -> install(name, part, dest, false), delete)) delete.run();
    }

    private void install(String name, File part, File dest, boolean checked) {
        if (part.renameTo(dest)) {
            screen.onImported(name, checked);
        } else {
            part.delete();
            screen.onFailed();
        }
    }

    /**
     * Copies {@code file} to {@code part}, telling the percentage done when
     * the size is known. Returns the copy's SHA-256 in hex, or null if it
     * failed. Off the main thread.
     */
    private static String copy(Picked file, File part, long size, IntConsumer percent) {
        try (InputStream in = file.open(); OutputStream out = new FileOutputStream(part)) {
            if (in == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1024 * 1024];
            long copied = 0;
            int last = -1;
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                digest.update(buf, 0, read);
                copied += read;
                int now = size > 0 ? (int) Math.min(100, copied * 100 / size) : -1;
                if (now != last) {
                    last = now;
                    percent.accept(now);
                }
            }
            return KnownModels.hex(digest.digest());
        } catch (IOException | RuntimeException | NoSuchAlgorithmException e) {
            Log.e(TAG, "Model import failed", e);
            return null;
        }
    }

    /**
     * Deletes what imports that broke off left in {@code folder} (the app was
     * closed while it copied): parts of files, up to several GB, that nothing
     * would ever use.
     */
    static void deleteLeftovers(File folder) {
        File[] parts = folder.listFiles((dir, name) -> name.endsWith(PART));
        if (parts == null) return;
        for (File part : parts) {
            if (!writing.contains(part) && part.delete()) Log.i(TAG, "Deleted what a broken-off import left");
        }
    }
}
