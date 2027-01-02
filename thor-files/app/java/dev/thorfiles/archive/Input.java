package dev.thorfiles.archive;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Reads a file once from its start to its end, also over a connection that is gone for a moment now and then. */
final class Input {
    /** So long it waits before each new try, in milliseconds. */
    static final int[] PAUSES = {1000, 4000, 12_000};

    private final FileSource source;
    private final String path;
    private final Packer.Access access;
    private final Stop stop;
    private SeekableByteChannel in;
    private long at;
    private int last;
    /** The size when it was opened. What is written to the file later doesn't count. -1 if nobody knows. */
    final long size;

    Input(FileSource source, String path, Packer.Access access, Stop stop) throws IOException {
        this.source = source;
        this.path = path;
        this.access = access;
        this.stop = stop;
        SeekableByteChannel first;
        try {
            first = open();
        } catch (SourceException e) {
            if (e.kind != SourceException.Kind.OFFLINE) throw e;
            first = again(e);
        }
        in = first;
        size = first.size();
    }

    /** At the end everything that counts has been read, so nothing that goes wrong now matters. */
    void shut() {
        try {
            in.close();
        } catch (IOException ignored) {
            // See above.
        }
    }

    private SeekableByteChannel open() throws IOException {
        return access.get(source, () -> source.open(path, stop), stop);
    }

    /** Fills the piece, unless the file ends before. Returns how many bytes came. */
    int read(byte[] b, int off, int len) throws IOException {
        last = 0;
        if (size >= 0) len = (int) Math.min(len, size - at);
        ByteBuffer to = ByteBuffer.wrap(b, off, len);
        while (last < len) {
            stop.check();
            try {
                int n = in.read(to);
                if (n < 0) break;
                last += n;
                at += n;
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.OFFLINE) throw e;
                in = again(e);
                // What came right before the connection broke comes once more.
                to.position(off + last);
            }
        }
        return last;
    }

    /** How many bytes came with the last call, also if it threw. */
    int last() {
        return last;
    }

    private SeekableByteChannel again(SourceException why) throws IOException {
        if (in != null) shut();
        for (int pause : PAUSES) {
            rest(pause);
            SeekableByteChannel next = null;
            try {
                next = open();
                if (in != null && next.size() != size) throw Fail.damaged("This file was changed while it was read.");
                next.position(at);
                return next;
            } catch (SourceException e) {
                if (next != null) next.close();
                if (e.kind != SourceException.Kind.OFFLINE) throw e;
            }
        }
        throw why;
    }

    private void rest(int milliseconds) throws StoppedException {
        CountDownLatch woken = new CountDownLatch(1);
        Runnable wake = woken::countDown;
        stop.onStop(wake);
        try {
            woken.await(milliseconds, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            stop.forget(wake);
        }
        stop.check();
    }
}
