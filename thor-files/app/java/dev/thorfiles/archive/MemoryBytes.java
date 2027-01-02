package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/** Bytes that are in memory already, such as a small file that was unpacked at once. */
final class MemoryBytes implements Bytes {
    private final byte[] b;

    MemoryBytes(byte[] b) {
        this.b = b;
    }

    @Override
    public long size() {
        return b.length;
    }

    @Override
    public SeekableByteChannel open(Stop stop) {
        return new ReadChannel() {
            @Override
            public int read(ByteBuffer to) {
                if (!to.hasRemaining()) return 0;
                if (at >= b.length) return -1;
                int n = Math.min(to.remaining(), b.length - (int) at);
                to.put(b, (int) at, n);
                at += n;
                return n;
            }

            @Override
            public long size() {
                return b.length;
            }

            @Override
            void closed() {
            }
        };
    }
}
