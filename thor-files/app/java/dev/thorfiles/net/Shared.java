package dev.thorfiles.net;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;
import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** One connection for everybody, for protocols that do many things at once on it. Opened when needed, closed when idle. */
final class Shared<C extends Closeable> implements Closeable {
    private static final int FRESH = 5_000;

    private final Pool.Maker<C> maker;
    private C current;
    private int users;
    private long since;
    private boolean making;
    private boolean sweeping;
    private boolean closed;

    Shared(Pool.Maker<C> maker) {
        this.maker = maker;
    }

    C take(Stop stop) throws IOException {
        C old;
        synchronized (this) {
            while (true) {
                stop.check();
                if (closed) throw new SourceException(Kind.OFFLINE, "This server was removed.");
                if (!making) break;
                try {
                    wait(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StoppedException();
                }
            }
            if (current != null && (users > 0 || age() < FRESH)) {
                users++;
                return current;
            }
            making = true;
            old = current;
        }
        C c = null;
        try {
            if (old != null && Wire.away(() -> maker.alive(old), stop)) {
                c = old;
            } else {
                if (old != null) drop(old);
                c = maker.make(stop);
            }
        } finally {
            synchronized (this) {
                making = false;
                notifyAll();
                if (c != null && !closed) {
                    if (current != c) users = 0;
                    current = c;
                    users++;
                }
            }
        }
        if (!closed) return c;
        Wire.quiet(c);
        throw new SourceException(Kind.OFFLINE, "This server was removed.");
    }

    private long age() {
        return (System.nanoTime() - since) / 1_000_000;
    }

    synchronized void give(C c) {
        if (c != current || users == 0 || --users > 0) return;
        since = System.nanoTime();
        if (!sweeping) watch(Pool.REST);
    }

    /** Nobody gets this connection any more. Those who still use it notice that it has ended. */
    void drop(C c) {
        synchronized (this) {
            if (c == current) {
                current = null;
                users = 0;
            }
        }
        Wire.quiet(c);
    }

    private void watch(long millis) {
        sweeping = true;
        Pool.CLOCK.schedule(this::sweep, millis, TimeUnit.MILLISECONDS);
    }

    private void sweep() {
        C old = null;
        synchronized (this) {
            sweeping = false;
            if (current == null || users > 0 || making) return;
            long left = Pool.REST - age();
            if (left > 0) {
                watch(left + 50);
                return;
            }
            old = current;
            current = null;
        }
        C c = old;
        Wire.WORK.execute(() -> Wire.quiet(c));
    }

    synchronized int open() {
        return current == null ? 0 : 1;
    }

    @Override
    public void close() {
        C c;
        synchronized (this) {
            closed = true;
            c = current;
            current = null;
            users = 0;
            notifyAll();
        }
        if (c != null) Wire.WORK.execute(() -> Wire.quiet(c));
    }
}
