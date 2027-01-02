package dev.thorfiles.edit;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Immutable text of any length: a balanced tree whose leaves are parts of the file as it was opened ({@link Original})
 * or text that was typed. A change makes a new Rope that shares nearly all of its parts with the old one. So undo only
 * keeps old Ropes, other threads can read one while the user types on, and what nobody touched is saved as the
 * same bytes that were read.
 *
 * <p>Positions count UTF-16 units, as in String. A line ends after \n, \r\n or a \r alone.
 */
public final class Rope implements CharSequence {
    /** Typed text is joined up to this length, and longer text is cut into parts of this length. */
    static final int LEAF = 4096;
    private static final int JOIN = 1024;

    public static final Rope EMPTY = new Rope(new Typed(""));

    /** A part of the text. */
    abstract static class Leaf {
        final int chars, breaks;
        /** Starts with \n, ends with \r: both together are one line break across two leaves. */
        final boolean lf, cr;

        Leaf(int chars, int breaks, boolean lf, boolean cr) {
            this.chars = chars;
            this.breaks = breaks;
            this.lf = lf;
            this.cr = cr;
        }

        abstract String text();

        /** The same text without keeping it in a cache, for going through a whole file. */
        String once() {
            return text();
        }

        /** Whether some of its bytes can't be read, and show as \uFFFD. */
        boolean broken() {
            return false;
        }

        abstract Leaf part(int from, int to);

        /** For taking many pieces out of it. */
        Pieces pieces() {
            return this::part;
        }
    }

    /** Takes pieces out of a part of the text. Each one lies behind the one before, so all of them together take one way through it. */
    interface Pieces {
        /** The piece as text that was typed if it is saved as the same bytes that way, and else as a part of the file. */
        Leaf next(int from, int to);
    }

    /** Text that was typed, pasted or changed. */
    static final class Typed extends Leaf {
        final String text;

        Typed(String text) {
            super(text.length(), breaks(text), !text.isEmpty() && text.charAt(0) == '\n', text.endsWith("\r"));
            this.text = text;
        }

        @Override
        String text() {
            return text;
        }

        @Override
        Leaf part(int from, int to) {
            return new Typed(text.substring(from, to));
        }
    }

    final Leaf leaf;
    final Rope left, right;
    private final int chars, breaks, height;
    private final boolean lf, cr;

    Rope(Leaf leaf) {
        this.leaf = leaf;
        left = right = null;
        chars = leaf.chars;
        breaks = leaf.breaks;
        lf = leaf.lf;
        cr = leaf.cr;
        height = 0;
    }

    private Rope(Rope left, Rope right) {
        leaf = null;
        this.left = left;
        this.right = right;
        chars = Math.addExact(left.chars, right.chars);
        breaks = left.breaks + right.breaks - (left.cr && right.lf ? 1 : 0);
        lf = left.lf;
        cr = right.cr;
        height = Math.max(left.height, right.height) + 1;
    }

    public static Rope of(CharSequence text) {
        int n = text.length();
        if (n == 0) return EMPTY;
        List<Rope> parts = new ArrayList<>(n / LEAF + 1);
        for (int at = 0; at < n; ) {
            int end = Math.min(n, at + LEAF);
            if (end < n && Character.isHighSurrogate(text.charAt(end - 1))) end--;
            parts.add(new Rope(new Typed(text.subSequence(at, end).toString())));
            at = end;
        }
        return all(parts, 0, parts.size());
    }

    /** Joins many parts at once into a balanced tree. */
    static Rope all(List<Rope> parts, int from, int to) {
        if (from == to) return EMPTY;
        if (to - from == 1) return parts.get(from);
        int mid = (from + to) >>> 1;
        return join(all(parts, from, mid), all(parts, mid, to));
    }

    @Override
    public int length() {
        return chars;
    }

    @Override
    public CharSequence subSequence(int from, int to) {
        return text(from, to);
    }

    /** The number of line breaks. There is always one line more than that. */
    public int breaks() {
        return breaks;
    }

    public int lines() {
        return breaks + 1;
    }

    // ---------- changes ----------

    public Rope replace(int from, int to, CharSequence with) {
        check(from, to);
        return join(join(part(0, from), of(with)), part(to, chars));
    }

    Rope replace(int from, int to, Rope with) {
        check(from, to);
        return join(join(part(0, from), with), part(to, chars));
    }

    /** The text from one position to another, sharing the parts of this one. */
    public Rope part(int from, int to) {
        check(from, to);
        if (from == to) return EMPTY;
        if (from == 0 && to == chars) return this;
        if (leaf != null) return new Rope(leaf.part(from, to));
        if (to <= left.chars) return left.part(from, to);
        if (from >= left.chars) return right.part(from - left.chars, to - left.chars);
        return join(left.part(from, left.chars), right.part(0, to - left.chars));
    }

    static Rope join(Rope a, Rope b) {
        if (a.chars == 0) return b;
        if (b.chars == 0) return a;
        if (a.leaf instanceof Typed && b.leaf instanceof Typed && a.chars + b.chars <= JOIN) {
            return new Rope(new Typed(((Typed) a.leaf).text + ((Typed) b.leaf).text));
        }
        int d = a.height - b.height;
        if (d > 1) return balance(a.left, join(a.right, b));
        if (d < -1) return balance(join(a, b.left), b.right);
        // Typing at the edge of a typed part makes that part longer instead of adding a leaf for each key.
        if (d == 1 && a.right.leaf instanceof Typed && b.leaf instanceof Typed && a.right.chars + b.chars <= JOIN) {
            return balance(a.left, join(a.right, b));
        }
        if (d == -1 && b.left.leaf instanceof Typed && a.leaf instanceof Typed && a.chars + b.left.chars <= JOIN) {
            return balance(join(a, b.left), b.right);
        }
        return new Rope(a, b);
    }

    private static Rope balance(Rope l, Rope r) {
        if (l.height > r.height + 1) {
            if (l.left.height >= l.right.height) return new Rope(l.left, new Rope(l.right, r));
            return new Rope(new Rope(l.left, l.right.left), new Rope(l.right.right, r));
        }
        if (r.height > l.height + 1) {
            if (r.right.height >= r.left.height) return new Rope(new Rope(l, r.left), r.right);
            return new Rope(new Rope(l, r.left.left), new Rope(r.left.right, r.right));
        }
        return new Rope(l, r);
    }

    private void check(int from, int to) {
        if (from < 0 || to < from || to > chars) throw new IndexOutOfBoundsException(from + " to " + to + " of " + chars);
    }

    // ---------- reading ----------

    @Override
    public char charAt(int at) {
        if (at < 0 || at >= chars) throw new IndexOutOfBoundsException(at + " of " + chars);
        Rope r = this;
        while (r.leaf == null) {
            if (at < r.left.chars) {
                r = r.left;
            } else {
                at -= r.left.chars;
                r = r.right;
            }
        }
        return r.leaf.text().charAt(at);
    }

    public String text(int from, int to) {
        check(from, to);
        if (from == to) return "";
        StringBuilder out = new StringBuilder(to - from);
        append(out, from, to);
        return out.toString();
    }

    /** Whether bytes that can't be read are among these characters. They would be other bytes if they were typed anew. */
    boolean unreadable(int from, int to) {
        check(from, to);
        Walk walk = new Walk(this, from);
        for (Leaf l = walk.next(); l != null && walk.at < to; l = walk.next()) {
            if (!l.broken()) continue;
            int i = l.once().indexOf('\uFFFD', Math.max(0, from - walk.at));
            if (i >= 0 && walk.at + i < to) return true;
        }
        return false;
    }

    void append(StringBuilder out, int from, int to) {
        if (from >= to) return;
        if (leaf != null) {
            out.append(leaf.text(), from, to);
            return;
        }
        if (from < left.chars) left.append(out, from, Math.min(to, left.chars));
        if (to > left.chars) right.append(out, Math.max(0, from - left.chars), to - left.chars);
    }

    /** All parts in order. */
    void leaves(Consumer<Leaf> out) {
        if (leaf != null) {
            if (chars > 0) out.accept(leaf);
            return;
        }
        left.leaves(out);
        right.leaves(out);
    }

    /** Goes through a text from front to back without filling the cache. */
    static final class Walk {
        private final Rope[] stack = new Rope[64];
        private int depth;
        /** Where the part that next() gave last starts. */
        int at;
        private int next;

        /** Starts with the part that holds the position. */
        Walk(Rope r, int from) {
            next = 0;
            Rope n = r;
            while (n.leaf == null) {
                if (from < n.left.chars) {
                    stack[depth++] = n.right;
                    n = n.left;
                } else {
                    from -= n.left.chars;
                    next += n.left.chars;
                    n = n.right;
                }
            }
            stack[depth++] = n;
        }

        Leaf next() {
            while (depth > 0) {
                Rope n = stack[--depth];
                while (n.leaf == null) {
                    stack[depth++] = n.right;
                    n = n.left;
                }
                at = next;
                next += n.chars;
                if (n.chars > 0) return n.leaf;
            }
            return null;
        }
    }

    /** Goes through the lines one after the other, which is much faster than looking for each of them. */
    static final class Lines {
        private final Walk walk;
        private final int most;
        private String part;
        private int i;
        private boolean over, cr;

        /** Starts with the given line. What is longer than most is cut off. */
        Lines(Rope r, int line, int most) {
            this.most = most;
            int start = r.lineStart(line);
            walk = new Walk(r, start);
            Leaf leaf = walk.next();
            part = leaf == null ? "" : leaf.once();
            i = leaf == null ? 0 : start - walk.at;
        }

        /** The next line without its break; null behind the last one. */
        String next() {
            if (over) return null;
            StringBuilder longer = null;
            while (true) {
                if (i >= part.length()) {
                    Leaf leaf = walk.next();
                    if (leaf == null) {
                        over = true;
                        return longer == null ? "" : longer.toString();
                    }
                    part = leaf.once();
                    i = cr && part.charAt(0) == '\n' ? 1 : 0;
                    cr = false;
                    continue;
                }
                cr = false;
                int from = i, end = i, n = part.length();
                char c = 0;
                while (end < n && (c = part.charAt(end)) != '\n' && c != '\r') end++;
                if (end < n) {
                    i = end + 1;
                    if (c == '\r') {
                        if (i == n) cr = true;
                        else if (part.charAt(i) == '\n') i++;
                    }
                    if (longer == null) return part.substring(from, from + Math.min(end - from, most));
                    return longer.append(part, from, from + Math.min(end - from, Math.max(0, most - longer.length()))).toString();
                }
                i = n;
                if (longer == null) longer = new StringBuilder();
                longer.append(part, from, from + Math.min(end - from, Math.max(0, most - longer.length())));
            }
        }
    }

    // ---------- lines ----------

    /** The line that holds a position, counted from 0. Between \r and \n the line isn't over yet. */
    public int lineAt(int at) {
        check(0, at);
        int line = 0;
        Rope r = this;
        while (r.leaf == null) {
            if (at < r.left.chars) {
                r = r.left;
            } else {
                at -= r.left.chars;
                // A break whose \r ends the left side and whose \n starts the right one counts on the right.
                line += r.left.breaks - (r.left.cr && r.right.lf ? 1 : 0);
                r = r.right;
            }
        }
        String t = r.leaf.text();
        for (int i = 0; i < at; i++) {
            char c = t.charAt(i);
            if (c == '\n' || c == '\r' && (i + 1 == t.length() || t.charAt(i + 1) != '\n')) line++;
        }
        return line;
    }

    /** Where a line starts. */
    public int lineStart(int line) {
        if (line < 0 || line > breaks) throw new IndexOutOfBoundsException("line " + line + " of " + (breaks + 1));
        if (line == 0) return 0;
        int at = 0, k = line;
        Rope r = this;
        while (r.leaf == null) {
            int here = r.left.breaks - (r.left.cr && r.right.lf ? 1 : 0);
            if (k <= here) {
                r = r.left;
            } else {
                k -= here;
                at += r.left.chars;
                r = r.right;
            }
        }
        String t = r.leaf.text();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '\n' || c == '\r' && (i + 1 == t.length() || t.charAt(i + 1) != '\n')) {
                if (--k == 0) return at + i + 1;
            }
        }
        throw new IllegalStateException("line " + line);
    }

    /** Where a line's text ends, in front of its line break. */
    public int lineEnd(int line) {
        if (line == breaks) return chars;
        int next = lineStart(line + 1);
        return next - breakBefore(next);
    }

    /** How long the line break is that ends right before a position: 0, 1, or 2 for \r\n. */
    public int breakBefore(int at) {
        if (at == 0) return 0;
        char c = charAt(at - 1);
        if (c == '\n') return at > 1 && charAt(at - 2) == '\r' ? 2 : 1;
        return c == '\r' ? 1 : 0;
    }

    /** How long the line break is that starts at a position. */
    public int breakAt(int at) {
        if (at >= chars) return 0;
        char c = charAt(at);
        if (c == '\n') return 1;
        if (c == '\r') return at + 1 < chars && charAt(at + 1) == '\n' ? 2 : 1;
        return 0;
    }

    public String line(int line) {
        return text(lineStart(line), lineEnd(line));
    }

    static int breaks(CharSequence t) {
        int n = 0;
        for (int i = 0, end = t.length(); i < end; i++) {
            char c = t.charAt(i);
            if (c == '\n' || c == '\r' && (i + 1 == end || t.charAt(i + 1) != '\n')) n++;
        }
        return n;
    }

    @Override
    public String toString() {
        return text(0, chars);
    }

    /** For tests: the tree's height, and whether every node keeps its two sides within one level. */
    int height() {
        return height;
    }

    boolean balanced() {
        return leaf != null || Math.abs(left.height - right.height) <= 1 && left.balanced() && right.balanced();
    }

    /** Puts a text together piece by piece. Short pieces become typed text, long ones stay parts of the file. */
    static final class Builder {
        private final List<Rope> parts = new ArrayList<>();
        private final StringBuilder typed = new StringBuilder();

        Builder add(CharSequence s) {
            return add(s, 0, s.length());
        }

        Builder add(CharSequence s, int from, int to) {
            typed.append(s, from, to);
            if (typed.length() >= LEAF) flush();
            return this;
        }

        Builder add(Rope r) {
            if (r.chars == 0) return this;
            flush();
            parts.add(r);
            return this;
        }

        private void flush() {
            if (typed.length() == 0) return;
            parts.add(of(typed));
            typed.setLength(0);
        }

        Rope done() {
            flush();
            return all(parts, 0, parts.size());
        }
    }
}
