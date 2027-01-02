package dev.thorfiles.fs;

import java.util.ArrayList;
import java.util.List;

/** A {@link Stop} with the button to it. */
public final class StopSwitch implements Stop {
    private final List<Runnable> closers = new ArrayList<>();
    private volatile boolean stopped;

    public void stop() {
        List<Runnable> run;
        synchronized (closers) {
            if (stopped) return;
            stopped = true;
            run = new ArrayList<>(closers);
            closers.clear();
        }
        for (Runnable r : run) r.run();
    }

    @Override
    public boolean stopped() {
        return stopped;
    }

    @Override
    public void onStop(Runnable close) {
        synchronized (closers) {
            if (!stopped) {
                closers.add(close);
                return;
            }
        }
        close.run();
    }

    @Override
    public void forget(Runnable close) {
        synchronized (closers) {
            closers.remove(close);
        }
    }
}
