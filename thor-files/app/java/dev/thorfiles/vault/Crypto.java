package dev.thorfiles.vault;

import com.google.crypto.tink.subtle.Hkdf;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** The ready-made building blocks that VAULT.md lists, with the vault's sizes. Nothing here is cryptography of our own. */
final class Crypto {
    static final int KEY = 32, NONCE = 12, TAG = 16;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz234567";

    private Crypto() {
    }

    static byte[] random(int bytes) {
        byte[] b = new byte[bytes];
        RANDOM.nextBytes(b);
        return b;
    }

    /** HKDF with SHA-256, RFC 5869. */
    static byte[] derive(byte[] key, byte[] salt, String info, int bytes) {
        try {
            return Hkdf.computeHkdf("HmacSha256", key, salt, info.getBytes(StandardCharsets.US_ASCII), bytes);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] hmac(byte[] key, byte[]... parts) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            for (byte[] p : parts) mac.update(p);
            return mac.doFinal();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** AES-256-GCM: the ciphertext and its tag. A nonce must never be used twice with one key. */
    static byte[] seal(byte[] key, byte[] nonce, byte[] known, byte[] plain) {
        try {
            return cipher(Cipher.ENCRYPT_MODE, key, nonce, known).doFinal(plain);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Null if the key is another one, or if a single bit of it all was changed. */
    static byte[] unseal(byte[] key, byte[] nonce, byte[] known, byte[] from, int at, int length) {
        try {
            return cipher(Cipher.DECRYPT_MODE, key, nonce, known).doFinal(from, at, length);
        } catch (AEADBadTagException e) {
            return null;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Cipher cipher(int mode, byte[] key, byte[] nonce, byte[] known) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(8 * TAG, nonce));
        c.updateAAD(known);
        return c;
    }

    /** Small letters and digits only, because some storage doesn't tell "A" from "a". */
    static String base32(byte[] b, int length) {
        StringBuilder s = new StringBuilder((length * 8 + 4) / 5);
        int buffer = 0, bits = 0;
        for (int i = 0; i < length; i++) {
            buffer = (buffer << 8) | (b[i] & 0xff);
            bits += 8;
            while (bits >= 5) {
                bits -= 5;
                s.append(LETTERS.charAt((buffer >> bits) & 31));
            }
        }
        if (bits > 0) s.append(LETTERS.charAt((buffer << (5 - bits)) & 31));
        return s.toString();
    }

    /** Null if this isn't the name that {@link #base32} gives to that many bytes. */
    static byte[] fromBase32(String s, int length) {
        if (s.length() != (length * 8 + 4) / 5) return null;
        byte[] b = new byte[length];
        int buffer = 0, bits = 0, n = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = LETTERS.indexOf(s.charAt(i));
            if (v < 0) return null;
            buffer = (buffer << 5) | v;
            bits += 5;
            if (bits >= 8) {
                bits -= 8;
                b[n++] = (byte) (buffer >> bits);
            }
        }
        return base32(b, length).equals(s) ? b : null;
    }

    static void wipe(byte[] b) {
        if (b != null) Arrays.fill(b, (byte) 0);
    }
}
