package dev.thor.lkd;

/**
 * Which frame to draw, and how long to sleep before the next one.
 * A still is drawn once. Anything else wakes once per frame period.
 */
public final class FrameClock {
    private long baseNs;
    private long frozenElapsedNs;
    private boolean paused = true;
    private boolean drewStill;

    public void reset(long nowNs) {
        baseNs = nowNs;
        frozenElapsedNs = 0;
        drewStill = false;
        paused = false;
    }

    public void pause(long nowNs) {
        if (paused) return;
        frozenElapsedNs = elapsed(nowNs);
        paused = true;
    }

    public void resume(long nowNs) {
        if (!paused) return;
        baseNs = nowNs - frozenElapsedNs;
        paused = false;
    }

    public boolean isPaused() {
        return paused;
    }

    /** A one-frame source has already been drawn since the last {@link #reset} or {@link #contentChanged}. */
    public boolean stillSettled() {
        return drewStill;
    }

    public void noteStillDrawn() {
        drewStill = true;
    }

    public void contentChanged() {
        drewStill = false;
    }

    public long elapsed(long nowNs) {
        if (paused) return Math.max(0, frozenElapsedNs);
        return Math.max(0, nowNs - baseNs);
    }

    public int frameIndex(long nowNs, int frameCount, long periodNs) {
        if (frameCount <= 1) return 0;
        long period = Math.max(1, periodNs);
        long index = elapsed(nowNs) / period;
        long mod = index % frameCount;
        if (mod < 0) mod += frameCount;
        return (int) mod;
    }

    /**
     * Milliseconds until the next frame boundary. Always from 1 through one period,
     * so the caller posts a single callback and does not spin.
     */
    public long delayUntilNextMs(long nowNs, long periodNs) {
        long period = Math.max(1, periodNs);
        long into = elapsed(nowNs) % period;
        long remainNs = into == 0 ? period : period - into;
        long ms = remainNs / 1_000_000L;
        if (ms < 1) ms = 1;
        long periodMs = Math.max(1, period / 1_000_000L);
        return Math.min(ms, periodMs);
    }

    public static long periodNs(int fps) {
        int capped = fps < 1 ? 1 : Math.min(fps, 60);
        return 1_000_000_000L / capped;
    }
}
