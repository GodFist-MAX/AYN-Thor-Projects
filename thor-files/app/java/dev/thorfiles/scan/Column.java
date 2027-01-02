package dev.thorfiles.scan;

import java.util.Arrays;

/** One more number for the rows of a {@link FileTable}, next to what the table knows. It is 0 until somebody sets it. */
final class Column {
    private static final int BITS = 13, MASK = (1 << BITS) - 1;

    private volatile long[][] blocks = new long[16][];

    long get(int row) {
        long[][] all = blocks;
        int b = row >> BITS;
        return b < all.length && all[b] != null ? all[b][row & MASK] : 0;
    }

    /** Only one thread at a time may write. */
    void set(int row, long value) {
        long[][] all = blocks;
        int b = row >> BITS;
        if (b >= all.length) all = Arrays.copyOf(all, Math.max(b + 1, 2 * all.length));
        if (all[b] == null) {
            if (value == 0) return;
            all[b] = new long[MASK + 1];
            blocks = all;
        }
        all[b][row & MASK] = value;
    }

    void add(int row, long value) {
        set(row, get(row) + value);
    }

    void clear() {
        for (long[] b : blocks) if (b != null) Arrays.fill(b, 0);
    }
}
