package dev.crossbeat.core;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Small encrypted files. The key is made in the Android Keystore and never leaves it, so a copy of the files is
 * worth nothing on another device. Something that can't be decrypted counts as not there.
 */
final class SecretStore {
    private static final int VERSION = 1, IV_BYTES = 12, TAG_BITS = 128, MAX_BYTES = 1 << 16;

    /** Where the key is. */
    interface Keys {
        /** The key, or null when there is none and none should be made. */
        SecretKey get(boolean create) throws GeneralSecurityException, IOException;

        void delete() throws GeneralSecurityException, IOException;
    }

    /** A key in the Android Keystore, in the phone's secure hardware where it has some. */
    static final class AndroidKeystore implements Keys {
        private static final String STORE = "AndroidKeyStore", NAME = "dev.crossbeat.core.secrets";

        @Override
        public SecretKey get(boolean create) throws GeneralSecurityException, IOException {
            // One at a time: a second new key would replace the first, and what's encrypted with that one would be lost.
            synchronized (AndroidKeystore.class) {
                Key key = store().getKey(NAME, null);
                if (key != null || !create) return (SecretKey) key;
                KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
                generator.init(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build());
                return generator.generateKey();
            }
        }

        @Override
        public void delete() throws GeneralSecurityException, IOException {
            synchronized (AndroidKeystore.class) {
                store().deleteEntry(NAME);
            }
        }

        private static KeyStore store() throws GeneralSecurityException, IOException {
            KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            return store;
        }
    }

    private final File dir;
    private final Keys keys;

    /** @param dir outside of backups: there the files would only be useless */
    SecretStore(File dir, Keys keys) {
        this.dir = dir;
        this.keys = keys;
    }

    /** What was saved under this name, or null. */
    synchronized JSONObject read(String name) {
        try {
            byte[] data = Disk.read(file(name), MAX_BYTES);
            SecretKey key = data == null || data.length <= 1 + IV_BYTES || data[0] != VERSION ? null : keys.get(false);
            if (key == null) return null;
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, data, 1, IV_BYTES));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(data, 1 + IV_BYTES, data.length - 1 - IV_BYTES);
            String text = new String(plain, StandardCharsets.UTF_8);
            Arrays.fill(plain, (byte) 0);
            return Json.parse(text);
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Whether something was saved under this name. When {@link #read} gives null all the same, the Keystore may only
     * be busy, so that's nothing to remember.
     */
    boolean has(String name) {
        return file(name).exists();
    }

    synchronized void write(String name, JSONObject value) throws MusicException {
        byte[] plain = value.toString().getBytes(StandardCharsets.UTF_8);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // The Keystore picks a new IV each time and refuses one from here.
            cipher.init(Cipher.ENCRYPT_MODE, keys.get(true));
            cipher.updateAAD(name.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV(), secret = cipher.doFinal(plain);
            if (iv.length != IV_BYTES) throw new GeneralSecurityException("IV");
            Disk.write(file(name), out -> {
                out.write(VERSION);
                out.write(iv);
                out.write(secret);
            });
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            // Without the cause: nobody should have to wonder what a crash report says about secrets.
            throw new MusicException(MusicException.STORAGE, "The settings couldn't be encrypted and saved on this device.");
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    synchronized void delete(String name) throws MusicException {
        try {
            Disk.delete(file(name));
        } catch (IOException e) {
            throw new MusicException(MusicException.STORAGE, "The saved settings couldn't be deleted.", e);
        }
    }

    /** Deletes the key as well, once nothing is saved any more. The next write makes a new one. */
    synchronized void deleteKey() {
        try {
            keys.delete();
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            // Then it stays, and there's nothing that it could decrypt.
        }
    }

    private File file(String name) {
        return new File(dir, name + ".enc");
    }
}
