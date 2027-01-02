package dev.thorfiles.app;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import dev.thorfiles.fs.NewFile;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.AEADBadTagException;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/**
 * Passwords, tokens and keys, and drafts of texts that aren't saved yet. Everything is encrypted with a key that stays
 * in Android's Keystore, and nothing of it is in a backup. From any thread, also several at once, but not from the main
 * one.
 *
 * <p>A name starts with the part's own, such as "sftp-3f2a/password", and has at most 100 characters. Names are not
 * encrypted, so they say nothing that is secret.
 */
public final class Secrets {
    private static final String KEY = "dev.thorfiles.secrets";
    private static final int MOST = 64 * 1024;
    private static File values, drafts;
    private static SecretKey key;

    private Secrets() {
    }

    static void start(Context c) {
        values = new File(c.getNoBackupFilesDir(), "secrets");
        drafts = new File(c.getNoBackupFilesDir(), "drafts");
        for (File folder : new File[] {values, drafts}) {
            File[] all = folder.listFiles(NewFile::isRest);
            if (all != null) for (File f : all) f.delete();
        }
    }

    /** Returns once it is stored for good, in place of an older one. */
    public static void put(String name, byte[] value) throws IOException {
        if (value.length > MOST) throw new IOException("That is too long to keep.");
        byte[] sealed;
        try {
            sealed = Sealed.seal(key(), name, value);
        } catch (GeneralSecurityException e) {
            throw refused(e);
        }
        NewFile.write(file(values, name), sealed);
    }

    public static void put(String name, String value) throws IOException {
        put(name, value.getBytes(StandardCharsets.UTF_8));
    }

    /** Null if there is none, or if it can't be read any more because Android has lost the key. The user types it again then. */
    public static byte[] get(String name) throws IOException {
        File f = file(values, name);
        if (!f.exists()) return null;
        try {
            return Sealed.open(key(), name, read(f));
        } catch (AEADBadTagException e) {
            return null;
        } catch (GeneralSecurityException e) {
            throw refused(e);
        }
    }

    public static String text(String name) throws IOException {
        byte[] b = get(name);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    public static boolean has(String name) {
        return file(values, name).exists();
    }

    public static void remove(String name) {
        file(values, name).delete();
    }

    /** All whose names start like this, for example when a server is removed. */
    public static void removeAll(String prefix) {
        for (String n : names(values, prefix)) remove(n);
    }

    public static List<String> names(String prefix) {
        return names(values, prefix);
    }

    // Drafts.

    /**
     * Writes a draft of any length. It takes the place of an older one when the stream is closed. If the app ends before
     * that, the older one stays.
     */
    public static OutputStream writeDraft(String name) throws IOException {
        SecretKey main = key();
        NewFile to = new NewFile(file(drafts, name));
        try {
            return new Sealed.Out(main, name, to, to::abort);
        } catch (IOException e) {
            to.abort();
            throw e;
        }
    }

    /** Null if there is none. Throws if it was damaged, at the latest when the damaged piece is read. */
    public static InputStream readDraft(String name) throws IOException {
        File f = file(drafts, name);
        if (!f.exists()) return null;
        InputStream in = new BufferedInputStream(new FileInputStream(f));
        try {
            return new Sealed.In(key(), name, in);
        } catch (IOException e) {
            in.close();
            throw e;
        }
    }

    public static void removeDraft(String name) {
        file(drafts, name).delete();
    }

    public static List<String> drafts(String prefix) {
        return names(drafts, prefix);
    }

    // Files.

    private static File file(File folder, String name) {
        try {
            if (name.isEmpty() || name.length() > 100) throw new IllegalArgumentException("a name of 1 to 100 characters");
            return new File(folder, URLEncoder.encode(name, "UTF-8").replace("*", "%2A").replace(".", "%2E"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> names(File folder, String prefix) {
        List<String> all = new ArrayList<>();
        String[] files = folder.list();
        if (files == null) return all;
        for (String f : files) {
            if (NewFile.isRest(new File(f))) continue;
            try {
                String name = URLDecoder.decode(f, "UTF-8");
                if (name.startsWith(prefix)) all.add(name);
            } catch (IOException | IllegalArgumentException e) {
                // Not one of ours.
            }
        }
        return all;
    }

    private static byte[] read(File f) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        try (InputStream in = new FileInputStream(f)) {
            for (int n; (n = in.read(part)) > 0; ) all.write(part, 0, n);
        }
        return all.toByteArray();
    }

    // The key.

    private static synchronized SecretKey key() throws IOException {
        if (key != null) return key;
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            SecretKey there = (SecretKey) store.getKey(KEY, null);
            if (there == null) {
                KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
                g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256).build());
                there = g.generateKey();
            }
            return key = there;
        } catch (GeneralSecurityException e) {
            throw refused(e);
        }
    }

    private static IOException refused(Exception e) {
        return new IOException("Android's key store doesn't answer. Try it again after a restart of the device.", e);
    }
}
