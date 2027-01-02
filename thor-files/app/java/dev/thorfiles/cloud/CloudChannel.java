package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads a file of a service from any position. Each request asks for a part of it. The parts start small, so that a jump
 * costs little, and grow while the file is read in order. If all of it was read in order, its checksum has to be right.
 */
final class CloudChannel implements SeekableByteChannel {
    private static final int BLOCK = 64 << 10, KEPT = 16;
    static final long FIRST = 512 << 10;
    private static final long MOST = 128 << 20;
    /** A gap up to this size is read and thrown away, because that is faster than a new request. */
    private static final long GAP = 256 << 10;

    private final Remote remote;
    private final Node file;
    private final Stop stop;
    private final long size;
    /** The blocks that were read last, by their number. */
    private final Map<Long, byte[]> blocks = new LinkedHashMap<Long, byte[]>(KEPT * 2, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, byte[]> eldest) {
            return size() > KEPT;
        }
    };

    /** The whole content, if it is here already. */
    private byte[] whole;
    private long position;
    private boolean closed;

    private Reply reply;
    /** Where the open request is now and where it ends. */
    private long at, end;
    private long part = FIRST;

    /** Adds up the file as long as it is read in order from its start. Null if it isn't, or if nothing is there to compare it with. */
    private MessageDigest digest;
    private long added;

    CloudChannel(Remote remote, Node file, Stop stop) throws IOException {
        this.remote = remote;
        this.file = file;
        this.stop = stop;
        whole = file.size < 0 ? load() : null;
        size = whole == null ? file.size : whole.length;
    }

    /** Reads a file of up to {@link #FIRST} bytes at once, and fails right away if it isn't the same one any more. */
    CloudChannel loaded() throws IOException {
        byte[] all = new byte[(int) size];
        ByteBuffer b = ByteBuffer.wrap(all);
        while (b.hasRemaining()) if (read(b) < 0) throw new IllegalStateException();
        shut();
        blocks.clear();
        whole = all;
        position = 0;
        return this;
    }

    /** A document of Google's own has no size before it is there, and the service can't give out parts of it. */
    private byte[] load() throws IOException {
        try (Reply r = remote.read(file, 0, MOST, stop)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] b = new byte[BLOCK];
            for (int n; (n = r.read(b, 0, b.length)) >= 0; ) {
                all.write(b, 0, n);
                if (all.size() > MOST) throw remote.no(Kind.TOO_BIG, file.name);
            }
            return all.toByteArray();
        } catch (SourceException | StoppedException e) {
            throw e;
        } catch (IOException e) {
            throw remote.api.offline(e);
        }
    }

    @Override
    public int read(ByteBuffer to) throws IOException {
        if (closed) throw new ClosedChannelException();
        if (position >= size) return -1;
        if (!to.hasRemaining()) return 0;
        byte[] b = whole != null ? whole : block(position / BLOCK);
        int from = (int) (whole != null ? position : position % BLOCK), n = Math.min(to.remaining(), b.length - from);
        to.put(b, from, n);
        position += n;
        return n;
    }

    private byte[] block(long number) throws IOException {
        byte[] b = blocks.get(number);
        if (b != null) return b;
        long from = number * BLOCK;
        b = new byte[(int) Math.min(BLOCK, size - from)];
        stop.check();
        for (int got = 0, empty = 0; got < b.length; ) {
            if (reply == null || from + got < at || from + got - at > GAP || from + got >= end) open(from + got);
            try {
                while (at < from + got) skip(from + got);
                int n = reply.read(b, got, (int) Math.min(b.length - got, end - at));
                if (n < 0) throw new IOException("the answer is too short");
                got += n;
                at += n;
                empty = 0;
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                // Each new request waits for the connection by itself. One that never brings anything has to end.
                shut();
                if (++empty > 5) throw remote.api.offline(e);
                Api.sleep(Api.pause << empty, stop);
            }
        }
        add(from, b);
        blocks.put(number, b);
        return b;
    }

    private void skip(long to) throws IOException {
        int n = reply.read(new byte[BLOCK], 0, (int) Math.min(BLOCK, to - at));
        if (n < 0) throw new IOException("the answer is too short");
        at += n;
    }

    private void open(long from) throws IOException {
        // A request that ended where this one starts means that the file is read in order.
        part = from == end && from > 0 ? Math.min(MOST, part * 4) : FIRST;
        shut();
        long to = Math.min(size, from + part);
        // A small rest comes along.
        if (size - to < BLOCK) to = size;
        reply = remote.read(file, from, to, stop);
        boolean whole = reply.status == 200;
        String range = reply.header("Content-Range");
        long now = whole ? reply.length() : Json.toNumber(range.substring(range.lastIndexOf('/') + 1), size);
        if (now >= 0 && now != size) {
            shut();
            throw new SourceException(Kind.DAMAGED, "“" + file.name + "” has changed in the meantime. Open it again.");
        }
        at = whole ? 0 : from;
        end = whole ? size : to;
    }

    private void shut() {
        if (reply != null) reply.close();
        reply = null;
    }

    private void add(long from, byte[] b) throws IOException {
        if (from == 0 && added == 0 && remote.sumKind(file) != null) digest = Sum.digest(remote.sumKind(file));
        if (digest == null || from != added) return;
        digest.update(b);
        added += b.length;
        if (added < size) return;
        Sum sum = remote.sum(file, stop);
        boolean right = sum == null || sum.fits(digest);
        digest = null;
        if (!right) throw new SourceException(Kind.DAMAGED, "“" + file.name + "” arrived damaged. Try it again.");
    }

    @Override
    public long position() throws ClosedChannelException {
        if (closed) throw new ClosedChannelException();
        return position;
    }

    @Override
    public SeekableByteChannel position(long to) throws ClosedChannelException {
        if (closed) throw new ClosedChannelException();
        if (to < 0) throw new IllegalArgumentException("position " + to);
        position = to;
        return this;
    }

    @Override
    public long size() throws ClosedChannelException {
        if (closed) throw new ClosedChannelException();
        return size;
    }

    @Override
    public int write(ByteBuffer from) {
        throw new NonWritableChannelException();
    }

    @Override
    public SeekableByteChannel truncate(long to) {
        throw new NonWritableChannelException();
    }

    @Override
    public boolean isOpen() {
        return !closed;
    }

    @Override
    public void close() {
        closed = true;
        shut();
        blocks.clear();
    }
}
