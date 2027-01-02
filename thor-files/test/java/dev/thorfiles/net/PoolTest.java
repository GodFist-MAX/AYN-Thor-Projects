package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Who gets one of the few connections that a server takes, so that nobody waits forever. */
public final class PoolTest {
    private interface Line extends Closeable {}

    /** A server that takes so many connections and no more. */
    private static final class Maker implements Pool.Maker<Line> {
        private int left;
        int asked;

        Maker(int left) {
            this.left = left;
        }

        @Override
        public synchronized Line make(Stop stop) throws IOException {
            asked++;
            if (left == 0) throw new Pool.Full();
            left--;
            return () -> let(1);
        }

        synchronized void let(int more) {
            left += more;
        }

        @Override
        public boolean alive(Line line) {
            return true;
        }
    }

    private interface Call {
        Line run() throws IOException;
    }

    private static CompletableFuture<Line> later(Call call) {
        CompletableFuture<Line> f = new CompletableFuture<>();
        new Thread(() -> {
            try {
                f.complete(call.run());
            } catch (Throwable e) {
                f.completeExceptionally(e);
            }
        }).start();
        return f;
    }

    private static void waits(CompletableFuture<Line> f) throws Exception {
        try {
            f.get(300, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return;
        }
        that(false, "It had to wait");
    }

    @Test
    public void writersLeaveOneForTheOthers() throws Exception {
        try (Pool<Line> p = new Pool<>(4, new Maker(9))) {
            Line a = p.takeToWrite(Stop.NEVER);
            CompletableFuture<Line> second = later(() -> p.takeToWrite(Stop.NEVER));
            // Nobody knows yet whether the server takes another connection for those who write.
            waits(second);
            that(!p.wanted(), "No reader can help a writer that waits for another writer");
            p.give(p.take(Stop.NEVER));
            second.get(1, TimeUnit.SECONDS);
            p.takeToWrite(Stop.NEVER);
            same(4, p.open(), "connections");
            CompletableFuture<Line> fourth = later(() -> p.takeToWrite(Stop.NEVER));
            waits(fourth);
            p.give(p.take(Stop.NEVER));
            waits(fourth);
            p.give(a);
            fourth.get(1, TimeUnit.SECONDS);
            same(4, p.open(), "connections");
        }
    }

    /** What happened with ProFTPD: a second upload got the last connection, and then neither could read on. */
    @Test
    public void twoCopiesWithTwoConnections() throws Exception {
        Maker m = new Maker(2);
        try (Pool<Line> p = new Pool<>(4, m)) {
            CompletableFuture<?>[] all = new CompletableFuture<?>[3];
            for (int i = 0; i < all.length; i++) {
                all[i] = later(() -> {
                    Line to = null;
                    for (int n = 0; n < 20; n++) {
                        p.give(p.take(Stop.NEVER));
                        to = p.takeToWrite(Stop.NEVER);
                        Line from = p.take(Stop.NEVER);
                        Wire.pause(2, Stop.NEVER);
                        p.give(from);
                        // With TLS 1.3, a connection is used up after an upload.
                        if (n % 2 == 0) p.give(to);
                        else p.drop(to);
                    }
                    return to;
                });
            }
            CompletableFuture.allOf(all).get(20, TimeUnit.SECONDS);
        }
    }

    @Test
    public void aServerThatTakesFewerThanWanted() throws Exception {
        try (Pool<Line> p = new Pool<>(4, new Maker(2))) {
            Line a = p.takeToWrite(Stop.NEVER), b = p.take(Stop.NEVER);
            CompletableFuture<Line> third = later(() -> p.take(Stop.NEVER));
            waits(third);
            that(p.wanted(), "The next free one is enough");
            CompletableFuture<Line> writer = later(() -> p.takeToWrite(Stop.NEVER));
            p.give(b);
            third.get(1, TimeUnit.SECONDS);
            waits(writer);
            p.drop(a);
            writer.get(1, TimeUnit.SECONDS);
        }
    }

    @Test
    public void aServerThatNoticesTheEndOfAConnectionLate() throws Exception {
        Maker m = new Maker(0);
        try (Pool<Line> p = new Pool<>(4, m)) {
            CompletableFuture<Line> first = later(() -> p.take(Stop.NEVER));
            waits(first);
            m.let(1);
            p.give(first.get(2, TimeUnit.SECONDS));
        }
        m = new Maker(0);
        try (Pool<Line> p = new Pool<>(4, m)) {
            fails(Pool.Full.class, () -> p.take(Stop.NEVER));
            same(5, m.asked, "tries");
        }
    }

    @Test
    public void aServerThatTakesMoreAgain() throws Exception {
        Maker m = new Maker(1);
        try (Pool<Line> p = new Pool<>(3, m)) {
            p.takeToWrite(Stop.NEVER);
            CompletableFuture<Line> reader = later(() -> p.take(Stop.NEVER)), writer = later(() -> p.takeToWrite(Stop.NEVER));
            waits(reader);
            waits(writer);
            m.let(5);
            reader.get(8, TimeUnit.SECONDS);
            writer.get(8, TimeUnit.SECONDS);
        }
    }

    @Test
    public void onlyOneConnection() throws Exception {
        try (Pool<Line> p = new Pool<>(1, new Maker(1))) {
            Line a = p.takeToWrite(Stop.NEVER);
            CompletableFuture<Line> second = later(() -> p.take(Stop.NEVER));
            waits(second);
            p.give(a);
            p.give(second.get(1, TimeUnit.SECONDS));
            p.takeToWrite(Stop.NEVER);
        }
    }

    /** A file in which every byte follows from its place. */
    private static final class File implements StreamChannel.Feed {
        static final int SIZE = 3_000_000;
        private final Pool<Line> pool;
        int parts;

        File(Pool<Line> pool) {
            this.pool = pool;
        }

        static byte at(long position) {
            return (byte) (position * 31 >> 7);
        }

        @Override
        public StreamChannel.Part from(long position, boolean jumped) throws IOException {
            Line line = pool.take(Stop.NEVER);
            parts++;
            InputStream in = new InputStream() {
                private long now = position;

                @Override
                public int read() {
                    return at(now++) & 255;
                }

                @Override
                public int read(byte[] b, int from, int length) {
                    int n = Math.min(length, 5000);
                    for (int i = 0; i < n; i++) b[from + i] = at(now++);
                    return n;
                }
            };
            return new StreamChannel.Part(in, position, SIZE) {
                @Override
                void finish() {
                    pool.give(line);
                }

                @Override
                void leave() {
                    pool.give(line);
                }

                @Override
                void cut() {}
            };
        }

        @Override
        public void same() {}

        @Override
        public IOException explain(IOException e) {
            return e;
        }

        StreamChannel open() {
            return new StreamChannel(this, pool, SIZE, Stop.NEVER);
        }
    }

    private static boolean read(StreamChannel c) throws IOException {
        long from = c.position();
        ByteBuffer b = ByteBuffer.allocate(70_000);
        int n = c.read(b);
        for (int i = 0; i < n; i++) if (b.get(i) != File.at(from + i)) throw new IOException("Wrong at " + (from + i));
        return n >= 0;
    }

    @Test
    public void aReaderThatRestsLetsOthersGoOn() throws Exception {
        try (Pool<Line> p = new Pool<>(1, new Maker(1))) {
            File one = new File(p), two = new File(p);
            StreamChannel a = one.open(), b = two.open();
            long start = System.nanoTime();
            for (int i = 0; i < 4; i++) that(read(a) && read(b), "more");
            that(System.nanoTime() - start < 4_000_000_000L, "It takes too long");
            that(one.parts > 1 && two.parts > 1, "They share the connection");
            while (read(a)) continue;
            while (read(b)) continue;
        }
    }

    @Test
    public void aBusyReaderTakesTurns() throws Exception {
        try (Pool<Line> p = new Pool<>(1, new Maker(1))) {
            File one = new File(p);
            StreamChannel a = one.open();
            read(a);
            CompletableFuture<Line> other = later(() -> {
                Line line = p.take(Stop.NEVER);
                p.give(line);
                return line;
            });
            for (int i = 0; i < 200 && !other.isDone(); i++) {
                that(read(a), "more");
                Thread.sleep(10);
            }
            that(other.isDone(), "Nobody else got the connection");
            while (read(a)) continue;
            same(2, one.parts, "parts");
        }
    }
}
