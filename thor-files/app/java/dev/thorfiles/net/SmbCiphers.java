package dev.thorfiles.net;

import com.hierynomus.security.AEADBlockCipher;
import com.hierynomus.security.Cipher.CryptMode;
import com.hierynomus.security.Mac;
import com.hierynomus.security.SecurityException;
import com.hierynomus.security.jce.JceSecurityProvider;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The ciphers of SMB. Everything runs on the system's own AES, which uses the processor's. Android has no CCM and desktop
 * Java no CMAC, so both are put together from it here.
 */
final class SmbCiphers extends JceSecurityProvider {
    private static final int BLOCK = 16;

    @Override
    public Mac getMac(String name) throws SecurityException {
        return name.equals("AesCmac") ? new Cmac() : super.getMac(name);
    }

    @Override
    public AEADBlockCipher getAEADBlockCipher(String name) throws SecurityException {
        return name.equals("AES/CCM/NoPadding") ? new Ccm() : super.getAEADBlockCipher(name);
    }

    private static Cipher cipher(String name, byte[] key, byte[] start) throws SecurityException {
        try {
            Cipher c = Cipher.getInstance(name);
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(start));
            return c;
        } catch (GeneralSecurityException e) {
            throw new SecurityException(e);
        }
    }

    /** What CMAC and CCM have in common: the last block of the text in CBC mode. */
    private static final class Chain {
        private final Cipher cbc;
        private final byte[] text = new byte[16 << 10];
        private final byte[] sealed = new byte[text.length + BLOCK];
        private int filled;

        Chain(byte[] key) throws SecurityException {
            cbc = cipher("AES/CBC/NoPadding", key, new byte[BLOCK]);
        }

        void add(byte b) {
            if (filled == text.length) turn();
            text[filled++] = b;
        }

        Chain add(byte[] b, int from, int length) {
            while (length > 0) {
                if (filled == text.length) turn();
                int n = Math.min(length, text.length - filled);
                System.arraycopy(b, from, text, filled, n);
                filled += n;
                from += n;
                length -= n;
            }
            return this;
        }

        private void turn() {
            try {
                cbc.update(text, 0, filled, sealed, 0);
                filled = 0;
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }

        /** How much of the last block is there: 1 to 16 bytes, and 0 only if there was no text at all. */
        int rest() {
            return filled == 0 ? 0 : (filled - 1) % BLOCK + 1;
        }

        void pad() {
            while (filled % BLOCK != 0) add((byte) 0);
        }

        void mix(byte[] with) {
            for (int i = 0; i < BLOCK; i++) text[filled - BLOCK + i] ^= with[i];
        }

        byte[] end() {
            try {
                byte[] out = cbc.doFinal(text, 0, filled);
                filled = 0;
                return Arrays.copyOfRange(out, out.length - BLOCK, out.length);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** RFC 4493. */
    private static final class Cmac implements Mac {
        private byte[] key;
        private Chain chain;

        @Override
        public void init(byte[] key) throws SecurityException {
            this.key = key.clone();
            chain = new Chain(key);
        }

        @Override
        public void update(byte b) {
            chain.add(b);
        }

        @Override
        public void update(byte[] b) {
            chain.add(b, 0, b.length);
        }

        @Override
        public void update(byte[] b, int from, int length) {
            chain.add(b, from, length);
        }

        @Override
        public byte[] doFinal() {
            try {
                byte[] one = twice(new Chain(key).add(new byte[BLOCK], 0, BLOCK).end());
                boolean whole = chain.rest() == BLOCK;
                if (!whole) {
                    chain.add((byte) 0x80);
                    chain.pad();
                }
                chain.mix(whole ? one : twice(one));
                byte[] mac = chain.end();
                chain = new Chain(key);
                return mac;
            } catch (SecurityException e) {
                throw new IllegalStateException(e);
            }
        }

        private static byte[] twice(byte[] b) {
            byte[] out = new byte[BLOCK];
            for (int i = 0; i < BLOCK; i++) out[i] = (byte) (b[i] << 1 | (i + 1 < BLOCK ? (b[i + 1] & 0x80) >> 7 : 0));
            if ((b[0] & 0x80) != 0) out[BLOCK - 1] ^= (byte) 0x87;
            return out;
        }

        @Override
        public void reset() {
            try {
                chain = new Chain(key);
            } catch (SecurityException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** RFC 3610, with a seal of 16 bytes as SMB 3.0 has it. */
    private static final class Ccm implements AEADBlockCipher {
        private boolean sealing;
        private byte[] key;
        private byte[] nonce;
        private byte[] known = {};
        private byte[] text = {};

        @Override
        public void init(CryptMode mode, byte[] key, GCMParameterSpec with) {
            sealing = mode == CryptMode.ENCRYPT;
            this.key = key;
            nonce = with.getIV();
            reset();
        }

        @Override
        public void updateAAD(byte[] b, int from, int length) {
            known = with(known, b, from, length);
        }

        /** The whole text has to be there before the first byte of the answer is safe to use. */
        @Override
        public byte[] update(byte[] b, int from, int length) {
            text = with(text, b, from, length);
            return null;
        }

        @Override
        public byte[] doFinal(byte[] b, int from, int length) throws SecurityException {
            byte[] in = with(text, b, from, length);
            text = new byte[0];
            try {
                byte[] counter = new byte[BLOCK];
                counter[0] = (byte) (14 - nonce.length);
                System.arraycopy(nonce, 0, counter, 1, nonce.length);
                Cipher ctr = cipher("AES/CTR/NoPadding", key, counter);
                if (sealing) {
                    byte[] out = new byte[in.length + BLOCK];
                    byte[] seal = ctr.update(seal(in, in.length));
                    ctr.doFinal(in, 0, in.length, out, 0);
                    System.arraycopy(seal, 0, out, in.length, BLOCK);
                    return out;
                }
                int n = in.length - BLOCK;
                if (n < 0) throw new SecurityException("too short");
                byte[] seal = ctr.update(in, n, BLOCK);
                byte[] out = ctr.doFinal(in, 0, n);
                int wrong = 0;
                byte[] right = seal(out, n);
                for (int i = 0; i < BLOCK; i++) wrong |= right[i] ^ seal[i];
                if (wrong != 0) throw new SecurityException("The seal is wrong.");
                return out;
            } catch (GeneralSecurityException e) {
                throw new SecurityException(e);
            }
        }

        private byte[] seal(byte[] plain, int length) throws SecurityException {
            Chain chain = new Chain(key);
            chain.add((byte) ((known.length > 0 ? 0x40 : 0) | (BLOCK - 2) / 2 << 3 | 14 - nonce.length));
            chain.add(nonce, 0, nonce.length);
            for (int i = 14 - nonce.length; i >= 0; i--) chain.add((byte) (i > 3 ? 0 : length >> 8 * i));
            if (known.length > 0) {
                chain.add((byte) (known.length >> 8));
                chain.add((byte) known.length);
                chain.add(known, 0, known.length);
                chain.pad();
            }
            chain.add(plain, 0, length);
            chain.pad();
            return chain.end();
        }

        private static byte[] with(byte[] have, byte[] b, int from, int length) {
            byte[] all = Arrays.copyOf(have, have.length + length);
            System.arraycopy(b, from, all, have.length, length);
            return all;
        }

        @Override
        public void reset() {
            known = new byte[0];
            text = new byte[0];
        }
    }
}
