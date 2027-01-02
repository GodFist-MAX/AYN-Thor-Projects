package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The two ways in which archives use AES. Both can be read from any block on. */
final class Aes {
    private static final int CHUNK = 64 << 10;

    private Aes() {
    }

    /** A file in a .zip: a counter that goes up with each block, and a sum over all packed bytes that only the password's owner can make. */
    static Bytes zip(Bytes packed, byte[] key, byte[] sumKey, byte[] sum) {
        return new Bytes() {
            @Override
            public long size() {
                return packed.size();
            }

            @Override
            public SeekableByteChannel open(Stop stop) throws IOException {
                return new Blocks(packed.open(stop)) {
                    private final Cipher cipher = cipher("AES/ECB/NoPadding", key, null);
                    private final Mac mac = mac(sumKey);
                    private final byte[] counters = new byte[CHUNK];
                    private long summed;

                    @Override
                    void turn(long from, byte[] b, int len) throws IOException {
                        if (from == summed) {
                            mac.update(b, 0, len);
                            summed += len;
                            if (summed == size && !MessageDigest.isEqual(Arrays.copyOf(mac.doFinal(), sum.length), sum)) {
                                throw Fail.damaged("This file is damaged: its checksum is wrong.");
                            }
                        }
                        int blocks = len + 15 >> 4;
                        long n = (from >> 4) + 1;
                        for (int i = 0; i < blocks; i++, n++) {
                            for (int k = 0; k < 8; k++) counters[i * 16 + k] = (byte) (n >>> 8 * k);
                            for (int k = 8; k < 16; k++) counters[i * 16 + k] = 0;
                        }
                        try {
                            cipher.update(counters, 0, blocks * 16, counters, 0);
                        } catch (GeneralSecurityException e) {
                            throw new IOException(e);
                        }
                        for (int i = 0; i < len; i++) b[i] ^= counters[i];
                    }
                };
            }
        };
    }

    /** A .7z: each block is mixed with the one before it. */
    static Bytes chain(Bytes packed, byte[] key, byte[] start) throws IOException {
        if ((packed.size() & 15) != 0) throw Fail.damaged("This archive is damaged: its encrypted data has a wrong size.");
        return new Bytes() {
            @Override
            public long size() {
                return packed.size();
            }

            @Override
            public SeekableByteChannel open(Stop stop) throws IOException {
                SeekableByteChannel in = packed.open(stop);
                return new Blocks(in) {
                    private Cipher cipher;
                    private long next = -1;

                    @Override
                    void turn(long from, byte[] b, int len) throws IOException {
                        if ((len & 15) != 0) throw Fail.cut();
                        if (from != next) {
                            byte[] before = start;
                            if (from > 0) {
                                before = new byte[16];
                                full(from - 16, before, 16);
                            }
                            cipher = cipher("AES/CBC/NoPadding", key, before);
                        }
                        try {
                            cipher.update(b, 0, len, b, 0);
                        } catch (GeneralSecurityException e) {
                            throw new IOException(e);
                        }
                        next = from + len;
                    }
                };
            }
        };
    }

    static Cipher cipher(String kind, byte[] key, byte[] start) throws IOException {
        try {
            Cipher c = Cipher.getInstance(kind);
            SecretKeySpec k = new SecretKeySpec(key, "AES");
            if (start != null) c.init(Cipher.DECRYPT_MODE, k, new IvParameterSpec(start));
            else c.init(Cipher.ENCRYPT_MODE, k);
            return c;
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    static Mac mac(byte[] key) throws IOException {
        try {
            Mac m = Mac.getInstance("HmacSHA1");
            m.init(new SecretKeySpec(key, "HmacSHA1"));
            return m;
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Reads whole blocks, in pieces that are large enough for the cipher to be fast. */
    private abstract static class Blocks extends ReadChannel {
        private final SeekableByteChannel in;
        final long size;
        private final byte[] buf = new byte[CHUNK];
        /** What the buffer holds: bytes from this place on. */
        private long from;
        private int filled;

        Blocks(SeekableByteChannel in) throws IOException {
            this.in = in;
            size = in.size();
        }

        /** Decrypts len bytes that stand at this place. Only the last piece isn't made of whole blocks. */
        abstract void turn(long from, byte[] b, int len) throws IOException;

        @Override
        public int read(ByteBuffer to) throws IOException {
            check();
            if (!to.hasRemaining()) return 0;
            if (at >= size) return -1;
            if (at < from || at >= from + filled) {
                long start = at & ~15L;
                int len = (int) Math.min(CHUNK, size - start);
                filled = 0;
                full(start, buf, len);
                turn(start, buf, len);
                from = start;
                filled = len;
            }
            int at = (int) (this.at - from), n = Math.min(to.remaining(), filled - at);
            to.put(buf, at, n);
            this.at += n;
            return n;
        }

        final void full(long from, byte[] b, int len) throws IOException {
            if (in.position() != from) in.position(from);
            ByteBuffer to = ByteBuffer.wrap(b, 0, len);
            while (to.hasRemaining()) if (in.read(to) < 0) throw Fail.cut();
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        void closed() throws IOException {
            Arrays.fill(buf, (byte) 0);
            in.close();
        }
    }
}
