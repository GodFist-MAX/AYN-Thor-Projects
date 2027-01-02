package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;

/**
 * One file of an archive, as the other parts of the app read it. Whoever reads it from its start to its end learns
 * about damage in front of the last bytes, so that a copy isn't taken for good. Reading on gives these bytes anyway.
 */
final class Entry extends ReadChannel {
    private final Bytes bytes;
    private final SeekableByteChannel in;
    private final Long wanted;
    private final BooleanSupplier doubtful;
    private final Packed.Way way;
    private final Stop stop;
    private long size;
    private final CRC32 sum = new CRC32();
    /** So much was read from the start on without leaving anything out. */
    private long straight;
    /** Bytes that were read but not handed over, because something is wrong with the file. */
    private ByteBuffer held;
    private boolean told;

    /**
     * @param size how many bytes there should be, or -1
     * @param crc the checksum of the bytes, or null
     * @param doubtful says at the end of the bytes whether something around them is damaged, or null
     */
    Entry(Bytes bytes, long size, Long crc, BooleanSupplier doubtful, Packed.Way way, Stop stop) throws IOException {
        this.bytes = bytes;
        this.doubtful = doubtful;
        this.way = way;
        this.stop = stop;
        in = bytes.open(stop);
        this.size = size < 0 ? bytes.size() : size;
        wanted = crc;
    }

    @Override
    public int read(ByteBuffer to) throws IOException {
        check();
        if (!to.hasRemaining()) return 0;
        if (held != null && at == size - held.remaining()) return give(to);
        if (size == 0 && !told) {
            told = true;
            if (wanted == null ? more() : wanted != 0) throw Fail.damaged("This file is damaged: the archive says that it is empty, and it isn't.");
        }
        if (size >= 0 && at >= size) return -1;
        if (in.position() != at) in.position(at);
        ByteBuffer own = to.hasArray() ? to : ByteBuffer.allocate(Math.min(to.remaining(), 64 << 10));
        int from = own.position(), n = in.read(own);
        if (n < 0) {
            if (size >= 0) throw Fail.damaged("This file is damaged: it ends after " + at + " of " + size + " bytes.");
            size = at;
            return -1;
        }
        if (at == straight && !told) {
            straight += n;
            if (wanted != null) sum.update(own.array(), own.arrayOffset() + from, n);
            String wrong = straight != size ? null : wanted != null && sum.getValue() != wanted ? "This file is damaged: its checksum is wrong."
                    : wanted == null && more() ? "This file is damaged: it has more bytes than the archive says."
                    : doubtful != null && doubtful.getAsBoolean() ? "The archive is damaged, and nothing tells whether this file is all right." : null;
            if (wrong != null) {
                told = true;
                held = ByteBuffer.allocate(n);
                held.put(own.array(), own.arrayOffset() + from, n).flip();
                own.position(from);
                throw Fail.damaged(wrong);
            }
        }
        if (own != to) {
            own.flip();
            to.put(own);
        }
        at += n;
        return n;
    }

    /** Whether the bytes go on behind the size that the archive has for them. */
    private boolean more() throws IOException {
        long real = bytes.size();
        return real > size || real < 0 && in.read(ByteBuffer.allocate(1)) > 0;
    }

    private int give(ByteBuffer to) {
        int n = Math.min(to.remaining(), held.remaining()), limit = held.limit();
        held.limit(held.position() + n);
        to.put(held);
        held.limit(limit);
        at += n;
        return n;
    }

    /** For a packed file whose archive doesn't say its size, this unpacks everything once to find out. */
    @Override
    public long size() throws IOException {
        if (size < 0 && bytes instanceof PackedBytes) size = ((PackedBytes) bytes).stream.measure(stop, way, Long.MAX_VALUE);
        return size;
    }

    @Override
    void closed() throws IOException {
        in.close();
    }
}
