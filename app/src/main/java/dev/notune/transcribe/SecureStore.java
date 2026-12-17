package dev.notune.transcribe;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The personal files (dictionary, exclusion list, e-mail addresses,
 * clipboard list, the words learned for suggestions), encrypted on the phone with AES-256-GCM. The key is made
 * once in the Android Keystore (the phone's secure hardware, TEE) and can't
 * be read out of it: a copy of the file, a backup or a USB extraction is
 * unreadable anywhere else. No user authentication: typing never asks for
 * anything. Someone using the unlocked phone itself is not kept out; the
 * screen lock does that.
 *
 * <p>File format: {@code SVK1}, the 12-byte IV, then the ciphertext with its
 * tag. A file without the header is an older plain one: it's read as it is
 * and written back encrypted. A file that can't be decrypted (the key gone,
 * a damaged file) is renamed {@code name.unreadable} and reads as missing,
 * so the keyboard carries on with empty data. If the Keystore can't be used
 * at all, files are written plain rather than lost.
 */
final class SecureStore {
    private static final String TAG = "SecureStore";
    private static final byte[] MAGIC = {'S', 'V', 'K', '1'};
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final String ALIAS = "svk_data";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    /** Where the key comes from: the Android Keystore (replaced in tests). */
    interface Keys {
        SecretKey key() throws GeneralSecurityException, IOException;
    }

    static Keys keys = SecureStore::keystoreKey;

    private SecureStore() {}

    /** The text of {@code name} in the app's files, or null if there's none (or it can't be read). */
    static String read(Context ctx, String name) {
        return read(new File(ctx.getFilesDir(), name));
    }

    /** Writes {@code text} to {@code name}, encrypted. False if nothing could be written. */
    static boolean write(Context ctx, String name, String text) {
        return write(new File(ctx.getFilesDir(), name), text);
    }

    static synchronized String read(File f) {
        if (!f.exists()) return null;
        byte[] bytes;
        try {
            bytes = Files.readAllBytes(f.toPath());
        } catch (IOException e) {
            Log.w(TAG, "Could not read " + f.getName(), e);
            return null;
        }
        if (!isSealed(bytes)) {
            // An older plain file: keep its text, and encrypt it from now on.
            String text = new String(bytes, StandardCharsets.UTF_8);
            write(f, text);
            return text;
        }
        try {
            return new String(open(keys.key(), bytes), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Log.e(TAG, "Could not decrypt " + f.getName() + "; set aside", e);
            File aside = new File(f.getParentFile(), f.getName() + ".unreadable");
            if (!f.renameTo(aside)) {
                Log.w(TAG, "Could not set aside " + f.getName());
            }
            return null;
        }
    }

    static synchronized boolean write(File f, String text) {
        byte[] plain = text.getBytes(StandardCharsets.UTF_8);
        byte[] out;
        try {
            out = seal(keys.key(), plain);
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            // No usable Keystore: better kept plain (as before) than lost.
            Log.e(TAG, "Could not encrypt " + f.getName() + "; written plain", e);
            out = plain;
        }
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try {
            Files.write(tmp.toPath(), out);
            if (!tmp.renameTo(f)) throw new IOException("rename failed");
            return true;
        } catch (IOException e) {
            Log.e(TAG, "Could not write " + f.getName(), e);
            if (!tmp.delete()) Log.w(TAG, "Could not remove " + tmp.getName());
            return false;
        }
    }

    static boolean isSealed(byte[] bytes) {
        return bytes.length >= MAGIC.length + IV_BYTES
                && Arrays.equals(Arrays.copyOf(bytes, MAGIC.length), MAGIC);
    }

    static byte[] seal(SecretKey key, byte[] plain) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.ENCRYPT_MODE, key); // the Keystore picks a fresh random IV
        byte[] iv = c.getIV();
        if (iv == null || iv.length != IV_BYTES) throw new GeneralSecurityException("unexpected IV");
        byte[] body = c.doFinal(plain);
        byte[] out = new byte[MAGIC.length + IV_BYTES + body.length];
        System.arraycopy(MAGIC, 0, out, 0, MAGIC.length);
        System.arraycopy(iv, 0, out, MAGIC.length, IV_BYTES);
        System.arraycopy(body, 0, out, MAGIC.length + IV_BYTES, body.length);
        return out;
    }

    static byte[] open(SecretKey key, byte[] sealed) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance(TRANSFORMATION);
        c.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG_BITS, sealed, MAGIC.length, IV_BYTES));
        int start = MAGIC.length + IV_BYTES;
        return c.doFinal(sealed, start, sealed.length - start);
    }

    /**
     * The app's key, made on first use. It lives in the TEE rather than
     * StrongBox: StrongBox takes a noticeable time for every operation, and
     * the keyboard reads these files while you type.
     */
    private static SecretKey keystoreKey() throws GeneralSecurityException, IOException {
        if (cachedKey != null) return cachedKey;
        cachedKey = loadOrMakeKey();
        return cachedKey;
    }

    private static SecretKey cachedKey;

    private static SecretKey loadOrMakeKey() throws GeneralSecurityException, IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        Key existing = ks.getKey(ALIAS, null);
        if (existing instanceof SecretKey) return (SecretKey) existing;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
