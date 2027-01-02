package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/** What comes out of a packed stream, as bytes that can be read from any position. */
final class PackedBytes implements Bytes {
    final Packed stream;
    private final long size;
    private final Packed.Way way;

    /** Size -1: not known. */
    PackedBytes(Packed stream, long size, Packed.Way way) {
        this.stream = stream;
        this.size = size;
        this.way = way;
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public SeekableByteChannel open(Stop stop) {
        Packed.Reader in = stream.reader(stop, way);
        return new ReadChannel() {
            private byte[] between;

            @Override
            public int read(ByteBuffer to) throws IOException {
                check();
                int want = to.remaining();
                if (size >= 0) want = (int) Math.min(want, size - at);
                if (want <= 0) return to.hasRemaining() ? -1 : 0;
                int n;
                if (to.hasArray()) {
                    n = in.read(at, to.array(), to.arrayOffset() + to.position(), want);
                    if (n > 0) to.position(to.position() + n);
                } else {
                    if (between == null) between = new byte[64 << 10];
                    n = in.read(at, between, 0, Math.min(want, between.length));
                    if (n > 0) to.put(between, 0, n);
                }
                if (n > 0) at += n;
                return n;
            }

            @Override
            public long size() {
                return size;
            }

            @Override
            void closed() throws IOException {
                in.close();
            }
        };
    }
}
