package dev.thorfiles.archive;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.CRC32;

/** A checksum over bytes that come in pieces. */
abstract class Sum {
    abstract void add(byte[] b, int off, int len);

    /** The sum in the order in which .xz stores it. */
    abstract byte[] value();

    static Sum crc32() {
        CRC32 c = new CRC32();
        return new Sum() {
            @Override
            void add(byte[] b, int off, int len) {
                c.update(b, off, len);
            }

            @Override
            byte[] value() {
                return little(c.getValue(), 4);
            }
        };
    }

    static Sum sha256() {
        MessageDigest d;
        try {
            d = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        return new Sum() {
            @Override
            void add(byte[] b, int off, int len) {
                d.update(b, off, len);
            }

            @Override
            byte[] value() {
                return d.digest();
            }
        };
    }

    static Sum crc64() {
        return new Crc64();
    }

    private static byte[] little(long v, int n) {
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) b[i] = (byte) (v >>> 8 * i);
        return b;
    }

    /** The CRC-64 of .xz, four bytes at a time. */
    private static final class Crc64 extends Sum {
        private static final long[][] T = new long[4][256];

        static {
            for (int i = 0; i < 256; i++) {
                long c = i;
                for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >>> 1 ^ 0xC96C5795D7870F42L : c >>> 1;
                T[0][i] = c;
            }
            for (int t = 1; t < 4; t++) for (int i = 0; i < 256; i++) T[t][i] = T[t - 1][i] >>> 8 ^ T[0][(int) T[t - 1][i] & 0xFF];
        }

        private long c = -1;

        @Override
        void add(byte[] b, int off, int len) {
            long c = this.c;
            int end = off + len;
            long[] a0 = T[0], a1 = T[1], a2 = T[2], a3 = T[3];
            for (; off + 4 <= end; off += 4) {
                int x = (int) c ^ (b[off] & 0xFF | (b[off + 1] & 0xFF) << 8 | (b[off + 2] & 0xFF) << 16 | b[off + 3] << 24);
                c = c >>> 32 ^ a3[x & 0xFF] ^ a2[x >>> 8 & 0xFF] ^ a1[x >>> 16 & 0xFF] ^ a0[x >>> 24];
            }
            for (; off < end; off++) c = c >>> 8 ^ a0[((int) c ^ b[off]) & 0xFF];
            this.c = c;
        }

        @Override
        byte[] value() {
            return little(~c, 8);
        }
    }
}
