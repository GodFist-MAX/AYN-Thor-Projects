package dev.thorfiles.scan;

import java.util.Arrays;

/** A list of numbers that grows, without an object for each. */
final class Numbers {
    private long[] all = new long[64];
    private int size;

    void add(long n) {
        if (size == all.length) all = Arrays.copyOf(all, 2 * size);
        all[size++] = n;
    }

    long get(int i) {
        return all[i];
    }

    int size() {
        return size;
    }

    /** Keeps the first ones. */
    void cut(int most) {
        size = Math.min(size, most);
    }

    long[] longs() {
        return Arrays.copyOf(all, size);
    }

    int[] ints() {
        int[] out = new int[size];
        for (int i = 0; i < size; i++) out[i] = (int) all[i];
        return out;
    }
}
