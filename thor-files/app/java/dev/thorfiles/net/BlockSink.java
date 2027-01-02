package dev.thorfiles.net;

import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Writes a file of a server that takes any piece of it (SMB, SFTP). Several pieces are on their way at once. If the
 * connection breaks, it opens the unfinished file again and sends once more what the server hasn't confirmed.
 */
final class BlockSink extends FileSink {
    interface Feed extends Closeable {
        /** Sends a piece without waiting for the answer. Its bytes stay as they are until {@link Piece#get} returns. */
        Piece send(long position, byte[] bytes, int length) throws IOException;
    }

    interface Door {
        /** Opens the unfinished file, to write on at this position. Makes it at the first call. */
        Feed open(long from) throws IOException;

        /** The bytes are all there. Checks that, and gives the file its time. Runs again after a break. */
        void finish(Feed feed, long count, long time) throws IOException;

        /** Gives the finished file its name. */
        void place() throws IOException;

        /** Removes the unfinished file. */
        void discard();

        IOException explain(IOException e);
    }

    private static final class Sent {
        final long at;
        final byte[] bytes;
        final int length;
        Piece piece;

        Sent(long at, byte[] bytes, int length) {
            this.at = at;
            this.bytes = bytes;
            this.length = length;
        }
    }

    private static final int TRIES = 5;

    private final Door door;
    private final Stop stop;
    private final String path;
    private final String part;
    private final long size;
    private final int block;
    private final int most;
    private final Deque<Sent> sent = new ArrayDeque<>();
    private final Deque<byte[]> free = new ArrayDeque<>();
    private Feed feed;
    private byte[] bytes;
    private int filled;
    private long count;
    private long confirmed;
    private long time = -1;
    private boolean ended;
    /** The last break of the connection. */
    private IOException broke;

    /**
     * @param size how much will come, or -1
     * @param block how much goes in one piece
     * @param most how many pieces may be on their way
     */
    BlockSink(Door door, String path, String part, long size, int block, int most, Stop stop) throws IOException {
        this.door = door;
        this.path = path;
        this.part = part;
        this.size = size;
        this.block = block;
        this.most = most;
        this.stop = stop;
        try {
            feed = door.open(0);
        } catch (IOException e) {
            // The server may have made the file before the connection broke.
            if (Wire.lost(door.explain(e)) || stop.stopped()) door.discard();
            throw door.explain(e);
        }
    }

    @Override
    public void setTime(long modified) {
        time = modified;
    }

    @Override
    public String part() {
        return part;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int from, int length) throws IOException {
        if (ended) throw new IOException("Closed");
        while (length > 0) {
            if (bytes == null) bytes = free.isEmpty() ? new byte[block] : free.poll();
            int n = Math.min(length, block - filled);
            System.arraycopy(b, from, bytes, filled, n);
            filled += n;
            from += n;
            length -= n;
            if (filled == block) {
                push();
                settle(most - 1, false);
            }
        }
    }

    private void push() {
        if (filled == 0) return;
        sent.add(new Sent(count, bytes, filled));
        count += filled;
        bytes = null;
        filled = 0;
    }

    /** Sends what waits, and goes on when at most this many pieces are unconfirmed. */
    private void settle(int leave, boolean finish) throws IOException {
        for (int tries = 0;;) {
            stop.check();
            try {
                if (feed == null) feed = door.open(confirmed);
                for (Sent s : sent) if (s.piece == null) s.piece = feed.send(s.at, s.bytes, s.length);
                while (sent.size() > leave || !sent.isEmpty() && sent.peek().piece.there()) {
                    Sent s = sent.peek();
                    s.piece.get(stop);
                    sent.poll();
                    confirmed = s.at + s.length;
                    free.add(s.bytes);
                    tries = 0;
                }
                if (finish) door.finish(feed, count, time);
                return;
            } catch (IOException e) {
                IOException known = door.explain(e);
                // Not every server lets an upload go on in the middle. The break is the reason then.
                if (!Wire.lost(known)) throw broke != null && SourceException.kind(known) == Kind.UNSUPPORTED ? broke : known;
                if (++tries >= TRIES) throw known;
                broke = known;
                for (Sent s : sent) {
                    if (s.piece != null) s.piece.drop();
                    s.piece = null;
                }
                Wire.quiet(feed);
                feed = null;
                Wire.pause(300L << tries, stop);
            }
        }
    }

    @Override
    public void commit() throws IOException {
        if (ended) throw new IOException("Closed");
        ended = true;
        boolean placed = false;
        try {
            push();
            if (count < size) throw NetSource.cut(path);
            settle(0, true);
            Wire.quiet(feed);
            feed = null;
            door.place();
            placed = true;
        } catch (IOException e) {
            throw door.explain(e);
        } finally {
            end(placed);
        }
    }

    @Override
    public void close() {
        if (ended) return;
        ended = true;
        end(false);
    }

    private void end(boolean placed) {
        for (Sent s : sent) if (s.piece != null) s.piece.drop();
        sent.clear();
        free.clear();
        bytes = null;
        Wire.quiet(feed);
        feed = null;
        if (!placed) door.discard();
    }
}
