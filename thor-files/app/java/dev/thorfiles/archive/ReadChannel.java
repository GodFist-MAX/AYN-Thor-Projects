package dev.thorfiles.archive;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;

/** What all channels of this package have in common: nobody writes to them. */
abstract class ReadChannel implements SeekableByteChannel {
    protected long at;
    private volatile boolean closed;

    abstract void closed() throws IOException;

    final void check() throws IOException {
        if (closed) throw new ClosedChannelException();
    }

    @Override
    public long position() {
        return at;
    }

    @Override
    public SeekableByteChannel position(long to) throws IOException {
        if (to < 0) throw new IllegalArgumentException("Position " + to);
        check();
        at = to;
        return this;
    }

    @Override
    public boolean isOpen() {
        return !closed;
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;
        closed();
    }

    @Override
    public int write(ByteBuffer from) {
        throw new NonWritableChannelException();
    }

    @Override
    public SeekableByteChannel truncate(long size) {
        throw new NonWritableChannelException();
    }
}
