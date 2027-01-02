package dev.thorfiles.view;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.Iterator;
import java.util.LinkedHashMap;

/**
 * A file for the players: one thread of its own reads it, a little ahead of what was asked for, and any thread may ask.
 * {@link #close} ends a read that hangs. Whoever makes one holds the spot's source for as long as it is open.
 */
final class Feed implements Closeable {
    private static final int BLOCK = 256 << 10;
    /** So many tries when a connection breaks, with a pause that grows in between. */
    private static final int TRIES = 4;

    private final Spot spot;
    private final int ahead, most;
    private final StopSwitch stop = new StopSwitch();
    private final LinkedHashMap<Long, byte[]> blocks = new LinkedHashMap<>(16, 0.75f, true);
    private long size = -1, want = -1, last = -1;
    private IOException problem;
    private boolean closed;

    Feed(Spot spot) {
        this(spot, spot.source.can().contains(Can.FAR) ? 32 << 20 : 4 << 20);
    }

    /** ahead: so many bytes are read before anyone asks for them. */
    Feed(Spot spot, int ahead) {
        this.spot = spot;
        this.ahead = Math.max(1, ahead / BLOCK);
        most = this.ahead * 3 / 2 + 8;
        Thread t = new Thread(this::run, "feed");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        SeekableByteChannel in = null;
        int tries = 0;
        try {
            while (true) {
                long next;
                synchronized (this) {
                    while ((next = next()) < 0 && !closed) wait();
                    if (closed) return;
                }
                try {
                    if (in == null) {
                        in = spot.source.open(spot.path, stop);
                        long n = in.size();
                        synchronized (this) {
                            size = n;
                            notifyAll();
                            if (next * BLOCK >= size) {
                                want = -1;
                                continue;
                            }
                        }
                    }
                    byte[] b = new byte[(int) Math.min(BLOCK, size - next * BLOCK)];
                    in.position(next * BLOCK);
                    ByteBuffer to = ByteBuffer.wrap(b);
                    while (to.hasRemaining()) {
                        if (in.read(to) < 0) throw new SourceException(SourceException.Kind.DAMAGED, "The file is shorter than it was.");
                    }
                    tries = 0;
                    synchronized (this) {
                        blocks.put(next, b);
                        for (Iterator<Long> i = blocks.keySet().iterator(); blocks.size() > most && i.hasNext(); ) {
                            long k = i.next();
                            if (k != next && (k < last || k > last + ahead)) i.remove();
                        }
                        notifyAll();
                    }
                } catch (StoppedException e) {
                    return;
                } catch (IOException | RuntimeException x) {
                    IOException e = x instanceof IOException ? (IOException) x : new IOException(x);
                    shut(in);
                    in = null;
                    if (lasts(e) || ++tries >= TRIES) {
                        tries = 0;
                        synchronized (this) {
                            // Nobody gets this block. The next one who asks starts a new try.
                            problem = e;
                            want = -1;
                            notifyAll();
                            while (problem != null && !closed) wait();
                        }
                    } else {
                        synchronized (this) {
                            long until = System.nanoTime() + tries * tries * 300_000_000L, left;
                            while (!closed && (left = (until - System.nanoTime()) / 1_000_000) > 0) wait(left);
                        }
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            shut(in);
            close();
        }
    }

    /** Whether a new try can't help. */
    private static boolean lasts(IOException e) {
        return e instanceof SourceException && ((SourceException) e).kind != SourceException.Kind.OFFLINE;
    }

    private static void shut(SeekableByteChannel in) {
        try {
            if (in != null) in.close();
        } catch (IOException ignored) {
            // It was only read.
        }
    }

    /** The block to read next; -1 if nothing is missing. */
    private long next() {
        if (size < 0) return Math.max(0, want);
        if (want >= 0) return want;
        for (long k = Math.max(0, last); k <= last + ahead && k * BLOCK < size; k++) if (!blocks.containsKey(k)) return k;
        return -1;
    }

    /** Waits until the file is open. */
    synchronized long size() throws IOException {
        problem = null;
        notifyAll();
        while (size < 0) pause();
        return size;
    }

    /** At least one byte, or -1 at the end. */
    synchronized int read(long at, byte[] to, int offset, int n) throws IOException {
        size();
        if (at < 0 || at >= size) return -1;
        n = (int) Math.min(n, size - at);
        int done = 0;
        while (done < n) {
            long k = (at + done) / BLOCK;
            byte[] b = blocks.get(k);
            if (b == null) {
                if (done > 0) break;
                want = k;
                last = k;
                notifyAll();
                while ((b = blocks.get(k)) == null) {
                    if (want < 0) want = k;
                    pause();
                }
                want = -1;
            }
            if (last != k) {
                last = k;
                notifyAll();
            }
            int from = (int) (at + done - k * BLOCK), part = Math.min(n - done, b.length - from);
            System.arraycopy(b, from, to, offset + done, part);
            done += part;
        }
        return done;
    }

    private void pause() throws IOException {
        if (closed) throw new StoppedException();
        try {
            wait();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
        if (closed) throw new StoppedException();
        if (problem != null) throw problem;
    }

    /** What went wrong last, for the user; null if nothing did. */
    synchronized IOException problem() {
        return problem;
    }

    /** The file as it is listed, for its size and time. Blocks. */
    FileItem item() throws IOException {
        return spot.source.stat(spot.path, stop);
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            blocks.clear();
            notifyAll();
        }
        stop.stop();
    }
}
