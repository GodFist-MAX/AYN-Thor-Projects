package dev.thorfiles.archive;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** What a typed password can be in bytes. Nothing in a .zip says which encoding its maker had. */
final class Passwords {
    private static final String[] KINDS = {"UTF-8", "windows-1252", "IBM850", "IBM437", "Shift_JIS", "GB18030", "Big5", "EUC-KR", "IBM866", "windows-1251"};

    private Passwords() {
    }

    /** All different ones, the most likely first. For a password in plain letters that is a single one. */
    static List<byte[]> bytes(char[] password) {
        List<byte[]> all = new ArrayList<>();
        for (String kind : KINDS) {
            if (!Charset.isSupported(kind)) continue;
            byte[] b;
            try {
                ByteBuffer out = Charset.forName(kind).newEncoder().encode(CharBuffer.wrap(password));
                b = Arrays.copyOfRange(out.array(), out.arrayOffset() + out.position(), out.arrayOffset() + out.limit());
                wipe(out.array());
            } catch (CharacterCodingException e) {
                continue;
            }
            boolean there = false;
            for (byte[] other : all) there |= Arrays.equals(other, b);
            if (!there) all.add(b);
        }
        return all;
    }

    /** As a .7z takes it: two bytes for each letter. */
    static byte[] wide(char[] password) {
        byte[] b = new byte[password.length * 2];
        for (int i = 0; i < password.length; i++) {
            b[i * 2] = (byte) password[i];
            b[i * 2 + 1] = (byte) (password[i] >>> 8);
        }
        return b;
    }

    /** The key of a .7z. The password is stirred half a million times, so that trying out many takes long. */
    static byte[] stir(byte[] salt, int rounds, byte[] password) throws IOException {
        byte[] one = new byte[salt.length + password.length + 8];
        System.arraycopy(salt, 0, one, 0, salt.length);
        System.arraycopy(password, 0, one, salt.length, password.length);
        try {
            if (rounds == 63) return Arrays.copyOf(Arrays.copyOf(one, one.length - 8), 32);
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            // Many small pieces at once: each call from Java into the cipher library costs as much as the work itself.
            int many = Math.max(1, (64 << 10) / one.length);
            byte[] all = new byte[many * one.length];
            for (int i = 0; i < many; i++) System.arraycopy(one, 0, all, i * one.length, one.length);
            long n = 0, end = 1L << rounds;
            while (n < end) {
                int k = (int) Math.min(many, end - n);
                for (int i = 0; i < k; i++, n++) {
                    int at = (i + 1) * one.length - 8;
                    for (int j = 0; j < 8; j++) all[at + j] = (byte) (n >>> 8 * j);
                }
                d.update(all, 0, k * one.length);
            }
            wipe(all);
            return d.digest();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        } finally {
            wipe(one);
        }
    }

    static void wipe(byte[] b) {
        Arrays.fill(b, (byte) 0);
    }
}
