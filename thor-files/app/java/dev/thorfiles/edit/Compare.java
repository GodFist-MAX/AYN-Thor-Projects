package dev.thorfiles.edit;

import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Finds what is different between two texts: first which lines, then which words in them. */
public final class Compare {
    /** What doesn't count as a difference. */
    public static final class Options {
        public boolean spaces, letters, emptyLines;
    }

    /** Lines aFrom to aTo of the first text became bFrom to bTo of the second. One of the two may be empty. */
    public static final class Hunk {
        public final int aFrom, aTo, bFrom, bTo;
        /** It only adds or takes away what doesn't count, see {@link Options#emptyLines}. */
        public final boolean quiet;

        Hunk(int aFrom, int aTo, int bFrom, int bTo, boolean quiet) {
            this.aFrom = aFrom;
            this.aTo = aTo;
            this.bFrom = bFrom;
            this.bTo = bTo;
            this.quiet = quiet;
        }

        @Override
        public String toString() {
            return aFrom + "-" + aTo + ":" + bFrom + "-" + bTo;
        }
    }

    /** Lines are cut here before they are compared word by word. */
    static final int LONG = 20_000;

    private Compare() {
    }

    // ---------- lines ----------

    public static List<Hunk> lines(Rope a, Rope b, Options o, Stop stop) throws IOException {
        long seed = ThreadLocalRandom.current().nextLong() | 1;
        Ids ids = new Ids(a.lines() + b.lines());
        int[] x = ids(a, o, seed, ids, stop), y = ids(b, o, seed, ids, stop);
        boolean[] gone = new boolean[x.length + 1], added = new boolean[y.length + 1];
        new Lines(x, y, gone, added, stop).run();
        slide(x, gone, added);
        slide(y, added, gone);
        List<Hunk> out = new ArrayList<>();
        int empty = ids.empty;
        for (int i = 0, k = 0; i < x.length || k < y.length; ) {
            if (!gone[i] && !added[k]) {
                i++;
                k++;
                continue;
            }
            int i0 = i, k0 = k;
            while (gone[i]) i++;
            while (added[k]) k++;
            out.add(new Hunk(i0, i, k0, k, o.emptyLines && only(x, i0, i, empty) && only(y, k0, k, empty)));
        }
        return out;
    }

    private static boolean only(int[] x, int from, int to, int id) {
        for (int i = from; i < to; i++) if (x[i] != id) return false;
        return true;
    }

    /** A number for each line: the same one for lines that count as equal. */
    private static int[] ids(Rope t, Options o, long seed, Ids ids, Stop stop) throws IOException {
        int[] out = new int[t.lines()];
        Rope.Lines lines = new Rope.Lines(t, 0, Integer.MAX_VALUE);
        int i = 0;
        for (String l = lines.next(); l != null; l = lines.next()) {
            if ((i & 1023) == 0) stop.check();
            long h = seed;
            boolean space = false, any = false;
            for (int k = 0; k < l.length(); k++) {
                char c = l.charAt(k);
                if (o.spaces && (c <= ' ' || Character.isSpaceChar(c))) {
                    space = any;
                    continue;
                }
                if (o.letters) c = Character.toLowerCase(Character.toUpperCase(c));
                if (space) h = mix(h, ' ');
                space = false;
                any |= c > ' ';
                h = mix(h, c);
            }
            out[i++] = ids.of(h, !any);
        }
        // A last line without anything only says that the one before it has a break.
        return out;
    }

    private static long mix(long h, int c) {
        h = (h ^ c) * 0x9E3779B97F4A7C15L;
        return h ^ h >>> 29;
    }

    /** Gives each hash a small number. */
    private static final class Ids {
        private final long[] keys;
        private final int[] numbers;
        private int count;
        int empty = -1;

        Ids(int most) {
            int n = Integer.highestOneBit(Math.max(16, most)) * 4;
            keys = new long[n];
            numbers = new int[n];
        }

        int of(long h, boolean isEmpty) {
            int i = (int) (h ^ h >>> 32) & keys.length - 1;
            while (numbers[i] != 0 && keys[i] != h) i = i + 1 & keys.length - 1;
            if (numbers[i] == 0) {
                keys[i] = h;
                numbers[i] = ++count;
            }
            if (isEmpty && empty < 0) empty = numbers[i];
            return numbers[i];
        }
    }

    /**
     * Marks what is only in one of two lists. Lines that are there just once on both sides are taken as fixed points
     * first, since they seldom meet by chance; what is between them goes through the shortest way from one to the other.
     */
    private static final class Lines {
        private final int[] a, b;
        private final boolean[] gone, added;
        private final Stop stop;
        /** How many steps are tried before a good way is taken for the best one. */
        private final int cost;
        private int[] down, up;

        Lines(int[] a, int[] b, boolean[] gone, boolean[] added, Stop stop) {
            this.a = a;
            this.b = b;
            this.gone = gone;
            this.added = added;
            this.stop = stop;
            cost = Math.max(256, (int) Math.sqrt(a.length + (double) b.length) * 2);
        }

        void run() throws IOException {
            unique(0, a.length, 0, b.length, 0);
        }

        private void unique(int a0, int a1, int b0, int b1, int depth) throws IOException {
            stop.check();
            while (a0 < a1 && b0 < b1 && a[a0] == b[b0]) {
                a0++;
                b0++;
            }
            while (a0 < a1 && b0 < b1 && a[a1 - 1] == b[b1 - 1]) {
                a1--;
                b1--;
            }
            if (a0 == a1 || b0 == b1) {
                Arrays.fill(gone, a0, a1, true);
                Arrays.fill(added, b0, b1, true);
                return;
            }
            int[][] points = depth < 40 && a1 - a0 > 8 && b1 - b0 > 8 ? points(a0, a1, b0, b1) : null;
            if (points == null) {
                shortest(a0, a1, b0, b1);
                return;
            }
            int i = a0, k = b0;
            for (int[] p : points) {
                unique(i, p[0], k, p[1], depth + 1);
                i = p[0] + 1;
                k = p[1] + 1;
            }
            unique(i, a1, k, b1, depth + 1);
        }

        /** The longest row of lines that are there once in both parts, in the same order. */
        private int[][] points(int a0, int a1, int b0, int b1) {
            int size = Integer.highestOneBit(a1 - a0 + b1 - b0) * 4;
            int[] key = new int[size], inA = new int[size], inB = new int[size];
            for (int i = a0; i < a1; i++) {
                int s = slot(key, a[i]);
                inA[s] = inA[s] == 0 ? i + 1 : -1;
            }
            for (int i = b0; i < b1; i++) {
                int s = slot(key, b[i]);
                inB[s] = inB[s] == 0 ? i + 1 : -1;
            }
            int[] x = new int[Math.min(a1 - a0, b1 - b0)], y = new int[x.length];
            int n = 0;
            for (int i = a0; i < a1; i++) {
                int s = slot(key, a[i]);
                if (inA[s] > 0 && inB[s] > 0) {
                    x[n] = i;
                    y[n++] = inB[s] - 1;
                }
            }
            if (n == 0) return null;
            int[] tail = new int[n], before = new int[n];
            int len = 0;
            for (int i = 0; i < n; i++) {
                int lo = 0, hi = len;
                while (lo < hi) {
                    int mid = lo + hi >>> 1;
                    if (y[tail[mid]] < y[i]) lo = mid + 1;
                    else hi = mid;
                }
                before[i] = lo > 0 ? tail[lo - 1] : -1;
                tail[lo] = i;
                if (lo == len) len++;
            }
            int[][] out = new int[len][];
            for (int i = tail[len - 1], k = len - 1; k >= 0; i = before[i], k--) out[k] = new int[]{x[i], y[i]};
            return out;
        }

        private static int slot(int[] key, int id) {
            int i = id * 0x9E3779B1 >>> 7 & key.length - 1;
            while (key[i] != 0 && key[i] != id) i = i + 1 & key.length - 1;
            key[i] = id;
            return i;
        }

        /** Myers: looks for the middle of the shortest way from both ends, then does the same with both halves. */
        private void shortest(int a0, int a1, int b0, int b1) throws IOException {
            while (true) {
                while (a0 < a1 && b0 < b1 && a[a0] == b[b0]) {
                    a0++;
                    b0++;
                }
                while (a0 < a1 && b0 < b1 && a[a1 - 1] == b[b1 - 1]) {
                    a1--;
                    b1--;
                }
                if (a0 == a1 || b0 == b1) {
                    Arrays.fill(gone, a0, a1, true);
                    Arrays.fill(added, b0, b1, true);
                    return;
                }
                stop.check();
                long mid = middle(a0, a1, b0, b1);
                int x = (int) (mid >>> 32), y = (int) mid;
                if (x == a0 && y == b0 || x == a1 && y == b1) {
                    Arrays.fill(gone, a0, a1, true);
                    Arrays.fill(added, b0, b1, true);
                    return;
                }
                shortest(a0, x, b0, y);
                a0 = x;
                b0 = y;
            }
        }

        private long middle(int a0, int a1, int b0, int b1) {
            int n = a1 - a0, m = b1 - b0, delta = n - m, most = Math.min((n + m + 1) / 2, cost), off = most + 1;
            if (down == null || down.length < 2 * off + 1) {
                down = new int[2 * off + 1];
                up = new int[2 * off + 1];
            }
            Arrays.fill(down, 0, 2 * off + 1, -1);
            Arrays.fill(up, 0, 2 * off + 1, -1);
            down[off + 1] = 0;
            up[off + 1] = 0;
            boolean odd = (delta & 1) != 0;
            for (int d = 0; d <= most; d++) {
                for (int k = -d; k <= d; k += 2) {
                    int x = k == -d || k != d && down[off + k - 1] < down[off + k + 1] ? down[off + k + 1] : down[off + k - 1] + 1, y = x - k;
                    if (x > n || y > m || y < 0) {
                        down[off + k] = x > n ? n + 1 : x;
                        continue;
                    }
                    while (x < n && y < m && a[a0 + x] == b[b0 + y]) {
                        x++;
                        y++;
                    }
                    down[off + k] = x;
                    int r = delta - k;
                    if (odd && r >= -(d - 1) && r <= d - 1 && up[off + r] >= 0 && up[off + r] <= n && x + up[off + r] >= n) return pack(a0 + x, b0 + y);
                }
                for (int k = -d; k <= d; k += 2) {
                    int x = k == -d || k != d && up[off + k - 1] < up[off + k + 1] ? up[off + k + 1] : up[off + k - 1] + 1, y = x - k;
                    if (x > n || y > m || y < 0) {
                        up[off + k] = x > n ? n + 1 : x;
                        continue;
                    }
                    while (x < n && y < m && a[a1 - 1 - x] == b[b1 - 1 - y]) {
                        x++;
                        y++;
                    }
                    up[off + k] = x;
                    int r = delta - k;
                    if (!odd && r >= -d && r <= d && down[off + r] >= 0 && down[off + r] <= n && x + down[off + r] >= n) return pack(a1 - x, b1 - y);
                }
            }
            // Too far apart: go on from the place that got furthest from either end.
            int best = -1, bx = 0, by = 0;
            for (int k = -most; k <= most; k++) {
                int x = down[off + k], y = x - k;
                if (x >= 0 && x <= n && y >= 0 && y <= m && x + y > best) {
                    best = x + y;
                    bx = a0 + x;
                    by = b0 + y;
                }
                x = up[off + k];
                y = x - k;
                if (x >= 0 && x <= n && y >= 0 && y <= m && x + y > best) {
                    best = x + y;
                    bx = a1 - x;
                    by = b1 - y;
                }
            }
            return pack(bx, by);
        }

        private static long pack(int x, int y) {
            return (long) x << 32 | y;
        }
    }

    /**
     * Lines that came in between equal ones can be shown in more than one place, for example with the closing bracket of
     * the block above or with their own. The lowest place is most often what somebody typed.
     */
    private static void slide(int[] x, boolean[] changed, boolean[] other) {
        int k = 0;
        for (int i = 0; i < x.length; ) {
            if (!changed[i]) {
                while (other[k]) k++;
                i++;
                k++;
                continue;
            }
            int from = i, to = i;
            while (to < x.length && changed[to]) to++;
            if (!other[k]) {
                while (to < x.length && !changed[to] && !other[k + 1] && x[from] == x[to]) {
                    changed[from++] = false;
                    changed[to++] = true;
                    k++;
                    while (to < x.length && changed[to]) to++;
                }
            }
            i = to;
            while (other[k]) k++;
        }
    }

    // ---------- rows for the screen ----------

    /** What is next to each other on the screen. */
    public static final class Rows {
        public static final byte SAME = 0, CHANGED = 1, REMOVED = 2, ADDED = 3, FOLDED = 4;
        private int[] a = new int[256], b = new int[256];
        private byte[] kind = new byte[256];
        private int count;
        /** The hunks that count, and the first row of each. */
        public final List<Hunk> of = new ArrayList<>();
        public int[] hunks = {};

        public int count() {
            return count;
        }

        /** The line of the first text in this row; -1 if there is none. For a fold, the first line that is left out. */
        public int a(int row) {
            return a[row];
        }

        public int b(int row) {
            return b[row];
        }

        public byte kind(int row) {
            return kind[row];
        }

        /** How many lines a fold leaves out. */
        public int folded(int row) {
            if (row + 1 == count) return lines - a[row];
            return a[row + 1] >= 0 ? a[row + 1] - a[row] : b[row + 1] - b[row];
        }

        private int lines;

        /** The same with the lines that a fold leaves out. */
        public Rows unfold(int row) {
            int more = folded(row) - 1, n = count + more;
            Rows r = new Rows();
            r.lines = lines;
            r.count = n;
            r.a = wider(a, row, more, n);
            r.b = wider(b, row, more, n);
            r.kind = Arrays.copyOf(kind, n);
            System.arraycopy(kind, row, r.kind, row + more, count - row);
            for (int i = 0; i <= more; i++) {
                r.a[row + i] = a[row] + i;
                r.b[row + i] = b[row] + i;
                r.kind[row + i] = SAME;
            }
            r.of.addAll(of);
            r.hunks = hunks.clone();
            for (int i = 0; i < r.hunks.length; i++) if (r.hunks[i] > row) r.hunks[i] += more;
            return r;
        }

        private int[] wider(int[] from, int row, int more, int n) {
            int[] to = Arrays.copyOf(from, n);
            System.arraycopy(from, row, to, row + more, count - row);
            return to;
        }

        /** The row behind the last one of a hunk. */
        public int end(int hunk) {
            int r = hunks[hunk];
            while (r < count && kind[r] != SAME && kind[r] != FOLDED && (hunk + 1 == hunks.length || r < hunks[hunk + 1])) r++;
            return r;
        }

        /** The hunk that a row is in or that comes after it; the last one behind all of them; -1 if there are none. */
        public int hunk(int row) {
            int from = 0, to = hunks.length;
            while (from < to) {
                int mid = (from + to) / 2;
                if (end(mid) <= row) from = mid + 1;
                else to = mid;
            }
            return Math.min(from, hunks.length - 1);
        }

        /** The row with a line of the first text, or with one of the second text if x is -1. If it is folded up, the fold. */
        public int row(int x, int y) {
            int[] side = x >= 0 ? a : b;
            int line = x >= 0 ? x : y, found = 0;
            for (int i = 0; i < count; i++) {
                if (side[i] > line) break;
                if (side[i] >= 0) found = i;
            }
            return found;
        }

        private void add(int x, int y, byte k) {
            if (count == a.length) {
                int n = count * 2;
                a = Arrays.copyOf(a, n);
                b = Arrays.copyOf(b, n);
                kind = Arrays.copyOf(kind, n);
            }
            a[count] = x;
            b[count] = y;
            kind[count++] = k;
        }
    }

    /** around: how many equal lines stay next to each change; less than 0 for all. */
    public static Rows rows(Rope a, Rope b, List<Hunk> hunks, int around, Stop stop) throws IOException {
        Rows out = new Rows();
        out.lines = a.lines();
        for (Hunk h : hunks) if (!h.quiet) out.of.add(h);
        out.hunks = new int[out.of.size()];
        int i = 0, k = 0, loud = 0;
        for (int n = 0; n < hunks.size(); n++) {
            Hunk h = hunks.get(n);
            stop.check();
            same(out, i, k, h.aFrom - i, around, n > 0, true);
            if (h.quiet) {
                for (i = h.aFrom, k = h.bFrom; i < h.aTo || k < h.bTo; ) out.add(i < h.aTo ? i++ : -1, k < h.bTo ? k++ : -1, Rows.SAME);
                continue;
            }
            out.hunks[loud++] = out.count;
            int[] with = pairs(a, b, h);
            int y = h.bFrom;
            for (int x = h.aFrom; x < h.aTo; x++) {
                int w = with[x - h.aFrom];
                if (w < 0) {
                    out.add(x, -1, Rows.REMOVED);
                    continue;
                }
                while (y < w) out.add(-1, y++, Rows.ADDED);
                out.add(x, y++, Rows.CHANGED);
            }
            while (y < h.bTo) out.add(-1, y++, Rows.ADDED);
            i = h.aTo;
            k = h.bTo;
        }
        same(out, i, k, a.lines() - i, around, !hunks.isEmpty(), false);
        return out;
    }

    private static void same(Rows out, int i, int k, int n, int around, boolean above, boolean below) {
        int head = above ? around : 0, tail = below ? around : 0;
        boolean fold = around >= 0 && n > head + tail + 1;
        for (int x = 0; x < n; x++) {
            if (fold && x == head) {
                out.add(i + x, k + x, Rows.FOLDED);
                x = n - tail - 1;
                continue;
            }
            out.add(i + x, k + x, Rows.SAME);
        }
    }

    private static final int MOST_PAIRS = 80;

    /** For each line of the first side the line of the second that it became, or -1. Lines go with the ones most like them. */
    static int[] pairs(Rope a, Rope b, Hunk h) {
        int n = h.aTo - h.aFrom, m = h.bTo - h.bFrom;
        int[] out = new int[n];
        Arrays.fill(out, -1);
        if (n == 0 || m == 0) return out;
        if (n > MOST_PAIRS || m > MOST_PAIRS) {
            for (int i = 0; i < Math.min(n, m); i++) out[i] = h.bFrom + i;
            return out;
        }
        int[][] x = new int[n][], y = new int[m][];
        for (int i = 0; i < n; i++) x[i] = pieces(a, h.aFrom + i);
        for (int i = 0; i < m; i++) y[i] = pieces(b, h.bFrom + i);
        // With as many lines on both sides, a line that became quite another one still stands next to it.
        float least = n == m ? 0.01f : 0.3f;
        float[][] best = new float[n + 1][m + 1];
        float[][] like = new float[n][m];
        for (int i = n - 1; i >= 0; i--) {
            for (int k = m - 1; k >= 0; k--) {
                like[i][k] = like(x[i], y[k]) + (n == m && i == k ? 0.02f : 0);
                float with = like[i][k] >= least ? like[i][k] + best[i + 1][k + 1] : -1;
                best[i][k] = Math.max(with, Math.max(best[i + 1][k], best[i][k + 1]));
            }
        }
        for (int i = 0, k = 0; i < n && k < m; ) {
            if (like[i][k] >= least && best[i][k] == like[i][k] + best[i + 1][k + 1]) out[i++] = h.bFrom + k++;
            else if (best[i][k] == best[i + 1][k]) i++;
            else k++;
        }
        return out;
    }

    /** The pairs of characters of a line, as sorted numbers. */
    private static int[] pieces(Rope t, int line) {
        int from = t.lineStart(line);
        String s = t.text(from, Math.min(t.lineEnd(line), from + 400)).trim();
        int[] p = new int[Math.max(0, s.length() - 1)];
        for (int i = 0; i < p.length; i++) p[i] = s.charAt(i) << 16 | s.charAt(i + 1);
        Arrays.sort(p);
        return p;
    }

    private static float like(int[] x, int[] y) {
        if (x.length + y.length == 0) return 1;
        int i = 0, k = 0, both = 0;
        while (i < x.length && k < y.length) {
            if (x[i] == y[k]) {
                both++;
                i++;
                k++;
            } else if (x[i] < y[k]) {
                i++;
            } else {
                k++;
            }
        }
        return 2f * both / (x.length + y.length);
    }

    // ---------- inside of a line ----------

    /** What is different in two lines: for each of them, where parts start and end, one after the other. */
    public static int[][] inside(String a, String b, Options o) {
        int p = 0, n = Math.min(a.length(), b.length());
        if (a.length() > LONG || b.length() > LONG) {
            while (p < n && a.charAt(p) == b.charAt(p)) p++;
            int s = 0;
            while (s < n - p && a.charAt(a.length() - 1 - s) == b.charAt(b.length() - 1 - s)) s++;
            return new int[][]{{p, a.length() - s}, {p, b.length() - s}};
        }
        int[] x = words(a), y = words(b);
        int[] ids = new int[x.length + y.length - 2];
        boolean[] gone = new boolean[x.length], added = new boolean[y.length];
        long seed = ThreadLocalRandom.current().nextLong() | 1;
        Ids all = new Ids(ids.length);
        int[] i = ids(a, x, o, seed, all), k = ids(b, y, o, seed, all);
        try {
            new Lines(i, k, gone, added, Stop.NEVER).run();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        int same = 0;
        for (int w = 0; w < i.length; w++) if (!gone[w] && !a.substring(x[w], x[w + 1]).trim().isEmpty()) same += x[w + 1] - x[w];
        int letters = Math.max(a.trim().length(), b.trim().length());
        // Two lines with next to nothing in common: colors on every other letter only confuse.
        if (same * 5 < letters) return new int[][]{{0, a.length()}, {0, b.length()}};
        return new int[][]{parts(a, x, gone, o), parts(b, y, added, o)};
    }

    private static int[] words(String s) {
        int[] at = new int[s.length() + 1];
        int n = 0;
        for (int i = 0; i < s.length(); ) {
            at[n++] = i;
            char c = s.charAt(i++);
            if (Syntax.letter(c) || c >= '0' && c <= '9' || c >= 0x80 && Character.isLetterOrDigit(c) && c < 0x3000) {
                while (i < s.length() && (Syntax.letter(s.charAt(i)) || s.charAt(i) >= '0' && s.charAt(i) <= '9' || s.charAt(i) >= 0x80 && Character.isLetterOrDigit(s.charAt(i)) && s.charAt(i) < 0x3000)) i++;
            } else if (c == ' ' || c == '\t') {
                while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) i++;
            } else if (Character.isHighSurrogate(c) && i < s.length() && Character.isLowSurrogate(s.charAt(i))) {
                i++;
            }
        }
        at[n++] = s.length();
        return Arrays.copyOf(at, n);
    }

    private static int[] ids(String s, int[] at, Options o, long seed, Ids all) {
        int[] out = new int[at.length - 1];
        for (int i = 0; i < out.length; i++) {
            long h = seed;
            if (o.spaces && s.charAt(at[i]) <= ' ') h = mix(h, ' ');
            else for (int k = at[i]; k < at[i + 1]; k++) h = mix(h, o.letters ? Character.toLowerCase(Character.toUpperCase(s.charAt(k))) : s.charAt(k));
            out[i] = all.of(h, false);
        }
        return out;
    }

    private static int[] parts(String s, int[] at, boolean[] changed, Options o) {
        int[] out = new int[at.length * 2];
        int n = 0;
        for (int i = 0; i + 1 < at.length; i++) {
            if (!changed[i]) continue;
            int from = at[i];
            while (i + 1 < at.length && changed[i]) i++;
            int to = at[i];
            if (o.spaces && s.substring(from, to).trim().isEmpty()) continue;
            // A single space between two changed words belongs to the change.
            if (n > 0 && s.substring(out[n - 1], from).trim().isEmpty()) {
                out[n - 1] = to;
            } else {
                out[n++] = from;
                out[n++] = to;
            }
        }
        return Arrays.copyOf(out, n);
    }
}
