package dev.thorfiles.ops;

import java.util.HashSet;
import java.util.Set;

/** A folder whose contents are being worked on. It is done when the last of them is, on whatever thread that happens. */
final class OpenFolder {
    final OpenFolder up;
    final int entry;
    final Entry e;
    /** Where it really is. Everything in it goes there. */
    final String path;
    final boolean created;
    /** The folders in it so far. */
    final Set<String> names = new HashSet<>();
    /** The entry of its END. */
    int end;
    private int open = 1;
    private boolean kept;

    OpenFolder(OpenFolder up, int entry, Entry e, String path, boolean created) {
        this.up = up;
        this.entry = entry;
        this.e = e;
        this.path = path;
        this.created = created;
    }

    synchronized void begin() {
        open++;
    }

    /** One thing in it is done. Returns whether that was the last one. */
    synchronized boolean done() {
        return --open == 0;
    }

    /** Something in it stays where it is, so the folder does as well. */
    void keep() {
        for (OpenFolder f = this; f != null; f = f.up) {
            synchronized (f) {
                f.kept = true;
            }
        }
    }

    synchronized boolean kept() {
        return kept;
    }
}
