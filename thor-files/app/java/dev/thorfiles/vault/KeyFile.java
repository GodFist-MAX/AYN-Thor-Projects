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
    /** Up to here, a key file is the same in all versions. */
    private static final int ALWAYS = 24;
    private static final int KNOWN = 76, SEALED = 88, SUM = 136;
    private static final int ARGON2ID = 1;
    private static final byte[] MAGIC = "TFVAULT".getBytes(StandardCharsets.US_ASCII);
    private static final byte VERSION = 1;

    /** A later version of the app has made it. Only that one may change or delete it: this one can't tell what would be lost. */
    static final class Newer extends SourceException {
        /** The vault's id. */
        final byte[] vault;

        private Newer(byte[] vault) {
            super(Kind.UNSUPPORTED, "A newer version of this app was used with this vault. Update the app to open it.");
            this.vault = vault;
        }
    }

    private final byte[] bytes;
    /** The vault's id. */
    public final byte[] vault;
    final int changes;
    final SlowKey.Cost cost;

    private KeyFile(byte[] bytes) {
        this.bytes = bytes;
        ByteBuffer b = ByteBuffer.wrap(bytes);
        vault = id(bytes);
        changes = b.getInt(24);
        cost = new SlowKey.Cost(b.getInt(32), b.getInt(36), b.getInt(40));
    }

    /** Puts the master key under a password. */
    static KeyFile make(byte[] vault, int changes, byte[] master, char[] password, SlowKey.Cost cost) throws SourceException {
        byte[] salt = Crypto.random(32), nonce = Crypto.random(Crypto.NONCE);
        ByteBuffer b = ByteBuffer.allocate(SIZE);
        b.put(MAGIC).put(VERSION).put(vault).putInt(changes);
        b.putInt(ARGON2ID).putInt(cost.memory).putInt(cost.passes).putInt(cost.lanes).put(salt);
        byte[] key = SlowKey.make(password, salt, cost);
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
        // It can also be a damaged byte. But whoever takes a later version's file for damaged would write over it.
        if (Byte.toUnsignedInt(b[7]) > VERSION && b.length >= ALWAYS) throw new Newer(id(b));
        if (b.length != SIZE || b[7] != VERSION || !MessageDigest.isEqual(sum(b), Arrays.copyOfRange(b, SUM, SIZE))) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This vault's key file is damaged.");
        }
        if (ByteBuffer.wrap(b).getInt(28) != ARGON2ID) throw new Newer(id(b));
        KeyFile file = new KeyFile(b.clone());
        if (!file.cost.allowed()) {
            throw new SourceException(SourceException.Kind.DAMAGED, "This vault's key file asks for more work than a vault ever needs.");
        }
        return file;
    }

    /** Which vault this key file is for, also if only a later version of the app can use it. Says why if it is none. */
    static byte[] vaultOf(byte[] b) throws SourceException {
        try {
            return read(b).vault;
        } catch (Newer e) {
            return e.vault;
        }
    }

    private static byte[] id(byte[] b) {
        return Arrays.copyOfRange(b, 8, ALWAYS);
    }

    /** The master key, or null if it is another password. Takes about a second. */
    byte[] open(char[] password) throws SourceException {
        byte[] key = SlowKey.make(password, Arrays.copyOfRange(bytes, 44, KNOWN), cost);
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
