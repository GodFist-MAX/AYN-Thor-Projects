package dev.thorfiles.net;

import dev.thorfiles.fs.Stop;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Reads a file of a server that hands out any piece of it (SMB, SFTP). Asks for the next pieces before they are needed:
 * one after a jump, and twice as many with each piece that is used up, so that jumping around costs little and reading
 * on is as fast as the network. If the connection breaks, it opens the file again and goes on.
 */
final class BlockChannel implements SeekableByteChannel {
    /** The open file on one connection. */
    interface Feed extends Closeable {
        /** Asks for a piece without waiting for it. It may arrive shorter. */
        Piece ask(long position, int length) throws IOException;
    }

    interface Door {
        /** Opens the file. After a break this has to fail if it isn't the same file any more. */
        Feed open() throws IOException;

        IOException explain(IOException e);
    }

    private static final int TRIES = 4;
    private static final int FIRST = 64 << 10;

    private final Door door;
    private final Stop stop;
    private final long size;
    private final int block;
    private final int most;
    private final Deque<Piece> pieces = new ArrayDeque<>();
    private final Deque<Integer> wanted = new ArrayDeque<>();
    private Feed feed;
    /** Where the first piece starts, and where the next one that isn't asked for yet would. */
    private long first;
    private long next;
    private int window = 1;
    private long position;
    private volatile boolean closed;

    /**
     * @param block how much to ask for at once
     * @param most how many pieces may be on the way
     */
    BlockChannel(Door door, long size, int block, int most, Stop stop) throws IOException {
        this.door = door;
        this.size = size;
        this.block = block;
        this.most = most;
        this.stop = stop;
        try {
            feed = door.open();
        } catch (IOException e) {
            throw door.explain(e);
        }
    }

    @Override
    public synchronized int read(ByteBuffer to) throws IOException {
        if (closed) throw new ClosedChannelException();
        if (!to.hasRemaining()) return 0;
        if (position >= size) return -1;
        for (int tries = 0;;) {
            stop.check();
            try {
                if (feed == null) feed = door.open();
                return fetch(to);
            } catch (IOException e) {
                forget();
                if (closed) throw new ClosedChannelException();
                IOException known = door.explain(e);
                if (!Wire.lost(known) || ++tries >= TRIES) throw known;
                Wire.quiet(feed);
                feed = null;
                Wire.pause(300L << tries, stop);
            }
        }
    }

    private int fetch(ByteBuffer to) throws IOException {
        if (position < first || position >= next) {
            forget();
            first = next = position;
            window = 1;
        }
        while (!pieces.isEmpty() && position >= first + wanted.peek()) shift();
        fill();
        Piece p = pieces.peek();
        p.get(stop);
        int into = (int) (position - first);
        if (into >= p.length) {
            if (p.length <= 0) throw new EOFException("The file ends too early");
            // The server sent less than wanted, so the rest has to be asked for.
            forget();
            first = next = position;
            return fetch(to);
        }
        int n = Math.min(to.remaining(), p.length - into);
        to.put(p.bytes, p.from + into, n);
        position += n;
        if (position >= first + wanted.peek()) {
            shift();
            window = Math.min(most, window * 2);
            if (position < size) fill();
        }
        return n;
    }

    private void fill() throws IOException {
        while (pieces.size() < window && next < size) {
            // After a jump, often only a few bytes are wanted.
            int n = (int) Math.min(window == 1 ? Math.min(block, FIRST) : block, size - next);
            pieces.add(feed.ask(next, n));
            wanted.add(n);
            next += n;
        }
    }

    private void shift() {
        pieces.poll().drop();
        first += wanted.poll();
    }

    private void forget() {
        for (Piece p : pieces) p.drop();
        pieces.clear();
        wanted.clear();
        first = next = -1;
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
        return size;
    }

    @Override
    public boolean isOpen() {
        return !closed;
    }

    /** Doesn't wait for the server. */
    @Override
    public void close() {
        if (closed) return;
        closed = true;
        Wire.WORK.execute(() -> {
            synchronized (this) {
                forget();
                Wire.quiet(feed);
                feed = null;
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
