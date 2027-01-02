package dev.thorfiles.vault;

/** How long somebody has to wait after too many wrong passwords. */
final class Patience {
    private static final int FREE = 5;
    private static final long FIRST = 30_000, MOST = 15 * 60_000;

    private int tries;
    private long start, at;

    /** From {@link #save}, or "" for a new one. */
    Patience(String saved) {
        String[] s = saved.split(" ");
        if (s.length != 3) return;
        tries = Integer.parseInt(s[0]);
        start = Long.parseLong(s[1]);
        at = Long.parseLong(s[2]);
    }

    String save() {
        return tries + " " + start + " " + at;
    }

    /**
     * One more try. The time is counted from the start of the device, because the clock can be set. Start says how
     * often the device was started, so that a restart can't be taken for a long wait.
     */
    void tried(long start, long now) {
        tries++;
        this.start = start;
        at = now;
    }

    /** In milliseconds. */
    long left(long start, long now) {
        if (tries < FREE) return 0;
        long pause = Math.min(MOST, FIRST << Math.min(10, tries - FREE));
        return Math.max(0, (start == this.start ? at : 0) + pause - now);
    }
}
