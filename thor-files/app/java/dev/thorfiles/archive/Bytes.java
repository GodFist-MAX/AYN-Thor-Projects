package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/** Bytes that can be read as often as needed, also by several readers at once: a file, a split one, a piece of either. */
interface Bytes {
    /** -1 if only reading to the end tells. The channel says the same. */
    long size();

    SeekableByteChannel open(Stop stop) throws IOException;

    default Feed feed(Stop stop) throws IOException {
        SeekableByteChannel in = open(stop);
        try {
            return new Feed(in, stop);
        } catch (IOException | RuntimeException | Error e) {
            in.close();
            throw e;
        }
    }

    /** A piece of these bytes. */
    default Bytes piece(long from, long size) throws IOException {
        if (from < 0 || size < 0) throw Fail.damaged("This archive is damaged: it points to a place outside itself.");
        // What lies behind the end is found missing when it's read, so a cut file still gives what it has.
        long all = size();
        return new Piece(this, from, all < 0 ? size : Math.max(0, Math.min(size, all - from)));
    }

    final class Piece implements Bytes {
        private final Bytes of;
        private final long from, size;

        private Piece(Bytes of, long from, long size) {
            this.of = of;
            this.from = from;
            this.size = size;
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public SeekableByteChannel open(Stop stop) throws IOException {
            SeekableByteChannel all = of.open(stop);
            return new ReadChannel() {
                private long inner = -1;

                @Override
                public int read(ByteBuffer to) throws IOException {
                    long left = size - at;
                    if (!to.hasRemaining()) return 0;
                    if (left <= 0) return -1;
                    if (inner != at) all.position(from + at);
                    int limit = to.limit(), n;
                    if (to.remaining() > left) to.limit(to.position() + (int) left);
                    try {
                        n = all.read(to);
                    } finally {
                        to.limit(limit);
                    }
                    if (n > 0) at += n;
                    inner = at;
                    return n;
                }

                @Override
                public long size() {
                    return size;
                }

                @Override
                void closed() throws IOException {
                    all.close();
                }
            };
        }
    }
}
