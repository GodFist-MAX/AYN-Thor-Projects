package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The connections to one server. Opens one only when somebody needs it, and closes those that nobody uses. */
final class Pool<C extends Closeable> implements Closeable {
    interface Maker<C> {
        C make(Stop stop) throws IOException;

        /** Whether a connection that rested for a while still works. May ask the server. */
        boolean alive(C c);
    }

    /** The server takes no more connections. */
    static final class Full extends SourceException {
        Full() {
            super(Kind.OFFLINE, "The server takes no more connections at the moment.");
        }
    }

    private static final class Resting<C> {
        final C c;
        private final long from = System.nanoTime();

        Resting(C c) {
            this.c = c;
        }

        long millis() {
            return since(from);
        }
    }

    static final int REST = 45_000;
    private static final int WAIT = 30_000;
    private static final int FRESH = 2_000;
    /** A server that took no more connections is asked again after this time, because others may have gone. */
    private static final int AGAIN = 5_000;
    /** For so long it may not know yet that one of ours is gone. */
    private static final int LATE = 2_000;

    /** Closes what rests too long. The thread ends when there is nothing to watch. */
    static final ScheduledThreadPoolExecutor CLOCK = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "net-clock");
        t.setDaemon(true);
        return t;
    });

    static {
        CLOCK.setKeepAliveTime(5, TimeUnit.SECONDS);
        CLOCK.allowCoreThreadTimeOut(true);
        CLOCK.setRemoveOnCancelPolicy(true);
    }

    private final Maker<C> maker;
    private final Deque<Resting<C>> resting = new ArrayDeque<>();
    private final Set<C> busy = new HashSet<>();
    /** Those of them that write a file. */
    private final Set<C> writing = new HashSet<>();
    private int open;
    private int writers;
    private final int most;
    private int limit;
    private long refused;
    private long dropped;
    private long freed = System.nanoTime();
    private volatile long moved = freed;
    private volatile int waiting;
    private boolean closed;
    private boolean sweeping;

    Pool(int limit, Maker<C> maker) {
        this.limit = most = limit;
        this.maker = maker;
    }

    /** A connection for a command, a list or a file that is read. */
    C take(Stop stop) throws IOException {
        return take(false, stop);
    }

    /**
     * A connection for a file that is written. It comes back only when the file is done, and until then whoever writes
     * may need a second one, to read from this server or to look something up. If all of them held one and waited for
     * another, nothing would ever go on. So a second file is only written at the same time when one more connection is
     * there besides. What the server would take isn't enough for that, because nobody knows it.
     */
    C takeToWrite(Stop stop) throws IOException {
        return take(true, stop);
    }

    private C take(boolean writes, Stop stop) throws IOException {
        long start = System.nanoTime();
        int tries = 0;
        while (true) {
            stop.check();
            Resting<C> r;
            synchronized (this) {
                if (closed) throw new SourceException(Kind.OFFLINE, "This server was removed.");
                int spare = busy.size() + resting.size() - writing.size();
                boolean first = !writes || writers == 0, next = first || spare > 1;
                r = next ? resting.pollFirst() : null;
                if (r == null && (open >= limit || !first && spare == 0)) {
                    if (open >= limit && limit < most && since(refused) > AGAIN) limit++;
                    else await(next, writes, start);
                    continue;
                }
                if (writes) writers++;
                if (r == null) {
                    open++;
                } else {
                    busy.add(r.c);
                    if (writes) writing.add(r.c);
                }
            }
            if (r != null) {
                if (r.millis() < FRESH || maker.alive(r.c)) return r.c;
                drop(r.c);
                continue;
            }
            C c;
            try {
                c = maker.make(stop);
            } catch (IOException | RuntimeException e) {
                synchronized (this) {
                    open--;
                    if (writes) writers--;
                    notifyAll();
                    if (!(e instanceof Full)) throw e;
                    if (++tries == 5 || open > 0 && since(dropped) > LATE) {
                        if (open == 0) throw e;
                        limit = open;
                        refused = System.nanoTime();
                        continue;
                    }
                }
                Wire.pause(100L << tries, stop);
                continue;
            }
            synchronized (this) {
                busy.add(c);
                if (writes) writing.add(c);
                if (!closed) return c;
            }
            drop(c);
        }
    }

    /**
     * Waits for half a minute, and longer as long as connections change hands. A writer also waits while another one is
     * busy with a big file.
     *
     * @param next whether the next free connection is enough, or a writer has to finish first
     */
    private void await(boolean next, boolean writes, long start) throws IOException {
        long idle = Math.min(since(start), since(freed));
        if (writes) idle = Math.min(idle, since(moved));
        long left = WAIT - idle;
        if (left <= 0) throw new Full();
        if (next) waiting++;
        try {
            wait(Math.min(left, 250));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            if (next) waiting--;
        }
    }

    private static long since(long time) {
        return (System.nanoTime() - time) / 1_000_000;
    }

    /** Whether somebody waits for a connection. Whoever reads a file then goes on over the next free one. */
    boolean wanted() {
        return waiting > 0;
    }

    /** A piece of a file went over one of the connections. */
    void moved() {
        moved = System.nanoTime();
    }

    private boolean release(C c) {
        if (!busy.remove(c)) return false;
        if (writing.remove(c)) writers--;
        freed = System.nanoTime();
        return true;
    }

    /** Gives back a connection that is ready for the next command. */
    void give(C c) {
        synchronized (this) {
            if (!release(c)) return;
            if (!closed) {
                resting.addFirst(new Resting<>(c));
                notifyAll();
                if (!sweeping) {
                    sweeping = true;
                    CLOCK.schedule(this::sweep, REST, TimeUnit.MILLISECONDS);
                }
                return;
            }
            open--;
        }
        Wire.quiet(c);
    }

    /** Closes a connection that can't be used any more. */
    void drop(C c) {
        synchronized (this) {
            if (!release(c)) return;
            open--;
            dropped = System.nanoTime();
            notifyAll();
        }
        Wire.quiet(c);
    }

    private void sweep() {
        List<C> old = new ArrayList<>();
        synchronized (this) {
            sweeping = false;
            while (!resting.isEmpty() && resting.peekLast().millis() >= REST - 100) {
                old.add(resting.pollLast().c);
                open--;
            }
            if (!resting.isEmpty()) {
                sweeping = true;
                CLOCK.schedule(this::sweep, Math.max(100, REST - resting.peekLast().millis()), TimeUnit.MILLISECONDS);
            }
            notifyAll();
        }
        for (C c : old) Wire.WORK.execute(() -> Wire.quiet(c));
    }

    synchronized int open() {
        return open;
    }

    /** Whether there is a connection that was really made, and not only tried. */
    synchronized boolean some() {
        return !busy.isEmpty() || !resting.isEmpty();
    }

    @Override
    public void close() {
        List<C> all = new ArrayList<>();
        synchronized (this) {
            closed = true;
            for (Resting<C> r : resting) all.add(r.c);
            all.addAll(busy);
            open -= resting.size() + busy.size();
            writers -= writing.size();
            resting.clear();
            busy.clear();
            writing.clear();
            notifyAll();
        }
        for (C c : all) Wire.WORK.execute(() -> Wire.quiet(c));
    }
}
