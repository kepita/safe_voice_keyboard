package dev.notune.transcribe;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;

/** Importing a model, from the picked file to its place, and everything that can go wrong on the way. */
public class ModelImportTest {
    private static final byte[] MODEL = "a model's weights".getBytes();

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    private File folder;
    /** What the screen was told, in order. */
    private final List<String> told = new ArrayList<>();
    /** The question about a file that differs: its answers, or null if none is open. */
    private Runnable keep;
    private Runnable delete;
    private boolean screenLeft;
    /** Work for the background, run by {@link #copyNow}. */
    private final Queue<Runnable> work = new ArrayDeque<>();
    private long room = Long.MAX_VALUE;

    @Before
    public void aFolder() throws IOException {
        folder = tmp.newFolder("models");
    }

    private final ModelImport.Screen screen = new ModelImport.Screen() {
        @Override public void onWrongFile() { told.add("wrong file"); }
        @Override public void onNoRoom() { told.add("no room"); }
        @Override public void onCopying(String name, int percent) { told.add(name + " " + percent + "%"); }
        @Override public void onCopied() { told.add("copied"); }
        @Override public void onFailed() { told.add("failed"); }
        @Override public void onDeleted() { told.add("deleted"); }
        @Override public void onImported(String name, boolean checked) { told.add(name + (checked ? " checked" : " in")); }

        @Override
        public boolean askToKeep(String name, Runnable k, Runnable d) {
            if (screenLeft) return false;
            told.add("keep " + name + "?");
            keep = k;
            delete = d;
            return true;
        }
    };

    private void start(String name, long size, ModelImportStream stream) {
        // "published.gguf" is the only published model, with MODEL's size and checksum.
        new ModelImport(folder, ModelStore::isGguf, bytes -> bytes <= room,
                n -> n.equals("published.gguf") ? new KnownModels.Known(MODEL.length, sha256(MODEL)) : null,
                work::add, Runnable::run, screen).start(new ModelImport.Picked() {
                    @Override public String name() { return name; }
                    @Override public long size() { return size; }
                    @Override public InputStream open() throws IOException { return stream.open(); }
                });
    }

    private interface ModelImportStream {
        InputStream open() throws IOException;
    }

    private void start(String name, byte[] contents) {
        start(name, contents.length, () -> new ByteArrayInputStream(contents));
    }

    private void copyNow() {
        while (!work.isEmpty()) work.remove().run();
    }

    private static String sha256(byte[] bytes) {
        try {
            return KnownModels.hex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private void told(String... expected) {
        assertEquals(Arrays.asList(expected), told);
        told.clear();
    }

    private void inFolder(String... names) {
        String[] files = folder.list();
        Arrays.sort(files);
        assertArrayEquals(names, files);
    }

    // --- As it should go --------------------------------------------------------------

    @Test
    public void aModelOfYourOwn() throws IOException {
        start("mine.gguf", MODEL);
        told("mine.gguf 0%");
        copyNow();
        told("mine.gguf 100%", "copied", "mine.gguf in");
        inFolder("mine.gguf");
        assertArrayEquals(MODEL, Files.readAllBytes(new File(folder, "mine.gguf").toPath()));
    }

    @Test
    public void aPublishedModelIsChecked() {
        start("published.gguf", MODEL);
        copyNow();
        told("published.gguf 0%", "published.gguf 100%", "copied", "published.gguf checked");
        inFolder("published.gguf");
    }

    @Test
    public void ofUnknownSize() {
        start("mine.gguf", -1, () -> new ByteArrayInputStream(MODEL));
        copyNow();
        told("mine.gguf -1%", "copied", "mine.gguf in");
    }

    @Test
    public void aNewerFileTakesTheOldOnesPlace() throws IOException {
        Files.write(new File(folder, "mine.gguf").toPath(), new byte[]{1});
        start("mine.gguf", MODEL);
        copyNow();
        inFolder("mine.gguf");
        assertArrayEquals(MODEL, Files.readAllBytes(new File(folder, "mine.gguf").toPath()));
    }

    // --- Not a model, or no place for it ------------------------------------------------

    @Test
    public void theWrongFile() {
        for (String name : new String[]{"photo.jpg", "model.gguf.part", null}) {
            start(name, MODEL);
            told("wrong file");
        }
        assertTrue("nothing to copy", work.isEmpty());
        inFolder();
    }

    @Test
    public void neverOutsideTheFolder() {
        for (String name : new String[]{"../x.gguf", "a/x.gguf"}) {
            start(name, MODEL);
            told("failed");
        }
        inFolder();
    }

    @Test
    public void onlyTheLastPartOfAName() {
        assertEquals("x.gguf", ModelImporter.safeFileName("../../x.gguf"));
        assertEquals("x.gguf", ModelImporter.safeFileName("C:\\models\\x.gguf"));
        for (String name : new String[]{null, "", " ", "..", ".hidden.gguf", "a/"}) {
            assertEquals("a/".equals(name) ? "a" : null, ModelImporter.safeFileName(name));
        }
    }

    // --- A wrong checksum -------------------------------------------------------------

    /** A download that broke off: the published model's name, half its size. */
    private void damaged() {
        start("published.gguf", Arrays.copyOf(MODEL, MODEL.length / 2));
        copyNow();
        told("published.gguf 0%", "published.gguf 100%", "copied", "keep published.gguf?");
        inFolder("published.gguf.part");
    }

    @Test
    public void aDamagedOneIsDeleted() {
        damaged();
        delete.run();
        told("deleted");
        inFolder();
    }

    @Test
    public void orKeptAllTheSame() {
        damaged();
        keep.run();
        told("published.gguf in");
        inFolder("published.gguf");
    }

    @Test
    public void theRightSizeIsNotEnough() {
        byte[] other = MODEL.clone();
        other[3] ^= 1;
        start("published.gguf", other);
        copyNow();
        assertEquals("keep published.gguf?", told.get(told.size() - 1));
    }

    // --- A full phone -----------------------------------------------------------------

    @Test
    public void noRoomForIt() {
        room = MODEL.length - 1;
        start("mine.gguf", MODEL);
        told("no room");
        inFolder();
        room = MODEL.length;
        start("mine.gguf", MODEL);
        copyNow();
        inFolder("mine.gguf");
    }

    /** Full before the end after all, or the file's app stops giving it: nothing is left of it. */
    @Test
    public void itBreaksOffHalfway() {
        start("mine.gguf", 10, () -> new InputStream() {
            private int given;

            @Override
            public int read() throws IOException {
                if (given++ == 5) throw new IOException("No space left on device");
                return 1;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                b[off] = (byte) read();
                return 1;
            }
        });
        copyNow();
        assertEquals(Arrays.asList("mine.gguf 50%", "copied", "failed"), told.subList(told.size() - 3, told.size()));
        inFolder();
    }

    @Test
    public void itCantBeReadAtAll() {
        List<ModelImportStream> unreadable = Arrays.asList(() -> null,
                () -> { throw new IOException("gone"); },
                () -> { throw new SecurityException("not allowed any more"); });
        for (ModelImportStream s : unreadable) {
            start("mine.gguf", 10, s);
            copyNow();
            told("mine.gguf 0%", "copied", "failed");
            inFolder();
        }
    }

    // --- Cancelled --------------------------------------------------------------------

    /** Back while it copies: a good model still gets its place… */
    @Test
    public void theScreenIsLeftMeanwhile() {
        start("published.gguf", MODEL);
        screenLeft = true;
        copyNow();
        assertEquals("published.gguf checked", told.get(told.size() - 1));
        inFolder("published.gguf");
    }

    /** …and a damaged one goes: there is no screen to ask on. */
    @Test
    public void theScreenIsLeftAndTheFileIsDamaged() {
        start("published.gguf", new byte[]{1, 2, 3});
        screenLeft = true;
        copyNow();
        assertEquals("deleted", told.get(told.size() - 1));
        assertFalse(told.contains("keep published.gguf?"));
        inFolder();
    }

    /** The app was closed while it copied: the part it left goes, a model and a copy still running stay. */
    @Test
    public void whatABrokenOffImportLeft() throws IOException {
        for (String name : new String[]{"big.gguf.part", "good.gguf"}) {
            Files.write(new File(folder, name).toPath(), MODEL);
        }
        start("mine.gguf", MODEL);
        Files.write(new File(folder, "mine.gguf.part").toPath(), new byte[]{1});
        ModelImport.deleteLeftovers(folder);
        inFolder("good.gguf", "mine.gguf.part");
        copyNow();
        inFolder("good.gguf", "mine.gguf");
        ModelImport.deleteLeftovers(new File(folder, "none"));
    }
}
