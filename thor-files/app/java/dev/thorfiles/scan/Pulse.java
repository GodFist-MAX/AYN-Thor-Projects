package dev.thorfiles.scan;

/**
 * Does the same work again and again on a thread of its own: soon after each {@link #poke}, but then it rests. So a
 * thousand small news cost little more than one.
 */
final class Pulse {
    private final String name;
    private final long rest;
    private final Runnable work;
    /** When to work again, and until when it rests. */
    private long at = Long.MAX_VALUE, free;
    private boolean started, ended;
    private Runnable last;

    /** It rests for this long at least, in milliseconds, and for longer if the work takes long. */
    Pulse(String name, long rest, Runnable work) {
        this.name = name;
        this.rest = rest;
        this.work = work;
    }

    static long now() {
        return System.nanoTime() / 1_000_000;
    }

    /** There is something new, and it can wait for the end of the rest. */
    synchronized void poke() {
        wake(Math.max(free, 1));
    }

    /** It has to work again after this time. */
    synchronized void poke(long in) {
        wake(Math.max(free, now() + in));
    }

    /** Somebody waits for it. */
    synchronized void hurry() {
        wake(0);
    }

    /** Does this on the same thread, at once or after the work that it is at, and then nothing more. */
    synchronized void end(Runnable last) {
        if (ended) return;
        ended = true;
        this.last = last;
        wake(0);
    }

    private void wake(long when) {
        if (when >= at) return;
        at = when;
        if (!started) {
            started = true;
            Crew.thread(name, this::run).start();
        }
        notifyAll();
    }

    private void run() {
        while (true) {
            long began;
            synchronized (this) {
                while (!ended && at > (began = now())) {
                    try {
                        if (at == Long.MAX_VALUE) wait();
                        else wait(at - began);
                    } catch (InterruptedException e) {
                        // Nobody interrupts it. It ends with end().
                    }
                }
                if (ended) break;
                at = Long.MAX_VALUE;
            }
            began = now();
            work.run();
            synchronized (this) {
                long now = now();
                free = now + Math.max(rest, 2 * (now - began));
                if (at > 0 && at < free) at = free;
            }
        }
        last.run();
    }
}
