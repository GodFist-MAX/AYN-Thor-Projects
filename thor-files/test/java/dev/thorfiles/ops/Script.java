package dev.thorfiles.ops;

import java.util.HashMap;
import java.util.Map;

/** What goes wrong in a test, and when. Each call to a {@link MemorySource} passes several points, and each point has a number. */
final class Script {
    /** The app ends in the middle of something. Nothing in the app may catch it and go on. */
    static final class Crash extends Error {
        Crash() {
            super("the app ends here", null, false, false);
        }
    }

    private final Map<Integer, Runnable> events = new HashMap<>();
    /** In which life of the app a thread began, or the one that started it. It doesn't live on in the next one. */
    private final ThreadLocal<Integer> born = new InheritableThreadLocal<>();
    private int points, crashAt = -1, life;
    private boolean dead;
    private Runnable onCrash = () -> { };

    Script() {
        born.set(life);
    }

    /** Ends the app at this point. What is on disk at that moment is all that is left of it. */
    synchronized void crash(int at, Runnable then) {
        crashAt = at;
        onCrash = then;
    }

    /** Ends the app at this moment, wherever it is. */
    synchronized void end(Runnable then) {
        if (dead) return;
        dead = true;
        then.run();
    }

    synchronized void at(int point, Runnable event) {
        events.put(point, event);
    }

    synchronized int points() {
        return points;
    }

    synchronized boolean dead() {
        return dead;
    }

    /** The app starts again, and the points are counted from there. */
    synchronized void revive() {
        life++;
        born.set(life);
        dead = false;
        crashAt = -1;
        points = 0;
        events.clear();
    }

    void pass() {
        Runnable event;
        synchronized (this) {
            if (born.get() == null) born.set(life);
            if (dead || born.get() != life) throw new Crash();
            points++;
            if (points == crashAt) {
                dead = true;
                onCrash.run();
                throw new Crash();
            }
            event = events.remove(points);
        }
        if (event != null) event.run();
    }
}
