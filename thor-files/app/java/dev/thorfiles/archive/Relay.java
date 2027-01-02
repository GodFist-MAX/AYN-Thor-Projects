package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.List;

/** A channel that is used again belongs to another task then. This passes on the stop of the task that has it now. */
final class Relay implements Stop {
    private final List<Runnable> closes = new ArrayList<>();
    private final Runnable fire = this::fire;
    private volatile Stop now = NEVER;

    Relay(Stop stop) {
        use(stop);
    }

    void use(Stop stop) {
        Stop before;
        synchronized (this) {
            before = now;
            now = stop;
        }
        if (before == stop) return;
        before.forget(fire);
        stop.onStop(fire);
    }

    private void fire() {
        List<Runnable> run;
        synchronized (this) {
            if (!stopped()) return;
            run = new ArrayList<>(closes);
        }
        for (Runnable r : run) r.run();
    }

    @Override
    public boolean stopped() {
        return now.stopped();
    }

    @Override
    public synchronized void onStop(Runnable close) {
        closes.add(close);
    }

    @Override
    public synchronized void forget(Runnable close) {
        closes.remove(close);
    }
}
