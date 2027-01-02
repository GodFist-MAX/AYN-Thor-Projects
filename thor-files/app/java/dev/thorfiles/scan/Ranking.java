package dev.thorfiles.scan;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

/**
 * Rows in order, without an object for each. A number for each row decides most comparisons, the smallest one first.
 * More rows can come later, and then only those are sorted.
 */
final class Ranking {
    /** For two rows with the same number. It must not call two of them equal. */
    interface Tie {
        int compare(int a, int b);
    }

    private final Tie tie;
    private long[] keys = new long[64];
    private int[] rows = new int[64];
    private int size, sorted;

    Ranking(Tie tie) {
        this.tie = tie;
    }

    void add(long key, int row) {
        if (size == rows.length) {
            keys = Arrays.copyOf(keys, 2 * size);
            rows = Arrays.copyOf(rows, 2 * size);
        }
        keys[size] = key;
        rows[size++] = row;
    }

    int size() {
        return size;
    }

    /** Only right after {@link #sort}. */
    int row(int i) {
        return rows[i];
    }

    long key(int i) {
        return keys[i];
    }

    int[] rows() {
        return Arrays.copyOf(rows, size);
    }

    void clear() {
        size = sorted = 0;
    }

    /** Keeps only so many, the first ones. */
    void cut(int most) {
        size = sorted = Math.min(size, most);
    }

    /** The number of the last one that is kept, once there are so many of them. */
    long last(int most) {
        return size < most ? Long.MAX_VALUE : keys[most - 1];
    }

    void sort() {
        sort(() -> false);
    }

    /** Puts what has come since the last time into its place. Returns false if somebody didn't want to wait for it. */
    boolean sort(BooleanSupplier enough) {
        int n = size - sorted;
        if (n == 0) return true;
        long[] k = Arrays.copyOfRange(keys, sorted, size), otherK = new long[n];
        int[] r = Arrays.copyOfRange(rows, sorted, size), otherR = new int[n];
        for (int w = 1; w < n; w *= 2) {
            for (int from = 0; from < n; from += 2 * w) {
                if ((from & 4095) == 0 && enough.getAsBoolean()) return false;
                merge(k, r, from, Math.min(from + w, n), Math.min(from + 2 * w, n), otherK, otherR);
            }
            long[] swapK = k;
            k = otherK;
            otherK = swapK;
            int[] swapR = r;
            r = otherR;
            otherR = swapR;
        }
        for (int i = sorted - 1, j = n - 1, to = size - 1; j >= 0; to--) {
            boolean old = i >= 0 && compare(keys[i], rows[i], k[j], r[j]) > 0;
            keys[to] = old ? keys[i] : k[j];
            rows[to] = old ? rows[i--] : r[j--];
        }
        sorted = size;
        return true;
    }

    private void merge(long[] k, int[] r, int from, int mid, int to, long[] intoK, int[] intoR) {
        if (mid >= to || compare(k[mid - 1], r[mid - 1], k[mid], r[mid]) <= 0) {
            System.arraycopy(k, from, intoK, from, to - from);
            System.arraycopy(r, from, intoR, from, to - from);
            return;
        }
        for (int i = from, j = mid, at = from; at < to; at++) {
            boolean first = i < mid && (j >= to || compare(k[i], r[i], k[j], r[j]) <= 0);
            intoK[at] = first ? k[i] : k[j];
            intoR[at] = first ? r[i++] : r[j++];
        }
    }

    private int compare(long k, int r, long l, int s) {
        return k != l ? Long.compare(k, l) : tie.compare(r, s);
    }
}
