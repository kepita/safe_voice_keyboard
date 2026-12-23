package dev.notune.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.Test;

/** What the first start shows of a backup before restoring it, read without changing anything. */
public class BackupPreviewTest {

    private static final String APP = "io.github.kepita.safevoicekeyboard";

    private static byte[] zip(String[]... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String[] e : entries) {
                ZipEntry entry = new ZipEntry(e[0]);
                entry.setTime(1_797_000_000_000L);
                zip.putNextEntry(entry);
                zip.write(e[1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static String[] manifest(String app) {
        return new String[]{"manifest.json", "{\"app\":\"" + app + "\",\"format\":1,\"version\":\"0.29.0\"}"};
    }

    private static File dir() throws IOException {
        return Files.createTempDirectory("backup").toFile();
    }

    @Test
    public void whatIsInIt() throws IOException {
        File dir = dir();
        byte[] backup = zip(manifest(APP),
                new String[]{"files/languages.properties", "languages=fr,en,nl\ncurrent=fr\n"},
                new String[]{"files/dictionary.json", "{\"words\":[{\"word\":\"Gooiland\"},{\"word\":\"Revolut\"},{\"word\":\"Kepita\"}],"
                        + "\"never\":[{\"phrase\":\"euh\"}]}"},
                new String[]{"files/suggestions.json", "{\"sets\":{\"fr\":{\"words\":{\"bonjour\":3,\"merci\":2}},"
                        + "\"en\":{\"words\":{\"hello\":1}}}}"},
                new String[]{"files/auto_record", ""});
        Backup.Preview p = Backup.preview(APP, dir, new ByteArrayInputStream(backup));
        assertEquals("0.29.0", p.version);
        assertEquals(1_797_000_000_000L, p.madeAt, 2000);
        assertEquals(Arrays.asList("fr", "en", "nl"), p.languages);
        assertEquals(3, p.words);
        assertEquals(1, p.never);
        assertEquals(3, p.learned);
        assertTrue(p.settings);
        // Read only: nothing was written.
        String[] left = dir.list();
        assertEquals(0, left == null ? 0 : left.length);
    }

    @Test
    public void personalDataOnlyIsNoSettings() throws IOException {
        byte[] backup = zip(manifest(APP), new String[]{"files/dictionary.json", "{\"words\":[]}"});
        Backup.Preview p = Backup.preview(APP, dir(), new ByteArrayInputStream(backup));
        assertFalse(p.settings);
        assertTrue(p.languages.isEmpty());
        assertEquals(0, p.words);
    }

    @Test
    public void notABackupOfThisApp() throws IOException {
        for (byte[] file : Arrays.asList(
                zip(manifest("com.example.other")),
                zip(new String[]{"photo.jpg", "jpeg"}),
                "%PDF-1.4 not a zip".getBytes(StandardCharsets.UTF_8))) {
            try {
                Backup.preview(APP, dir(), new ByteArrayInputStream(file));
                fail("read as a backup");
            } catch (IOException expected) {
                // Nothing to show, nothing changed.
            }
        }
    }

    @Test
    public void theFirstStartIsEachPhonesOwn() {
        // A backup made after the first start must not skip it on a new phone.
        assertFalse(Backup.isBackupName(AppSettings.Switch.ONBOARDING_DONE.file));
        assertTrue(Backup.isBackupName("auto_record"));
    }
}
