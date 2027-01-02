package dev.thorfiles.edit;

import java.util.Arrays;

/** The colored pieces of one line, in order and without overlaps. What no piece covers is plain text. */
public final class Tokens {
    public static final byte TEXT = 0, COMMENT = 1, STRING = 2, ESCAPE = 3, NUMBER = 4, KEYWORD = 5, TYPE = 6, FUNCTION = 7, VARIABLE = 8,
            CONSTANT = 9, META = 10, TAG = 11, ATTRIBUTE = 12, KEY = 13, HEADING = 14, LINK = 15, STRONG = 16, EMPHASIS = 17,
            ADDED = 18, REMOVED = 19, ERROR = 20, WARNING = 21, KINDS = 22;

    private int[] from = new int[16], to = new int[16];
    private byte[] kind = new byte[16];
    private int count;
    /** The name that this line declares, such as a method or a chapter; -1 if none. */
    public int nameFrom = -1, nameTo = -1;
    /** What it declares, such as "class" or "#"; may be null. */
    public String what;

    public void clear() {
        count = 0;
        nameFrom = nameTo = -1;
        what = null;
    }

    public int count() {
        return count;
    }

    public int from(int i) {
        return from[i];
    }

    public int to(int i) {
        return to[i];
    }

    public byte kind(int i) {
        return kind[i];
    }

    void add(int from, int to, byte kind) {
        if (to <= from || kind == TEXT) return;
        if (count > 0 && this.to[count - 1] == from && this.kind[count - 1] == kind) {
            this.to[count - 1] = to;
            return;
        }
        if (count == this.from.length) {
            this.from = Arrays.copyOf(this.from, count * 2);
            this.to = Arrays.copyOf(this.to, count * 2);
            this.kind = Arrays.copyOf(this.kind, count * 2);
        }
        this.from[count] = from;
        this.to[count] = to;
        this.kind[count++] = kind;
    }

    void name(int from, int to, String what) {
        if (nameFrom >= 0) return;
        nameFrom = from;
        nameTo = to;
        this.what = what;
    }

    /** Takes over the pieces of a part of the line that was looked at on its own. */
    void addAll(Tokens o, int moved) {
        for (int i = 0; i < o.count; i++) add(o.from[i] + moved, o.to[i] + moved, o.kind[i]);
    }

    /** What the character at a position is. */
    public byte at(int position) {
        int low = 0, high = count - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            if (position < from[mid]) high = mid - 1;
            else if (position >= to[mid]) low = mid + 1;
            else return kind[mid];
        }
        return TEXT;
    }
}
