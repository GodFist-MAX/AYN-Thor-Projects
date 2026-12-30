package android.os;

public final class SystemClock {
    /** The time a test has let pass. */
    public static long now = 1_000_000;

    public static long elapsedRealtime() {
        return now;
    }
}
