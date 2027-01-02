package dev.thorfiles.cloud;

import dev.thorfiles.fs.FileSink;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Keeps a file whose size nobody knows until all of it is here, for a service that wants to hear the size first. A big
 * one goes to this device's storage in the meantime, encrypted with a key that is only in memory.
 */
final class Spool extends FileSink {
    interface Target {
        FileSink open(long size) throws IOException;
    }

    private static final int IN_MEMORY = 8 << 20;

    private final File folder;
    private final Target target;
    private final byte[] key = new byte[32];
    private ByteArrayOutputStream memory = new ByteArrayOutputStream();
    private File file;
    private OutputStream out;
    private long size, modified = -1;
    private FileSink made;

    Spool(File folder, Target target) {
        this.folder = folder;
        this.target = target;
    }

    /** What an earlier run of the app has left behind. Its key is gone, so it is of no use to anyone. */
    static void clear(File folder) {
        File[] old = folder.listFiles();
        if (old != null) for (File f : old) f.delete();
    }

    /** The key is used for one file only, so the counter may start at zero. */
    private Cipher cipher(int mode) throws IOException {
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(new byte[16]));
            return c;
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    @Override
    public void setTime(long time) {
        modified = time;
    }

    @Override
    public boolean checked() {
        return made != null && made.checked();
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (memory == null && out == null) throw new IOException("closed");
        if (out == null && memory.size() + len > IN_MEMORY) {
            new SecureRandom().nextBytes(key);
            folder.mkdirs();
            file = File.createTempFile("upload", null, folder);
            out = new CipherOutputStream(new FileOutputStream(file), cipher(Cipher.ENCRYPT_MODE));
            memory.writeTo(out);
            memory = null;
        }
        (out == null ? memory : out).write(b, off, len);
        size += len;
    }

    @Override
    public void commit() throws IOException {
        if (memory == null && out == null) throw new IOException("closed");
        try (FileSink to = target.open(size)) {
            if (modified >= 0) to.setTime(modified);
            if (out == null) {
                memory.writeTo(to);
            } else {
                out.close();
                try (InputStream in = new CipherInputStream(new FileInputStream(file), cipher(Cipher.DECRYPT_MODE))) {
                    byte[] b = new byte[64 << 10];
                    for (int n; (n = in.read(b)) >= 0; ) to.write(b, 0, n);
                }
            }
            to.commit();
            made = to;
        }
        close();
    }

    @Override
    public void close() throws IOException {
        memory = null;
        OutputStream o = out;
        out = null;
        try {
            if (o != null) o.close();
        } finally {
            if (file != null) file.delete();
        }
    }
}
