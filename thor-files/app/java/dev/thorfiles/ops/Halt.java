package dev.thorfiles.ops;

import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Stops and pauses one piece of work, also from another thread and while a call to a source hangs. */
public final class Halt {
    private boolean stopped, paused;
    private final Set<Call> calls = new HashSet<>();

    public void stop() {
        List<Call> open;
        synchronized (this) {
            stopped = true;
            open = new ArrayList<>(calls);
            notifyAll();
        }
        for (Call c : open) c.end();
    }

    public synchronized void pause(boolean on) {
        paused = on;
        notifyAll();
    }

    public synchronized boolean stopped() {
        return stopped;
    }

    public synchronized boolean paused() {
        return paused;
    }

    /** Goes on at once, waits while the work is paused, or ends it. */
    public synchronized void rest() throws StoppedException {
        while (paused && !stopped) pauseFor(0);
        if (stopped) throw new StoppedException();
    }

    /** Waits this long, or until somebody calls wake(). */
    public synchronized void sleep(long ms) throws StoppedException {
        if (!stopped) pauseFor(ms);
        if (stopped) throw new StoppedException();
    }

    public synchronized void wake() {
        notifyAll();
    }

    private void pauseFor(long ms) {
        try {
            wait(ms);
        } catch (InterruptedException e) {
            stopped = true;
        }
    }

    /** One call to a source. What it leaves behind for a stop is forgotten when it ends, so that a hundred thousand files don't pile up. */
    public Call call() {
        Call c = new Call();
        synchronized (this) {
            calls.add(c);
        }
        return c;
    }

    public final class Call implements Stop, Closeable {
        private final List<Runnable> closers = new ArrayList<>(2);

        @Override
        public boolean stopped() {
            return Halt.this.stopped();
        }

        @Override
        public void onStop(Runnable close) {
            synchronized (closers) {
                closers.add(close);
            }
            if (stopped()) end();
        }

        @Override
        public void forget(Runnable close) {
            synchronized (closers) {
                closers.remove(close);
            }
        }

        private void end() {
            List<Runnable> now;
            synchronized (closers) {
                now = new ArrayList<>(closers);
                closers.clear();
            }
            for (Runnable r : now) {
                try {
                    r.run();
                } catch (RuntimeException ignored) {
                    // The others still have to be closed.
                }
            }
        }

        @Override
        public void close() {
            synchronized (Halt.this) {
                calls.remove(this);
            }
        }
    }
}
