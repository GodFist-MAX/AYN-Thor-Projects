package dev.thorfiles.vault;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** What an item is, what it is called and which folder it belongs to. Each file on the storage starts with two of these. */
final class Label {
    static final int SIZE = 4096, LONGEST_NAME = 1024;
    private static final int SEALED = 8 + Crypto.NONCE, RECORD = SIZE - SEALED - Crypto.TAG, NAME = 51;
    private static final byte[] MAGIC = "TFLABEL\1".getBytes(StandardCharsets.US_ASCII);
    private static final byte FILE = 1, FOLDER = 2;

    final boolean isFolder;
    final long count, modified;
    final Id id, folder;
    final String name;

    Label(boolean isFolder, long count, long modified, Id id, Id folder, String name) {
        this.isFolder = isFolder;
        this.count = count;
        this.modified = modified;
        this.id = id;
        this.folder = folder;
        this.name = name;
    }

    byte[] seal(byte[] key) throws VaultException {
        byte[] text = nameBytes(name);
        ByteBuffer record = ByteBuffer.allocate(RECORD);
        record.put(isFolder ? FOLDER : FILE).putLong(count).putLong(modified).put(id.bytes).put(folder.bytes);
        record.putShort((short) text.length).put(text);
        byte[] nonce = Crypto.random(Crypto.NONCE);
        return ByteBuffer.allocate(SIZE).put(MAGIC).put(nonce).put(Crypto.seal(key, nonce, MAGIC, record.array())).array();
    }

    /** Null if this isn't a label of this vault, or if a single bit of it was changed. */
    static Label open(byte[] key, byte[] from, int at) {
        if (!Arrays.equals(Arrays.copyOfRange(from, at, at + MAGIC.length), MAGIC)) return null;
        byte[] nonce = Arrays.copyOfRange(from, at + MAGIC.length, at + SEALED);
        byte[] plain = Crypto.unseal(key, nonce, MAGIC, from, at + SEALED, SIZE - SEALED);
        if (plain == null) return null;
        ByteBuffer r = ByteBuffer.wrap(plain);
        byte kind = r.get();
        long count = r.getLong(), modified = r.getLong();
        byte[] id = new byte[Id.SIZE], folder = new byte[Id.SIZE];
        r.get(id).get(folder);
        int length = r.getShort();
        if (kind != FILE && kind != FOLDER || length < 1 || length > LONGEST_NAME) return null;
        try {
            String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plain, NAME, length)).toString();
            nameBytes(name);
            return new Label(kind == FOLDER, count, modified, new Id(id), new Id(folder), name);
        } catch (CharacterCodingException | VaultException e) {
            return null;
        }
    }

    /** The name in UTF-8. Says no to one that can't be a file's name. */
    static byte[] nameBytes(String name) throws VaultException {
        try {
            ByteBuffer b = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(name));
            if (b.remaining() > LONGEST_NAME) {
                throw new VaultException(VaultException.Why.BAD_NAME, "This name is too long for a vault.");
            }
            if (b.hasRemaining() && !name.equals(".") && !name.equals("..") && name.indexOf('/') < 0 && name.indexOf('\0') < 0) {
                return Arrays.copyOf(b.array(), b.remaining());
            }
        } catch (CharacterCodingException ignored) {
            // Half of a pair of characters. Storing something else in its place would change the name.
        }
        throw new VaultException(VaultException.Why.BAD_NAME, "A file or folder can't have this name.");
    }
}
