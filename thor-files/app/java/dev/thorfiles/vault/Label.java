package dev.thorfiles.vault;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * What an item is, what it is called and which folder it belongs to. Each file on the storage has one at its start and
 * one at its end, so that a single bad spot doesn't take both.
 */
final class Label {
    static final int SIZE = 4096, LONGEST_NAME = 1024;
    private static final int SEALED = 8 + Crypto.NONCE, RECORD = SIZE - SEALED - Crypto.TAG, NAME = 99;
    private static final byte[] MAGIC = "TFLABEL\1".getBytes(StandardCharsets.US_ASCII);
    private static final byte FILE = 1, FOLDER = 2;

    final boolean isFolder;
    final long count, modified;
    final Id id, folder;
    final String name;
    /** How long a file's contents are, and the start of their encryption. A folder has nothing there. */
    final long size;
    final byte[] header;

    private Label(boolean isFolder, long count, long modified, Id id, Id folder, String name, long size, byte[] header) {
        this.isFolder = isFolder;
        this.count = count;
        this.modified = modified;
        this.id = id;
        this.folder = folder;
        this.name = name;
        this.size = size;
        this.header = header;
    }

    static Label folder(long count, long modified, Id id, Id in, String name) {
        return new Label(true, count, modified, id, in, name, 0, new byte[Contents.HEADER]);
    }

    static Label file(long modified, Id id, Id in, String name, long size, byte[] header) {
        return new Label(false, 1, modified, id, in, name, size, header);
    }

    /** One for the same item that counts more. */
    Label next(long count, long modified, Id in, String name) {
        return new Label(isFolder, count, modified, id, in, name, size, header);
    }

    byte[] seal(byte[] key) throws SourceException {
        byte[] text = nameBytes(name);
        ByteBuffer record = ByteBuffer.allocate(RECORD);
        record.put(isFolder ? FOLDER : FILE).putLong(count).putLong(modified).put(id.bytes).put(folder.bytes);
        record.putLong(size).put(header).putShort((short) text.length).put(text);
        byte[] nonce = Crypto.random(Crypto.NONCE);
        return ByteBuffer.allocate(SIZE).put(MAGIC).put(nonce).put(Crypto.seal(key, nonce, MAGIC, record.array())).array();
    }

    /** Whether this looks like a label, of whatever vault. */
    static boolean starts(byte[] from, int at) {
        return Arrays.equals(Arrays.copyOfRange(from, at, at + MAGIC.length), MAGIC);
    }

    /** Null if this isn't a label of this vault, or if a single bit of it was changed. */
    static Label open(byte[] key, byte[] from, int at) {
        if (!starts(from, at)) return null;
        byte[] nonce = Arrays.copyOfRange(from, at + MAGIC.length, at + SEALED);
        byte[] plain = Crypto.unseal(key, nonce, MAGIC, from, at + SEALED, SIZE - SEALED);
        if (plain == null) return null;
        ByteBuffer r = ByteBuffer.wrap(plain);
        byte kind = r.get();
        long count = r.getLong(), modified = r.getLong();
        byte[] id = new byte[Id.SIZE], folder = new byte[Id.SIZE], header = new byte[Contents.HEADER];
        r.get(id).get(folder);
        long size = r.getLong();
        int length = r.get(header).getShort();
        if (kind != FILE && kind != FOLDER || size < 0 || length < 1 || length > LONGEST_NAME) return null;
        try {
            String name = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plain, NAME, length)).toString();
            nameBytes(name);
            return new Label(kind == FOLDER, count, modified, new Id(id), new Id(folder), name, size, header);
        } catch (CharacterCodingException | SourceException e) {
            return null;
        }
    }

    /** The name in UTF-8. Says no to one that can't be a file's name. */
    static byte[] nameBytes(String name) throws SourceException {
        try {
            ByteBuffer b = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(name));
            if (b.remaining() > LONGEST_NAME) {
                throw new SourceException(SourceException.Kind.BAD_NAME, "This name is too long for a vault.");
            }
            if (FilePath.isName(name)) {
                return Arrays.copyOf(b.array(), b.remaining());
            }
        } catch (CharacterCodingException ignored) {
            // Half of a pair of characters. Storing something else in its place would change the name.
        }
        throw new SourceException(SourceException.Kind.BAD_NAME, "A file or folder can't have this name.");
    }
}
