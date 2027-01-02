package dev.thorfiles.edit;

import java.util.Arrays;

/** Many changes that are one step for the user, such as Replace all. They are in order and don't overlap. */
public final class Edits {
    private int[] from = new int[16], to = new int[16];
    private String[] with = new String[16];
    private int count;
    private long grown;

    /** Positions are those in the text before any of the changes. */
    public Edits add(int from, int to, String with) {
        if (from < 0 || to < from || count > 0 && from < this.to[count - 1]) throw new IllegalArgumentException("out of order: " + from + " to " + to);
        if (count == this.from.length) {
            int n = count * 2;
            this.from = Arrays.copyOf(this.from, n);
            this.to = Arrays.copyOf(this.to, n);
            this.with = Arrays.copyOf(this.with, n);
        }
        this.from[count] = from;
        this.to[count] = to;
        this.with[count++] = with;
        grown += with.length() - (to - from);
        return this;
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

    public String with(int i) {
        return with[i];
    }

    /** By how much the text gets longer. */
    public long grown() {
        return grown;
    }

    /** Where a position of the old text is in the new one. after: behind what a change at this place puts in. */
    public int moved(int at, boolean after) {
        long d = 0;
        for (int i = 0; i < count; i++) {
            if (from[i] > at || from[i] == at && !after && to[i] > at) break;
            if (to[i] > at) return (int) (from[i] + d + (after ? with[i].length() : 0));
            if (from[i] == at && to[i] == at && !after) break;
            d += with[i].length() - (to[i] - from[i]);
        }
        return (int) (at + d);
    }

    /** The text with all changes made. */
    public Rope apply(Rope text) {
        if (count == 0) return text;
        if (count <= 64) {
            for (int i = count - 1; i >= 0; i--) text = text.replace(from[i], to[i], with[i]);
            return text;
        }
        // Each change for itself would leave thousands of tiny parts, so what lies close together is written anew.
        Between between = new Between(text);
        int at = 0;
        for (int i = 0; i < count; i++) {
            if ((i & 4095) == 4095) Room.check();
            between.add(at, from[i]);
            between.out.add(with[i]);
            at = to[i];
        }
        between.add(at, text.length());
        return between.out.done();
    }

    /** What stays as it is between the changes, from the first to the last. */
    private static final class Between {
        final Rope.Builder out = new Rope.Builder();
        private final Rope text;
        private final Rope.Walk walk;
        private Rope.Leaf leaf;
        private Rope.Pieces pieces;
        private int start, end;

        Between(Rope text) {
            this.text = text;
            walk = new Rope.Walk(text, 0);
        }

        void add(int from, int to) {
            if (to - from >= Rope.LEAF / 4) {
                out.add(text.part(from, to));
                return;
            }
            while (from < to) {
                while (end <= from) {
                    leaf = walk.next();
                    pieces = null;
                    start = walk.at;
                    end = start + leaf.chars;
                }
                if (pieces == null) pieces = leaf.pieces();
                int here = Math.min(to, end);
                Rope.Leaf piece = pieces.next(from - start, here - start);
                if (piece instanceof Rope.Typed) out.add(piece.text());
                else out.add(new Rope(piece));
                from = here;
            }
        }
    }
}
