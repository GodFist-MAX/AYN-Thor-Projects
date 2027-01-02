package dev.thorfiles.cloud;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/** A checksum that a service keeps of a file. Each of them has its own kind. */
final class Sum {
    static final String MD5 = "MD5", SHA1 = "SHA-1";
    /** Dropbox: the SHA-256 of the SHA-256s of all blocks of 4 MB. */
    static final String BLOCKS = "blocks";
    /** OneDrive's own, see Microsoft's page "QuickXorHash algorithm". */
    static final String QUICK_XOR = "quickXor";

    final String kind, digits;

    private Sum(String kind, String digits) {
        this.kind = kind;
        this.digits = digits.toLowerCase(Locale.ROOT);
    }

    /** Null if the service doesn't name one. */
    static Sum of(String kind, String digits) {
        return digits.isEmpty() ? null : new Sum(kind, digits);
    }

    static Sum ofBase64(String kind, String text) {
        try {
            return of(kind, hex(Base64.getDecoder().decode(text)));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static MessageDigest digest(String kind) {
        if (kind.equals(BLOCKS)) return new Blocks();
        if (kind.equals(QUICK_XOR)) return new QuickXor();
        try {
            return MessageDigest.getInstance(kind);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Whether the bytes that went into the digest are the ones of this checksum. Resets the digest. */
    boolean fits(MessageDigest read) {
        return digits.equals(hex(read.digest()));
    }

    static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) b.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return b.toString();
    }

    private static final class Blocks extends MessageDigest {
        private static final int SIZE = 4 << 20;

        private final MessageDigest block = Sum.digest("SHA-256"), all = Sum.digest("SHA-256");
        private int filled;

        Blocks() {
            super(BLOCKS);
        }

        @Override
        protected void engineUpdate(byte b) {
            engineUpdate(new byte[] {b}, 0, 1);
        }

        @Override
        protected void engineUpdate(byte[] b, int off, int len) {
            while (len > 0) {
                int n = Math.min(len, SIZE - filled);
                block.update(b, off, n);
                filled += n;
                off += n;
                len -= n;
                if (filled == SIZE) endBlock();
            }
        }

        private void endBlock() {
            all.update(block.digest());
            filled = 0;
        }

        @Override
        protected byte[] engineDigest() {
            if (filled > 0) endBlock();
            return all.digest();
        }

        @Override
        protected void engineReset() {
            block.reset();
            all.reset();
            filled = 0;
        }
    }

    /** Each byte goes into 160 bits by XOR, 11 bits further on than the one before. After 160 bytes that starts again. */
    private static final class QuickXor extends MessageDigest {
        private static final int BITS = 160, STEP = 11;

        private final byte[] sums = new byte[BITS];
        private long length;

        QuickXor() {
            super(QUICK_XOR);
        }

        @Override
        protected void engineUpdate(byte b) {
            sums[(int) (length++ % BITS)] ^= b;
        }

        @Override
        protected void engineUpdate(byte[] b, int off, int len) {
            int at = (int) (length % BITS);
            length += len;
            for (int i = off, end = off + len; i < end; i++) {
                sums[at] ^= b[i];
                if (++at == BITS) at = 0;
            }
        }

        @Override
        protected byte[] engineDigest() {
            byte[] out = new byte[BITS / 8];
            for (int i = 0; i < BITS; i++) {
                int bit = i * STEP % BITS, x = (sums[i] & 255) << bit % 8;
                out[bit / 8] ^= (byte) x;
                out[(bit / 8 + 1) % out.length] ^= (byte) (x >> 8);
            }
            for (int i = 0; i < 8; i++) out[out.length - 8 + i] ^= (byte) (length >> 8 * i);
            engineReset();
            return out;
        }

        @Override
        protected void engineReset() {
            Arrays.fill(sums, (byte) 0);
            length = 0;
        }
    }
}
