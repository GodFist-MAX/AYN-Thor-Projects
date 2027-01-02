package dev.thorfiles.edit;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * A file's bytes, encrypted in a file of the app, block by block with AES-GCM. So a large text can be open without
 * filling the memory, and a text from the vault never lies readable on the device. Each file has a key of its own, and
 * no block is written twice, so a block's number is a safe nonce.
 */
final class Sealed implements Bytes {
    static final int BLOCK = 1 << 16, TAG = 16;
    private static final int KEPT = 24;

    private final FileChannel file;
    private final SecretKey key;
    private final Cipher in, out;
    private volatile long size;
    /** The block that is being filled. */
    private byte[] filling = new byte[BLOCK];
    private int filled;
    private boolean closed;
    private final long[] numbers = new long[KEPT];
    private final byte[][] blocks = new byte[KEPT][];
    private final long[] used = new long[KEPT];
    private long clock;
    private final byte[] raw = new byte[BLOCK + TAG];

    private Sealed(FileChannel file, SecretKey key, long size) throws IOException {
        this.file = file;
        this.key = key;
        this.size = size;
        try {
            in = Cipher.getInstance("AES/GCM/NoPadding");
            out = Cipher.getInstance("AES/GCM/NoPadding");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    static Sealed create(File f, SecretKey key) throws IOException {
        return new Sealed(FileChannel.open(f.toPath(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.READ, StandardOpenOption.WRITE), key, 0);
    }

    /** Opens a finished file again. */
    static Sealed open(File f, SecretKey key, long size) throws IOException {
        Sealed s = new Sealed(FileChannel.open(f.toPath(), StandardOpenOption.READ), key, size);
        s.filling = null;
        long blocks = (size + BLOCK - 1) / BLOCK;
        if (s.file.size() != size + blocks * TAG) {
            s.close();
            throw new IOException("the copy has the wrong size");
        }
        return s;
    }

    synchronized void add(byte[] b, int off, int len) throws IOException {
        while (len > 0) {
            int n = Math.min(len, BLOCK - filled);
            System.arraycopy(b, off, filling, filled, n);
            filled += n;
            off += n;
            len -= n;
            size += n;
            if (filled == BLOCK) write();
        }
    }

    /** Writes what is left, down to the storage. */
    synchronized void finish() throws IOException {
        if (filled > 0) write();
        filling = null;
        file.force(true);
    }

    private void write() throws IOException {
        long number = (size - 1) / BLOCK;
        try {
            out.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG * 8, nonce(number)));
            byte[] sealed = out.doFinal(filling, 0, filled);
            ByteBuffer b = ByteBuffer.wrap(sealed);
            long at = number * (BLOCK + TAG);
            while (b.hasRemaining()) at += file.write(b, at);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        filled = 0;
    }

    private static byte[] nonce(long number) {
        return ByteBuffer.allocate(12).putInt(1).putLong(number).array();
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public synchronized void read(long at, byte[] into, int off, int len) throws IOException {
        if (at < 0 || len < 0 || at + len > size) throw new IndexOutOfBoundsException(at + " + " + len + " of " + size);
        while (len > 0) {
            long number = at / BLOCK;
            int from = (int) (at % BLOCK);
            byte[] block = number * BLOCK >= size - filled && filling != null ? filling : block(number);
            int n = Math.min(len, BLOCK - from);
            System.arraycopy(block, from, into, off, n);
            at += n;
            off += n;
            len -= n;
        }
    }

    private byte[] block(long number) throws IOException {
        int oldest = 0;
        for (int i = 0; i < KEPT; i++) {
            if (blocks[i] != null && numbers[i] == number) {
                used[i] = ++clock;
                return blocks[i];
            }
            if (blocks[i] == null || blocks[oldest] != null && used[i] < used[oldest]) oldest = i;
        }
        int n = (int) Math.min(BLOCK, size - number * BLOCK) + TAG;
        ByteBuffer b = ByteBuffer.wrap(raw, 0, n);
        long at = number * (BLOCK + TAG);
        while (b.hasRemaining()) {
            int k = file.read(b, at + b.position());
            if (k < 0) throw new IOException("the copy ends too early");
        }
        try {
            in.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG * 8, nonce(number)));
            byte[] plain = blocks[oldest] != null ? blocks[oldest] : new byte[BLOCK];
            blocks[oldest] = null;
            // Some providers want room for the tag as well.
            byte[] whole = in.doFinal(raw, 0, n);
            System.arraycopy(whole, 0, plain, 0, whole.length);
            blocks[oldest] = plain;
            numbers[oldest] = number;
            used[oldest] = ++clock;
            return plain;
        } catch (GeneralSecurityException e) {
            throw new IOException("the copy is damaged", e);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        Arrays.fill(blocks, null);
        file.close();
    }
}
