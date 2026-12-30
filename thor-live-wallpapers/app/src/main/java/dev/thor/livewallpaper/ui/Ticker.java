package dev.thor.livewallpaper.ui;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import dev.thor.lkd.FrameClock;

/**
 * The one timer behind everything that moves in the picker, on both screens.
 *
 * <p>It wakes at most 12 times a second and sleeps in between. When it is paused, or when nothing on
 * screen moves, no wake-up is queued at all.
 */
public final class Ticker {
    /** Whole milliseconds, like the handler's sleeps. A fraction would wake it twice for every step. */
    static final int PERIOD_MS = 84;

    /** The screens this drives. */
    public interface Scene {
        /** False lets the timer stop until the next {@link #wake()}. */
        boolean moves();

        void onTick(long elapsedNs);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FrameClock clock = new FrameClock();
    private final Runnable tick = this::onTick;
    private final Scene scene;
    private boolean running;
    private boolean queued;

    public Ticker(Scene scene) {
        this.scene = scene;
        clock.reset(now());
        clock.pause(now());
    }

    public void resume() {
        running = true;
        clock.resume(now());
        wake();
    }

    public void pause() {
        running = false;
        clock.pause(now());
        handler.removeCallbacks(tick);
        queued = false;
    }

    /** Call when something on screen changed and may have started to move. */
    public void wake() {
        if (!running || queued || !scene.moves()) return;
        queued = true;
        handler.postDelayed(tick, clock.delayUntilNextMs(now(), PERIOD_MS * 1_000_000L));
    }

    boolean asleep() {
        return !queued;
    }

    long elapsedNs() {
        return clock.elapsed(now());
    }

    /** The clock the handler sleeps by. */
    private static long now() {
        return SystemClock.uptimeMillis() * 1_000_000L;
    }

    private void onTick() {
        queued = false;
        if (!running || !scene.moves()) return;
        scene.onTick(elapsedNs());
        wake();
    }
}
