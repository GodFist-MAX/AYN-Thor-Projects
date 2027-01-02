package dev.thorfiles.vault;

import dev.thorfiles.fs.SourceException;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

/** The 168 bytes of vault.key: how the password becomes a key, and the master key that only this key opens. */
public final class KeyFile {
    static final int SIZE = 168;
    private static final int KNOWN = 76, SEALED = 88, SUM = 136;
    private static final int ARGON2ID = 1;
    private static final byte[] MAGIC = "TFVAULT".getBytes(StandardCharsets.US_ASCII);
    private static final byte VERSION = 1;

    private final byte[] bytes;
    /** The vault's id. */
    public final byte[] vault;
    final int changes;
    final Password.Cost cost;

    private KeyFile(byte[] bytes) {
        this.bytes = bytes;
        ByteBuffer b = ByteBuffer.wrap(bytes);
        vault = Arrays.copyOfRange(bytes, 8, 24);
        changes = b.getInt(24);
        cost = new Password.Cost(b.getInt(32), b.getInt(36), b.getInt(40));
    }

    /** Puts the master key under a password. */
    static KeyFile make(byte[] vault, int changes, byte[] master, char[] password, Password.Cost cost) throws SourceException {
        byte[] salt = Crypto.random(32), nonce = Crypto.random(Crypto.NONCE);
        ByteBuffer b = ByteBuffer.allocate(SIZE);
        b.put(MAGIC).put(VERSION).put(vault).putInt(changes);
        b.putInt(ARGON2ID).putInt(cost.memory).putInt(cost.passes).putInt(cost.lanes).put(salt);
        byte[] key = Password.key(password, salt, cost);
        try {
            b.put(nonce).put(Crypto.seal(key, nonce, Arrays.copyOf(b.array(), KNOWN), master));
        } finally {
            Crypto.wipe(key);
        }
        b.put(sum(b.array()));
        return new KeyFile(b.array());
    }

    /** Says why if this is no whole key file. That needs no password. */
    public static KeyFile read(byte[] b) throws SourceException {
        if (b.length < 8 || !Arrays.equals(Arrays.copyOf(b, 7), MAGIC)) {
            throw new SourceException(SourceException.Kind.NOT_FOUND, "This is not a vault's key file.");
        }
        if (b[7] > VERSION) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "This vault was made by a newer version of the app.");
        }
        if (b.length != SIZE || b[7] != VERSION || !MessageDigest.isEqual(sum(b), Arrays.copyOfRange(b, SUM, SIZE))) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This vault's key file is damaged.");
        }
        if (ByteBuffer.wrap(b).getInt(28) != ARGON2ID) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "This vault was made by a newer version of the app.");
        }
        KeyFile file = new KeyFile(b.clone());
        if (!file.cost.allowed()) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This vault's key file asks for more work than a vault ever needs.");
        }
        return file;
    }

    /** The master key, or null if it is another password. Takes about a second. */
    byte[] open(char[] password) throws SourceException {
        byte[] key = Password.key(password, Arrays.copyOfRange(bytes, 44, KNOWN), cost);
        try {
            return Crypto.unseal(key, Arrays.copyOfRange(bytes, KNOWN, SEALED), Arrays.copyOf(bytes, KNOWN), bytes, SEALED, SUM - SEALED);
        } finally {
            Crypto.wipe(key);
        }
    }

    byte[] bytes() {
        return bytes.clone();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof KeyFile && Arrays.equals(bytes, ((KeyFile) o).bytes);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(bytes);
    }

    private static byte[] sum(byte[] b) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(b, 0, SUM);
            return d.digest();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
