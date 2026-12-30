package dev.crosswave.launcher;

/**
 * Digivice stick mapping. Either stick's X axis rotates the ring. Y is not an input, so it cannot
 * rotate the ring or take the D-pad's up and down.
 */
final class StickNav {
    static final float DEADZONE = 0.22f;

    private StickNav() {}

    /** "left" or "right" from the stronger X axis, or null inside the deadzone. Y is ignored. */
    static String digivice(float leftX, float rightX, float dead) {
        float ax = Math.abs(leftX), ar = Math.abs(rightX);
        if (ax < dead && ar < dead) return null;
        float v = ax >= ar ? leftX : rightX;
        if (Math.abs(v) < dead) return null;
        return v > 0f ? "right" : "left";
    }

    /** Delay before the first repeat while a stick is held, in milliseconds. */
    static long firstRepeatMs(float mag) {
        return Math.max(80L, (long) (230 - mag * 110));
    }

    /** Repeat interval after the stick has been held for {@code heldMs}. */
    static long heldRepeatMs(long heldMs, float mag) {
        return Math.max(48L, 250 - heldMs / 6 - (long) (mag * 80));
    }
}
