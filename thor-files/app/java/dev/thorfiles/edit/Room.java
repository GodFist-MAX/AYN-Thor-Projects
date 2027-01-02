package dev.thorfiles.edit;

/** Work that fills the memory doesn't only end itself: the next thing that the screen needs ends the app. */
final class Room {
    private static final long FREE = 64L << 20;

    private Room() {
    }

    /** Throws while there is still enough left for everything else. For loops that collect something. */
    static void check() {
        if (free() >= FREE) return;
        // What nobody needs any more counts until it is cleared away.
        Runtime.getRuntime().gc();
        if (free() < FREE) throw new OutOfMemoryError("The rest is for the screen.");
    }

    private static long free() {
        Runtime r = Runtime.getRuntime();
        return r.maxMemory() - r.totalMemory() + r.freeMemory();
    }
}
