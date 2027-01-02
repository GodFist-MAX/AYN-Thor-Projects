package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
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
                        count(counters, blocks, (from >> 4) + 1);
                        turned(cipher, counters, blocks * 16);
                        for (int i = 0; i < len; i++) b[i] ^= counters[i];
                    }
                };
            }
        };
    }

    /** A file on its way into a .zip, with a key of its own. What is encrypted goes on from one piece to the next. */
    static final class Out {
        private static final SecureRandom RANDOM = new SecureRandom();

        private final byte[] head = new byte[18], counters = new byte[CHUNK];
        private final Cipher cipher;
        private final Mac mac;
        private long block = 1;
        private int used = CHUNK;

        Out(byte[] password) throws IOException {
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            byte[] keys = Sha1.keys(password, salt, 1000, 66);
            System.arraycopy(salt, 0, head, 0, 16);
            System.arraycopy(keys, 64, head, 16, 2);
            cipher = cipher("AES/ECB/NoPadding", Arrays.copyOf(keys, 32), null);
            mac = mac(Arrays.copyOfRange(keys, 32, 64));
            Arrays.fill(keys, (byte) 0);
        }

        /** What stands in front of the file: the salt, and two bytes that tell a wrong password. */
        byte[] head() {
            return head;
        }

        void turn(byte[] b, int off, int len) throws IOException {
            for (int i = off, end = off + len; i < end; ) {
                if (used == CHUNK) {
                    count(counters, CHUNK / 16, block);
                    block += CHUNK / 16;
                    turned(cipher, counters, CHUNK);
                    used = 0;
                }
                int n = Math.min(end - i, CHUNK - used);
                for (int k = 0; k < n; k++) b[i + k] ^= counters[used + k];
                used += n;
                i += n;
            }
            mac.update(b, off, len);
        }

        /** What stands behind it. */
        byte[] sum() {
            return Arrays.copyOf(mac.doFinal(), 10);
        }
    }

    private static void count(byte[] to, int blocks, long first) {
        for (int i = 0; i < blocks; i++, first++) {
            for (int k = 0; k < 8; k++) to[i * 16 + k] = (byte) (first >>> 8 * k);
            for (int k = 8; k < 16; k++) to[i * 16 + k] = 0;
        }
    }

    private static void turned(Cipher c, byte[] b, int len) throws IOException {
        try {
            c.update(b, 0, len, b, 0);
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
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
                        turned(cipher, b, len);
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
