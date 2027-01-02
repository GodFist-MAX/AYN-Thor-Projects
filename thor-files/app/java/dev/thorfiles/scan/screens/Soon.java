package dev.thorfiles.scan.screens;

import android.os.SystemClock;

import dev.thorfiles.ui.Work;

import java.util.concurrent.atomic.AtomicBoolean;

/** Hands news from any thread on to the main thread, and leaves that most of its time for the user. */
final class Soon {
    private static final long LEAST = 100;

    private final Runnable run;
    private final AtomicBoolean waits = new AtomicBoolean();
    private long next;

    Soon(Runnable run) {
        this.run = run;
    }

    void poke() {
        if (!waits.getAndSet(true)) Work.main(() -> Work.later(Math.max(0, next - SystemClock.uptimeMillis()), this::go));
    }

    private void go() {
        waits.set(false);
        long began = SystemClock.uptimeMillis();
        run.run();
        long end = SystemClock.uptimeMillis();
        next = end + Math.max(LEAST, 8 * (end - began));
    }
}
