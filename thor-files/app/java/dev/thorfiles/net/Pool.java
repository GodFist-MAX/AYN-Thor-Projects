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
        Full(String message) {
            super(Kind.OFFLINE, message);
        }
    }

    private static final class Resting<C> {
        final C c;
        final long since = System.nanoTime();

        Resting(C c) {
            this.c = c;
        }

        long millis() {
            return (System.nanoTime() - since) / 1_000_000;
        }
    }

    static final int REST = 45_000;
    private static final int WAIT = 30_000;
    private static final int FRESH = 2_000;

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
    private int open;
    private int limit;
    private boolean closed;
    private boolean sweeping;

    Pool(int limit, Maker<C> maker) {
        this.limit = limit;
        this.maker = maker;
    }

    C take(Stop stop) throws IOException {
        long end = System.nanoTime() + WAIT * 1_000_000L;
        while (true) {
            stop.check();
            Resting<C> r;
            synchronized (this) {
                if (closed) throw new SourceException(Kind.OFFLINE, "This server was removed.");
                r = resting.pollFirst();
                if (r == null && open >= limit) {
                    long left = (end - System.nanoTime()) / 1_000_000;
                    if (left <= 0) throw new Full("The server takes no more connections at the moment.");
                    try {
                        wait(Math.min(left, 250));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new StoppedException();
                    }
                    continue;
                }
                if (r == null) open++;
                else busy.add(r.c);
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
                    notifyAll();
                    if (!(e instanceof Full) || open == 0) throw e;
                    limit = open;
                }
                continue;
            }
            synchronized (this) {
                busy.add(c);
                if (!closed) return c;
            }
            drop(c);
        }
    }

    /** Gives back a connection that is ready for the next command. */
    void give(C c) {
        synchronized (this) {
            if (!busy.remove(c)) return;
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
            if (!busy.remove(c)) return;
            open--;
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

    @Override
    public void close() {
        List<C> all = new ArrayList<>();
        synchronized (this) {
            closed = true;
            for (Resting<C> r : resting) all.add(r.c);
            all.addAll(busy);
            open -= resting.size() + busy.size();
            resting.clear();
            busy.clear();
            notifyAll();
        }
        for (C c : all) Wire.WORK.execute(() -> Wire.quiet(c));
    }
}
