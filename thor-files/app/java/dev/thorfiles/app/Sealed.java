package dev.thorfiles.app;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The encryption of {@link Secrets}: AES-256-GCM under a main key that never leaves the Keystore. The name belongs to
 * what is authenticated, so one stored value can't take the place of another.
 *
 * <p>A stream gets a key of its own, which the main key encrypts. It goes in pieces of 64 KB. The number of each piece
 * and whether it is the last one are part of its nonce, so pieces can't be swapped, left out or cut off. No byte of a
 * piece is handed out before the whole piece is checked.
 */
final class Sealed {
    private static final int PIECE = 64 * 1024, TAG = 16, NONCE = 12;
    private static final byte VALUE = 1, STREAM = 2;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Sealed() {
    }

    static byte[] seal(SecretKey main, String name, byte[] value) throws GeneralSecurityException {
        return seal(main, VALUE, name, value);
    }

    /** Throws {@link AEADBadTagException} if it was changed or belongs to another name. */
    static byte[] open(SecretKey main, String name, byte[] sealed) throws GeneralSecurityException {
        return open(main, VALUE, name, sealed);
    }

    private static byte[] seal(SecretKey main, byte kind, String name, byte[] value) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        // The Keystore makes the nonce itself and doesn't take one from outside.
        c.init(Cipher.ENCRYPT_MODE, main);
        c.updateAAD(bound(kind, name));
        byte[] nonce = c.getIV(), out = c.doFinal(value);
        if (nonce.length != NONCE) throw new GeneralSecurityException("unexpected nonce");
        return ByteBuffer.allocate(1 + NONCE + out.length).put(kind).put(nonce).put(out).array();
    }

    private static byte[] open(SecretKey main, byte kind, String name, byte[] sealed) throws GeneralSecurityException {
        if (sealed.length < 1 + NONCE + TAG || sealed[0] != kind) throw new AEADBadTagException();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, main, new GCMParameterSpec(TAG * 8, sealed, 1, NONCE));
        c.updateAAD(bound(kind, name));
        return c.doFinal(sealed, 1 + NONCE, sealed.length - 1 - NONCE);
    }

    private static byte[] bound(byte kind, String name) {
        return ("dev.thorfiles:" + kind + ":" + name).getBytes(StandardCharsets.UTF_8);
    }

    private static Cipher piece(int mode, SecretKey key, byte[] prefix, int number, boolean last) throws GeneralSecurityException {
        byte[] nonce = ByteBuffer.allocate(NONCE).put(prefix).putInt(number).put((byte) (last ? 1 : 0)).array();
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, key, new GCMParameterSpec(TAG * 8, nonce));
        return c;
    }

    static final class Out extends OutputStream {
        private final OutputStream to;
        private final Runnable giveUp;
        private final SecretKey key;
        private final byte[] prefix = new byte[7], piece = new byte[PIECE];
        private int have, number;
        private boolean closed;

        /** GiveUp runs in place of the target's close() if the stream didn't get complete. */
        Out(SecretKey main, String name, OutputStream to, Runnable giveUp) throws IOException {
            this.to = to;
            this.giveUp = giveUp;
            byte[] raw = new byte[32];
            RANDOM.nextBytes(raw);
            RANDOM.nextBytes(prefix);
            key = new SecretKeySpec(raw, "AES");
            try {
                byte[] wrapped = seal(main, STREAM, name, raw);
                to.write(ByteBuffer.allocate(4 + wrapped.length + prefix.length).putInt(wrapped.length).put(wrapped).put(prefix).array());
            } catch (GeneralSecurityException e) {
                throw new IOException("Android's key store doesn't answer.", e);
            } finally {
                Arrays.fill(raw, (byte) 0);
            }
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            while (len > 0) {
                // A full piece waits, because only the next byte or the end says whether it is the last one.
                if (have == PIECE) send(false);
                int n = Math.min(len, PIECE - have);
                System.arraycopy(b, off, piece, have, n);
                have += n;
                off += n;
                len -= n;
            }
        }

        private void send(boolean last) throws IOException {
            try {
                to.write(piece(Cipher.ENCRYPT_MODE, key, prefix, number++, last).doFinal(piece, 0, have));
            } catch (GeneralSecurityException e) {
                throw new IOException("It couldn't be encrypted.", e);
            }
            have = 0;
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            boolean complete = false;
            try {
                send(true);
                complete = true;
            } finally {
                Arrays.fill(piece, (byte) 0);
                if (!complete) giveUp.run();
            }
            to.close();
        }
    }

    static final class In extends InputStream {
        private final InputStream from;
        private final SecretKey key;
        private final byte[] prefix = new byte[7], sealed = new byte[PIECE + TAG + 1];
        private byte[] piece = new byte[0];
        private int at, number, held;
        private boolean last;

        In(SecretKey main, String name, InputStream from) throws IOException {
            this.from = from;
            DataInputStream in = new DataInputStream(from);
            int n = in.readInt();
            if (n < 0 || n > 1024) throw damaged(null);
            byte[] wrapped = new byte[n];
            in.readFully(wrapped);
            in.readFully(prefix);
            try {
                key = new SecretKeySpec(open(main, STREAM, name, wrapped), "AES");
            } catch (GeneralSecurityException e) {
                throw damaged(e);
            }
            next();
        }

        private static IOException damaged(Throwable t) {
            return new IOException("It is damaged.", t);
        }

        private void next() throws IOException {
            // One byte more than a piece says whether another piece follows.
            while (held < sealed.length) {
                int n = from.read(sealed, held, sealed.length - held);
                if (n < 0) break;
                held += n;
            }
            last = held < sealed.length;
            int length = last ? held : PIECE + TAG;
            if (length < TAG) throw new EOFException("It is damaged.");
            try {
                piece = piece(Cipher.DECRYPT_MODE, key, prefix, number++, last).doFinal(sealed, 0, length);
            } catch (GeneralSecurityException e) {
                throw damaged(e);
            }
            at = 0;
            held -= length;
            if (held > 0) sealed[0] = sealed[length];
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (at == piece.length) {
                if (last) return -1;
                next();
            }
            int n = Math.min(len, piece.length - at);
            System.arraycopy(piece, at, b, off, n);
            at += n;
            return n;
        }

        @Override
        public void close() throws IOException {
            Arrays.fill(piece, (byte) 0);
            at = piece.length;
            last = true;
            from.close();
        }
    }
}
