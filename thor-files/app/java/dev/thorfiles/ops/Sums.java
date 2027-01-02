package dev.thorfiles.ops;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;

/** A set of files by what is known about them, as eight bytes for each, so that a hundred thousand of them take less than a megabyte. */
final class Sums {
    private static final ThreadLocal<MessageDigest> SHA = ThreadLocal.withInitial(Repair::sha);

    private long[] all = new long[64];
    private int count;
    private boolean sorted = true;

    /** Two files never have the same one by chance, and nobody can think of names that do. */
    static long of(String path, long... numbers) {
        ByteBuffer b = ByteBuffer.allocate(numbers.length * 8 + path.length() * 2);
        for (long n : numbers) b.putLong(n);
        for (int i = 0; i < path.length(); i++) b.putChar(path.charAt(i));
        return ByteBuffer.wrap(SHA.get().digest(b.array())).getLong();
    }

    void add(long sum) {
        if (count == all.length) all = Arrays.copyOf(all, count * 2);
        all[count++] = sum;
        sorted = false;
    }

    private void sort() {
        if (sorted) return;
        sorted = true;
        Arrays.sort(all, 0, count);
        int n = 0;
        for (int i = 0; i < count; i++) if (i == 0 || all[i] != all[i - 1]) all[n++] = all[i];
        count = n;
    }

    int count() {
        sort();
        return count;
    }

    /** Where it is, as a number below count(), or a negative one. */
    int find(long sum) {
        sort();
        return Arrays.binarySearch(all, 0, count, sum);
    }

    boolean has(long sum) {
        return find(sum) >= 0;
    }
}
