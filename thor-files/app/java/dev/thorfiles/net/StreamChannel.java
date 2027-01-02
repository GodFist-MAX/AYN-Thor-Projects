package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reads a file of a server that only sends streams (FTP, HTTP) as if it were a local file. Goes on with the same
 * stream as long as the reader moves forward, and starts a new one for a jump. If the connection breaks, it goes on at
 * the same place, but only if the file is still the same.
 */
final class StreamChannel implements SeekableByteChannel {
    interface Feed {
        /**
         * Starts to send at this position. It may end before the file does; then the next part is asked for. Fails if the
         * file isn't the one any more that the first part came from.
         *
         * @param jumped the reader came from somewhere else, so it may not want much
         */
        Part from(long position, boolean jumped) throws IOException;

        /** Fails if the file isn't the one any more that was opened. */
        void same() throws IOException;

        IOException explain(IOException e);
    }

    abstract static class Part {
        final InputStream in;
        /** Where this part starts. Before the wanted position, if the server can't start there. */
        final long start;
        /** Where this part ends, or -1 if only the stream knows. */
        final long end;

        Part(InputStream in, long start, long end) {
            this.in = in;
            this.start = start;
            this.end = end;
        }

        /** Everything was read: gives the connection back. Fails if the server says that something is missing. */
        abstract void finish() throws IOException;

        /** Nobody wants the rest. */
        abstract void leave();

        /** Breaks the connection, from any thread. */
        abstract void cut();
    }

    private static final int BUFFER = 64 * 1024;
    /** Reading this much and throwing it away is faster than starting again. */
    private static final int SKIP = 256 * 1024;
    /** A reader that does nothing for so long gives its connection back. */
    private static final int REST = 10_000;
    /** The same when somebody else waits for one. */
    private static final int SHORT_REST = 100;
    /** And a busy one goes on over the next free connection after this time. */
    private static final int TURN = 500;
    private static final int LEAVE = 200;
    private static final int TRIES = 4;

    private final Feed feed;
    private final Pool<?> pool;
    private final Stop stop;
    private final Wire.Hold hold;
    private final long size;
    private final byte[] buffer = new byte[BUFFER];
    private long bufferStart;
    private int bufferLength;
    private long position;
    private volatile Part part;
    private long partAt;
    private long partSince;
    private long lastEnd;
    private final AtomicBoolean watched = new AtomicBoolean();
    private volatile long lastRead;
    private volatile boolean reading;
    private volatile boolean closed;

    /** @param size -1 if the server doesn't say */
    StreamChannel(Feed feed, Pool<?> pool, long size, Stop stop) {
        this.feed = feed;
        this.pool = pool;
        this.size = size;
        this.stop = stop;
        hold = new Wire.Hold(stop, this::cut);
    }

    @Override
    public synchronized int read(ByteBuffer to) throws IOException {
        if (closed) throw new ClosedChannelException();
        if (!to.hasRemaining()) return 0;
        if (size >= 0 && position >= size) return -1;
        int ready = buffered(to);
        if (ready > 0) return ready;
        int tries = 0;
        reading = true;
        try {
            while (true) {
                stop.check();
                try {
                    return fetch(to);
                } catch (IOException e) {
                    leave();
                    if (closed) throw new ClosedChannelException();
                    IOException known = feed.explain(e);
                    if (!Wire.lost(known) || ++tries >= TRIES) throw known;
                    Wire.pause(300L << tries, stop);
                    feed.same();
                }
            }
        } finally {
            lastRead = System.nanoTime();
            reading = false;
            pool.moved();
            if (part != null && pool.wanted() && lastRead - partSince > TURN * 1_000_000L) leave();
        }
    }

    private int buffered(ByteBuffer to) {
        long offset = position - bufferStart;
        if (offset < 0 || offset >= bufferLength) return 0;
        int n = Math.min(to.remaining(), (int) (bufferLength - offset));
        to.put(buffer, (int) offset, n);
        position += n;
        return n;
    }

    private int fetch(ByteBuffer to) throws IOException {
        if (part != null && (position < partAt || position - partAt > SKIP
                || part.end >= 0 && position >= part.end)) leave();
        if (part == null) {
            Part p = feed.from(position, position != lastEnd);
            partAt = p.start;
            partSince = System.nanoTime();
            part = p;
            watch();
            if (closed || stop.stopped()) {
                leave();
                throw new ClosedChannelException();
            }
        }
        while (partAt < position) {
            int n = part.in.read(buffer, 0, (int) Math.min(buffer.length, position - partAt));
            if (n < 0) throw new EOFException();
            bufferStart = partAt;
            bufferLength = n;
            partAt += n;
        }
        long left = part.end < 0 ? Long.MAX_VALUE : part.end - partAt;
        boolean direct = to.hasArray() && to.remaining() >= BUFFER;
        int n = direct
            ? part.in.read(to.array(), to.arrayOffset() + to.position(), (int) Math.min(to.remaining(), left))
            : part.in.read(buffer, 0, (int) Math.min(buffer.length, left));
        if (n < 0) {
            if (part.end >= 0) throw new EOFException();
            finish();
            lastEnd = position;
            return -1;
        }
        partAt += n;
        lastEnd = partAt;
        if (direct) {
            to.position(to.position() + n);
            position += n;
        } else {
            bufferStart = partAt - n;
            bufferLength = n;
            n = buffered(to);
        }
        if (part.end >= 0 && partAt >= part.end) {
            try {
                finish();
            } catch (IOException e) {
                // Every byte is here, so nothing is missing.
            }
        }
        return n;
    }

    private void finish() throws IOException {
        Part p = part;
        part = null;
        p.finish();
    }

    /** Most servers end a transfer at once. Where one doesn't, the reader goes on over another connection meanwhile. */
    private void leave() {
        Part p = part;
        part = null;
        if (p == null) return;
        try {
            Wire.WORK.submit(p::leave).get(LEAVE, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            // It ends in the background.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void watch() {
        if (watched.compareAndSet(false, true)) Pool.CLOCK.schedule(this::look, SHORT_REST, TimeUnit.MILLISECONDS);
    }

    /** Runs on the clock, which must not wait for a read that is going on. */
    private void look() {
        watched.set(false);
        if (part == null) return;
        if (!rested()) watch();
        else Wire.WORK.execute(this::rest);
    }

    private boolean rested() {
        return !reading && (System.nanoTime() - lastRead) / 1_000_000 >= (pool.wanted() ? SHORT_REST : REST);
    }

    private synchronized void rest() {
        if (rested()) leave();
        else if (part != null) watch();
    }

    private void cut() {
        Part p = part;
        if (p != null) p.cut();
    }

    @Override
    public synchronized SeekableByteChannel position(long to) throws IOException {
        if (closed) throw new ClosedChannelException();
        if (to < 0) throw new IllegalArgumentException();
        position = to;
        return this;
    }

    @Override
    public synchronized long position() throws IOException {
        if (closed) throw new ClosedChannelException();
        return position;
    }

    @Override
    public long size() throws IOException {
        if (closed) throw new ClosedChannelException();
        if (size < 0) throw new SourceException(Kind.UNSUPPORTED, "The server doesn't say how big this file is.");
        return size;
    }

    @Override
    public boolean isOpen() {
        return !closed;
    }

    /** Doesn't wait for a read that hangs on another thread; that read ends with an exception. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        hold.close();
        Part p = part;
        if (p == null) return;
        Wire.WORK.execute(() -> {
            if (reading) p.cut();
            synchronized (this) {
                leave();
            }
        });
    }

    @Override
    public int write(ByteBuffer from) {
        throw new NonWritableChannelException();
    }

    @Override
    public SeekableByteChannel truncate(long to) {
        throw new NonWritableChannelException();
    }
}
