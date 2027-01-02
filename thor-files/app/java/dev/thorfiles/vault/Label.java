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
    private static final byte VERSION = 1, FILE = 1, FOLDER = 2;
    /** It starts with this and the version. */
    private static final byte[] MARK = "TFLABEL".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] HEAD = ByteBuffer.allocate(8).put(MARK).put(VERSION).array();
    private static final int SEALED = HEAD.length + Crypto.NONCE, RECORD = SIZE - SEALED - Crypto.TAG;
    /** Where the name has its place in the record, and where the room begins that is left for later versions of the app. */
    private static final int NAME = 99, MORE = NAME + LONGEST_NAME;

    final boolean isFolder;
    final long count, modified;
    final Id id, folder;
    final String name;
    /** How long a file's contents are, and the start of their encryption. A folder has nothing there. */
    final long size;
    final byte[] header;
    /** What a later version has put behind the name. It stays as it is. Null if there is nothing. */
    private final byte[] more;

    private Label(boolean isFolder, long count, long modified, Id id, Id folder, String name, long size, byte[] header, byte[] more) {
        this.isFolder = isFolder;
        this.count = count;
        this.modified = modified;
        this.id = id;
        this.folder = folder;
        this.name = name;
        this.size = size;
        this.header = header;
        this.more = more;
    }

    static Label folder(long count, long modified, Id id, Id in, String name) {
        return new Label(true, count, modified, id, in, name, 0, new byte[Contents.HEADER], null);
    }

    static Label file(long modified, Id id, Id in, String name, long size, byte[] header) {
        return new Label(false, 1, modified, id, in, name, size, header, null);
    }

    /** One for the same item that counts more. */
    Label next(long count, long modified, Id in, String name) {
        return new Label(isFolder, count, modified, id, in, name, size, header, more);
    }

    private byte[] record() throws SourceException {
        byte[] text = nameBytes(name);
        ByteBuffer r = ByteBuffer.allocate(RECORD);
        r.put(isFolder ? FOLDER : FILE).putLong(count).putLong(modified).put(id.bytes).put(folder.bytes);
        r.putLong(size).put(header).putShort((short) text.length).put(text);
        if (more != null) r.position(MORE).put(more);
        return r.array();
    }

    boolean isSame(Label o) throws SourceException {
        return Arrays.equals(record(), o.record());
    }

    byte[] seal(byte[] key) throws SourceException {
        byte[] nonce = Crypto.random(Crypto.NONCE);
        return ByteBuffer.allocate(SIZE).put(HEAD).put(nonce).put(Crypto.seal(key, nonce, HEAD, record())).array();
    }

    /** Whether this looks like a label, of whatever vault and version. */
    static boolean starts(byte[] from, int at) {
        return Arrays.equals(from, at, at + MARK.length, MARK, 0, MARK.length);
    }

    /** Whether a later version of the app has made this label for sure: it says so, or it opens and makes no sense here. */
    static boolean isLater(byte[] key, byte[] from, int at) {
        if (!starts(from, at)) return false;
        return Byte.toUnsignedInt(from[at + MARK.length]) > VERSION || unseal(key, from, at) != null && open(key, from, at) == null;
    }

    /** What this vault's key opens. Null if it opens nothing. */
    private static byte[] unseal(byte[] key, byte[] from, int at) {
        if (!starts(from, at) || from[at + MARK.length] != VERSION) return null;
        return Crypto.unseal(key, Arrays.copyOfRange(from, at + HEAD.length, at + SEALED), HEAD, from, at + SEALED, SIZE - SEALED);
    }

    /** Null if this isn't a label of this vault and version, or if a single bit of it was changed. */
    static Label open(byte[] key, byte[] from, int at) {
        byte[] plain = unseal(key, from, at);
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
            byte[] more = Arrays.copyOfRange(plain, MORE, RECORD);
            // A check keeps the labels of all files, and this is most of each.
            if (Arrays.equals(more, new byte[more.length])) more = null;
            return new Label(kind == FOLDER, count, modified, new Id(id), new Id(folder), name, size, header, more);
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
