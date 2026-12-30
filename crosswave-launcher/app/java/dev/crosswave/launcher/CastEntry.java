package dev.crosswave.launcher;

/**
 * What the video player's Cast entry reports. {@link PlayerActivity} keeps it on the live session, and
 * {@link Bridge#castStatus()} returns {@link #report()}. With no Chromecast connected there is no session, which is
 * what it says. Plain Java, so it can be asked off the device.
 */
final class CastEntry {
    /** The live session's state, or null when none is active. */
    private static volatile String state;

    private CastEntry() {
    }

    /** connecting, loading, buffering, playing, paused, finished or error; null or empty clears it. */
    static void set(String state) {
        CastEntry.state = state == null || state.isEmpty() ? null : state;
    }

    static void clear() {
        state = null;
    }

    static boolean active() {
        return state != null;
    }

    /** The player's cast entry. No connected receiver means no active session. */
    static String report() {
        String s = state;
        return s == null ? "no active cast session" : s;
    }
}
