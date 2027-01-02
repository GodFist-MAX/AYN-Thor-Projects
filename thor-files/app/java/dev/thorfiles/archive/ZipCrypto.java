package dev.thorfiles.archive;

import java.io.IOException;

/**
 * The old encryption of .zip files. It keeps nobody out who means it, but many archives have it. Each byte changes its
 * state, so the state is what a mark holds.
 */
final class ZipCrypto extends Decoder {
    static final int HEAD = 12;
    private static final int[] CRC = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >>> 1 ^ 0xEDB88320 : c >>> 1;
            CRC[i] = c;
        }
    }

    private final Feed in;
    private int a, b, c;
    private long at;

    /** Starts at the twelve bytes in front of the data. */
    ZipCrypto(Feed in, int[] keys) throws IOException {
        this.in = in;
        a = keys[0];
        b = keys[1];
        c = keys[2];
        byte[] head = new byte[HEAD];
        in.full(head, 0, HEAD);
        turn(head, 0, HEAD);
    }

    ZipCrypto(Feed in, Mark m) throws IOException {
        this.in = in;
        in.seek(HEAD + m.at);
        at = m.at;
        a = m.a;
        b = m.b;
        c = m.c;
    }

    static final class Mark extends Decoder.Mark {
        final int a, b, c;

        Mark(long at, int a, int b, int c) {
            super(at);
            this.a = a;
            this.b = b;
            this.c = c;
        }

        @Override
        int cost() {
            return 40;
        }
    }

    static int[] keys(byte[] password) {
        int a = 0x12345678, b = 0x23456789, c = 0x34567890;
        for (byte p : password) {
            a = CRC[(a ^ p) & 0xFF] ^ a >>> 8;
            b = (b + (a & 0xFF)) * 134775813 + 1;
            c = CRC[(c ^ b >>> 24) & 0xFF] ^ c >>> 8;
        }
        return new int[] {a, b, c};
    }

    /** The last of the twelve bytes, which has to match one that the archive says in the clear. */
    static int check(byte[] head, int[] keys) {
        int a = keys[0], b = keys[1], c = keys[2], p = 0;
        for (int i = 0; i < HEAD; i++) {
            int k = c | 2;
            p = (head[i] ^ k * (k ^ 1) >>> 8) & 0xFF;
            a = CRC[(a ^ p) & 0xFF] ^ a >>> 8;
            b = (b + (a & 0xFF)) * 134775813 + 1;
            c = CRC[(c ^ b >>> 24) & 0xFF] ^ c >>> 8;
        }
        return p;
    }

    private void turn(byte[] d, int off, int len) {
        int a = this.a, b = this.b, c = this.c;
        int[] crc = CRC;
        for (int end = off + len; off < end; off++) {
            int k = (c | 2) & 0xFFFF, p = (d[off] ^ k * (k ^ 1) >>> 8) & 0xFF;
            d[off] = (byte) p;
            a = crc[(a ^ p) & 0xFF] ^ a >>> 8;
            b = (b + (a & 0xFF)) * 134775813 + 1;
            c = crc[(c ^ b >>> 24) & 0xFF] ^ c >>> 8;
        }
        this.a = a;
        this.b = b;
        this.c = c;
    }

    @Override
    int read(byte[] to, int off, int len) throws IOException {
        int n = in.read(to, off, len);
        if (n <= 0) return n;
        turn(to, off, n);
        at += n;
        return n;
    }

    @Override
    long at() {
        return at;
    }

    @Override
    Mark mark() {
        return new Mark(at, a, b, c);
    }
}
