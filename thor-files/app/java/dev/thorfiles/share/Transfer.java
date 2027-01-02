package dev.thorfiles.share;

/** A file on its way to or from a guest. */
public final class Transfer {
    public enum State { RUNNING, DONE, BROKEN }

    public final Guest guest;
    /** The name alone, such as "photo.jpg". */
    public final String name;
    /** From the guest to this device. */
    public final boolean in;
    /** The path in the source, and for a ZIP the folder whose files are in it. */
    final String path;
    volatile long size, done, when = System.currentTimeMillis();
    volatile State state = State.RUNNING;
    /** A browser can ask for several pieces of one file at the same time. */
    int runs = 1;

    Transfer(Guest guest, String path, String name, boolean in, long size) {
        this.guest = guest;
        this.path = path;
        this.name = name;
        this.in = in;
        this.size = size;
    }

    /** -1 if the guest didn't say it. */
    public long size() {
        return size;
    }

    public long done() {
        return done;
    }

    public State state() {
        return state;
    }

    /** When it began or, once it is over, when it ended. */
    public long when() {
        return when;
    }
}
