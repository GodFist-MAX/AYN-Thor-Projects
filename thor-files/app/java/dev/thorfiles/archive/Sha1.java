package dev.thorfiles.archive;

import java.util.Arrays;

/**
 * The slow way from a password to the keys of a .zip with AES, which every file in it goes again with a salt of its
 * own. It takes 8,000 rounds of SHA-1, and calling Android's own code for each of them costs more than the rounds.
 */
final class Sha1 {
    private static final int[] START = {0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0};

    private Sha1() {
    }

    /** PBKDF2 with HMAC-SHA1. */
    static byte[] keys(byte[] password, byte[] salt, int rounds, int length) {
        int[] w = new int[80], inner = START.clone(), outer = START.clone(), u = new int[5], t = new int[5], s = new int[5];
        byte[] key = password.length > 64 ? hash(password) : password, block = new byte[64];
        for (int i = 0; i < 64; i++) block[i] = (byte) ((i < key.length ? key[i] : 0) ^ 0x36);
        load(block, 0, w);
        mix(inner, w);
        for (int i = 0; i < 64; i++) block[i] ^= 0x36 ^ 0x5C;
        load(block, 0, w);
        mix(outer, w);
        byte[] out = new byte[length];
        for (int n = 1, at = 0; at < length; n++) {
            Arrays.fill(block, (byte) 0);
            System.arraycopy(salt, 0, block, 0, salt.length);
            block[salt.length + 3] = (byte) n;
            block[salt.length + 4] = (byte) 0x80;
            int bits = (64 + salt.length + 4) * 8;
            block[62] = (byte) (bits >>> 8);
            block[63] = (byte) bits;
            load(block, 0, w);
            System.arraycopy(inner, 0, s, 0, 5);
            mix(s, w);
            twice(s, outer, u, w);
            System.arraycopy(u, 0, t, 0, 5);
            for (int i = 1; i < rounds; i++) {
                twice(u, inner, s, w);
                twice(s, outer, u, w);
                for (int k = 0; k < 5; k++) t[k] ^= u[k];
            }
            for (int i = 0; i < 20 && at < length; i++) out[at++] = (byte) (t[i >> 2] >>> 24 - (i & 3) * 8);
        }
        Arrays.fill(block, (byte) 0);
        Arrays.fill(inner, 0);
        Arrays.fill(outer, 0);
        return out;
    }

    /** The hash of the 20 bytes in from, going on after a first block that left the state base. */
    private static void twice(int[] from, int[] base, int[] to, int[] w) {
        System.arraycopy(from, 0, w, 0, 5);
        w[5] = 0x80000000;
        Arrays.fill(w, 6, 15, 0);
        w[15] = (64 + 20) * 8;
        System.arraycopy(base, 0, to, 0, 5);
        mix(to, w);
    }

    private static byte[] hash(byte[] b) {
        int[] w = new int[80], s = START.clone();
        byte[] all = Arrays.copyOf(b, (b.length + 8 >> 6) + 1 << 6);
        all[b.length] = (byte) 0x80;
        long bits = b.length * 8L;
        for (int i = 0; i < 8; i++) all[all.length - 1 - i] = (byte) (bits >>> 8 * i);
        for (int at = 0; at < all.length; at += 64) {
            load(all, at, w);
            mix(s, w);
        }
        byte[] out = new byte[20];
        for (int i = 0; i < 20; i++) out[i] = (byte) (s[i >> 2] >>> 24 - (i & 3) * 8);
        return out;
    }

    private static void load(byte[] b, int at, int[] w) {
        for (int i = 0; i < 16; i++, at += 4) w[i] = b[at] << 24 | (b[at + 1] & 0xFF) << 16 | (b[at + 2] & 0xFF) << 8 | b[at + 3] & 0xFF;
    }

    private static void mix(int[] s, int[] w) {
        for (int i = 16; i < 80; i++) {
            int x = w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16];
            w[i] = x << 1 | x >>> 31;
        }
        int a = s[0], b = s[1], c = s[2], d = s[3], e = s[4], t;
        for (int i = 0; i < 20; i++) {
            t = (a << 5 | a >>> 27) + (d ^ b & (c ^ d)) + e + w[i] + 0x5A827999;
            e = d;
            d = c;
            c = b << 30 | b >>> 2;
            b = a;
            a = t;
        }
        for (int i = 20; i < 40; i++) {
            t = (a << 5 | a >>> 27) + (b ^ c ^ d) + e + w[i] + 0x6ED9EBA1;
            e = d;
            d = c;
            c = b << 30 | b >>> 2;
            b = a;
            a = t;
        }
        for (int i = 40; i < 60; i++) {
            t = (a << 5 | a >>> 27) + (b & c | d & (b | c)) + e + w[i] + 0x8F1BBCDC;
            e = d;
            d = c;
            c = b << 30 | b >>> 2;
            b = a;
            a = t;
        }
        for (int i = 60; i < 80; i++) {
            t = (a << 5 | a >>> 27) + (b ^ c ^ d) + e + w[i] + 0xCA62C1D6;
            e = d;
            d = c;
            c = b << 30 | b >>> 2;
            b = a;
            a = t;
        }
        s[0] += a;
        s[1] += b;
        s[2] += c;
        s[3] += d;
        s[4] += e;
    }
}
