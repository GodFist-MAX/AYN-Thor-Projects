package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.edit.MemorySource;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SeekableByteChannel;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class FeedTest {
    /** A file on a server whose connection breaks or hangs. */
    private static final class Shaky implements FileSource {
        final byte[] b;
        final AtomicInteger opened = new AtomicInteger(), closed = new AtomicInteger();
        final AtomicReference<Thread> thread = new AtomicReference<>();
        volatile int breaksAfter = -1;
        volatile boolean hangs, gone;
        int reads;

        Shaky(byte[] b) {
            this.b = b;
        }

        @Override
        public String id() {
            return "shaky";
        }

        @Override
        public Set<Can> can() {
            return Collections.emptySet();
        }

        @Override
        public FileItem stat(String path, Stop stop) {
            return FileItem.file(path, b.length, 0);
        }

        @Override
        public void list(String folder, Consumer<FileItem> out, Stop stop) {
        }

        private void mine() {
            if (!thread.compareAndSet(null, Thread.currentThread()) && thread.get() != Thread.currentThread()) throw new IllegalStateException("another thread");
        }

        @Override
        public SeekableByteChannel open(String path, Stop stop) throws IOException {
            mine();
            if (gone) throw new SourceException(SourceException.Kind.NOT_FOUND, "It isn't there.");
            opened.incrementAndGet();
            MemorySource.Channel in = new MemorySource.Channel(b, 50_000);
            Object hang = new Object();
            boolean[] shut = new boolean[1];
            stop.onStop(() -> {
                synchronized (hang) {
                    shut[0] = true;
                    hang.notifyAll();
                }
            });
            return new SeekableByteChannel() {
                @Override
                public int read(ByteBuffer to) throws IOException {
                    mine();
                    if (breaksAfter >= 0 && ++reads > breaksAfter) {
                        reads = 0;
                        throw new IOException("Connection reset");
                    }
                    synchronized (hang) {
                        while (hangs && !shut[0]) {
                            try {
                                hang.wait();
                            } catch (InterruptedException e) {
                                throw new IOException(e);
                            }
                        }
                        if (shut[0]) throw new ClosedChannelException();
                    }
                    return in.read(to);
                }

                @Override
                public int write(ByteBuffer from) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public long position() throws IOException {
                    return in.position();
                }

                @Override
                public SeekableByteChannel position(long at) throws IOException {
                    mine();
                    in.position(at);
                    return this;
                }

                @Override
                public long size() throws IOException {
                    return in.size();
                }

                @Override
                public SeekableByteChannel truncate(long size) {
                    throw new UnsupportedOperationException();
                }

                @Override
                public boolean isOpen() {
                    return true;
                }

                @Override
                public void close() {
                    mine();
                    closed.incrementAndGet();
                }
            };
        }

        @Override
        public FileSink write(String path, long size, boolean replace, Stop stop) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void makeFolder(String path, Stop stop) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void move(String from, String to, Stop stop) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean copyInside(String from, String to, Stop stop) {
            return false;
        }

        @Override
        public void delete(String path, Stop stop) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setTime(String path, long modified, Stop stop) {
        }

        @Override
        public Space space(String path, Stop stop) {
            return null;
        }

        @Override
        public Closeable watch(String folder, Runnable changed) {
            return null;
        }
    }

    private static byte[] bytes(int n) {
        byte[] b = new byte[n];
        new Random(n).nextBytes(b);
        return b;
    }

    private static void same(byte[] all, Feed f, long at, int n) throws IOException {
        byte[] got = new byte[n + 2];
        int done = 0;
        while (done < n) {
            int r = f.read(at + done, got, 1 + done, n - done);
            if (r < 0) break;
            Check.that(r > 0, "never nothing");
            done += r;
        }
        Check.same((int) Math.max(0, Math.min(n, all.length - at)), done);
        Check.that(Arrays.equals(Arrays.copyOfRange(all, (int) Math.min(at, all.length), (int) Math.min(at, all.length) + done), Arrays.copyOfRange(got, 1, 1 + done)), "the same bytes");
        Check.same(0, got[0] + got[done + 1]);
    }

    @Test
    public void anyPlace() throws IOException {
        byte[] b = bytes(7_000_001);
        Shaky s = new Shaky(b);
        try (Feed f = new Feed(new Spot(s, "/a"), 1 << 20)) {
            Check.same(7_000_001L, f.size());
            for (int at = 0; at < b.length; at += 65_536) same(b, f, at, 65_536);
            Random r = new Random(1);
            for (int i = 0; i < 300; i++) same(b, f, r.nextInt(b.length + 10), r.nextInt(600_000));
            // Two places in turn, as in a film whose sound lies far from its picture.
            for (int i = 0; i < 200; i++) same(b, f, (i % 2) * 5_000_000 + i * 2_000, 2_000);
            Check.same(-1, f.read(7_000_001, new byte[5], 0, 5));
            Check.same(-1, f.read(-1, new byte[5], 0, 5));
        }
        Check.same(1, s.opened.get());
    }

    @Test
    public void theConnectionBreaks() throws IOException {
        byte[] b = bytes(3_000_000);
        Shaky s = new Shaky(b);
        s.breaksAfter = 25;
        try (Feed f = new Feed(new Spot(s, "/a"), 1 << 20)) {
            for (int at = 0; at < b.length; at += 100_000) same(b, f, at, 100_000);
        }
        Check.that(s.opened.get() > 1, "opened again");
    }

    @Test
    public void nothingThere() throws IOException {
        Shaky s = new Shaky(bytes(1_000_000));
        s.gone = true;
        try (Feed f = new Feed(new Spot(s, "/a"), 1 << 20)) {
            Check.fails(SourceException.Kind.NOT_FOUND, f::size);
            Check.same("It isn't there.", f.problem().getMessage());
            Check.fails(SourceException.Kind.NOT_FOUND, () -> f.read(0, new byte[9], 0, 9));
            s.gone = false;
            Check.same(9, f.read(0, new byte[9], 0, 9));
            Check.same(null, f.problem());
        }
    }

    @Test
    public void closingEndsAReadThatHangs() throws Exception {
        Shaky s = new Shaky(bytes(3_000_000));
        Feed f = new Feed(new Spot(s, "/a"), 1 << 20);
        Check.same(100, f.read(0, new byte[100], 0, 100));
        s.hangs = true;
        AtomicReference<Throwable> end = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                for (int at = 0; at < 3_000_000; at += 1000) f.read(at, new byte[1000], 0, 1000);
            } catch (IOException e) {
                end.set(e);
            }
        });
        t.start();
        Thread.sleep(100);
        Check.that(t.isAlive(), "it waits");
        f.close();
        t.join(5000);
        Check.that(end.get() instanceof StoppedException, "" + end.get());
        for (int i = 0; i < 100 && s.closed.get() < s.opened.get(); i++) Thread.sleep(20);
        Check.same(s.opened.get(), s.closed.get());
    }

    @Test
    public void empty() throws IOException {
        try (Feed f = new Feed(new Spot(new Shaky(new byte[0]), "/a"), 1 << 20)) {
            Check.same(0L, f.size());
            Check.same(-1, f.read(0, new byte[5], 0, 5));
        }
    }
}
