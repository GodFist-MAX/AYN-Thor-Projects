package dev.thorfiles.scan;

import java.util.HashSet;
import java.util.Set;

/**
 * What was found out about the content of files, as a small number for each. It only holds for as long as the size and
 * the time of a file stay the same. Whoever uses it from several threads needs a lock for it.
 */
final class Known {
    private static final int STATES = 7;

    private final FileTable table;
    private final Column all = new Column();
    /** Files that somebody has begun to read. */
    private final Set<Integer> open = new HashSet<>();

    Known(FileTable table) {
        this.table = table;
    }

    /** From 1 to 7, or 0 if nothing is known. */
    int get(int row) {
        long k = all.get(row);
        return k != 0 && (k & ~STATES) == stamp(row) ? (int) k & STATES : 0;
    }

    /** Somebody is about to read it. */
    void begin(int row, int state) {
        all.set(row, stamp(row) | state);
        open.add(row);
    }

    /** What {@link #end} wants to see from whoever reads it. */
    long begun(int row) {
        return all.get(row);
    }

    /** What he has found out. False if it doesn't count, because somebody has begun anew since, for a file that has changed. */
    boolean end(int row, long begun, int state) {
        if (all.get(row) != begun) return false;
        all.set(row, begun & ~STATES | state);
        open.remove(row);
        return true;
    }

    void forget(int row) {
        all.set(row, 0);
    }

    /** What was begun and not ended begins again. */
    void retry() {
        for (int row : open) all.set(row, 0);
        open.clear();
    }

    private long stamp(int row) {
        return (table.size(row) * 0x9E3779B97F4A7C15L ^ table.time(row) << 3) & ~STATES;
    }
}
