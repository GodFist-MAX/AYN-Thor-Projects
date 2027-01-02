package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class CompareTest {
    private static String hunks(String a, String b, Compare.Options o) throws IOException {
        List<Compare.Hunk> all = Compare.lines(Rope.of(a), Rope.of(b), o, Stop.NEVER);
        all.removeIf(h -> h.quiet);
        return all.toString();
    }

    private static String hunks(String a, String b) throws IOException {
        return hunks(a, b, new Compare.Options());
    }

    @Test
    public void smallTexts() throws IOException {
        Check.same("[]", hunks("", ""));
        Check.same("[]", hunks("a\nb", "a\r\nb"));
        Check.same("[0-1:0-1]", hunks("a", ""));
        Check.same("[1-2:1-1]", hunks("a\nb\nc", "a\nc"));
        Check.same("[1-1:1-2]", hunks("a\nc", "a\nb\nc"));
        Check.same("[0-1:0-1, 2-2:2-3]", hunks("x\nb\nc", "y\nb\nz\nc"));
    }

    @Test
    public void whatDoesNotCount() throws IOException {
        Compare.Options o = new Compare.Options();
        o.spaces = true;
        Check.same("[]", hunks("  a  b\nc", "a b \nc", o));
        Check.same("[0-1:0-1]", hunks("a b", "ab", o));
        o = new Compare.Options();
        o.letters = true;
        Check.same("[]", hunks("Stra\u00DFe ABC", "stra\u00DFe abc", o));
        o = new Compare.Options();
        o.emptyLines = true;
        Check.same("[]", hunks("a\n\n\nb", "a\nb", o));
        Check.same("[1-3:1-2]", hunks("a\n\nx\nb", "a\ny\nb", o));
    }

    /** A new block goes where somebody would have typed it. */
    @Test
    public void blocksStayWhole() throws IOException {
        Check.same("[3-3:3-6]", hunks("a {\n  x\n}\nz", "a {\n  x\n}\nb {\n  x\n}\nz"));
        Check.same("[2-2:2-4]", hunks("x\n\ny\n", "x\n\nn\n\ny\n"));
    }

    private static List<String> lines(Random r, int n, int kinds) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(r.nextInt(3) == 0 ? "" : "line " + r.nextInt(kinds));
        return out;
    }

    private static List<String> changed(List<String> a, Random r, int times) {
        List<String> b = new ArrayList<>(a);
        for (int i = 0; i < times; i++) {
            int at = b.isEmpty() ? 0 : r.nextInt(b.size());
            int what = r.nextInt(3);
            if (what == 0 || b.isEmpty()) b.add(at, "new " + r.nextInt(50));
            else if (what == 1) b.remove(at);
            else b.set(at, "other " + r.nextInt(50));
        }
        return b;
    }

    /** What is outside of the changes is equal, and both sides are covered. */
    private static int verify(List<String> a, List<String> b, List<Compare.Hunk> hunks) {
        int i = 0, k = 0, size = 0;
        for (Compare.Hunk h : hunks) {
            Check.same(h.aFrom - i, h.bFrom - k, "as many equal lines on both sides");
            while (i < h.aFrom) Check.same(a.get(i++), b.get(k++));
            i = h.aTo;
            k = h.bTo;
            size += h.aTo - h.aFrom + h.bTo - h.bFrom;
        }
        Check.same(a.size() - i, b.size() - k, "as many equal lines at the end");
        while (i < a.size()) Check.same(a.get(i++), b.get(k++));
        return size;
    }

    @Test
    public void randomTexts() throws IOException {
        for (int seed = 0; seed < 400; seed++) {
            Random r = new Random(seed);
            List<String> a = lines(r, 1 + r.nextInt(seed < 300 ? 30 : 3000), 1 + r.nextInt(60));
            int times = r.nextInt(a.size() / 3 + 2);
            List<String> b = r.nextInt(8) == 0 ? lines(r, a.size(), 20) : changed(a, r, times);
            if (b.isEmpty()) b.add("");
            Rope x = Rope.of(String.join("\n", a)), y = Rope.of(String.join("\n", b));
            List<Compare.Hunk> hunks = Compare.lines(x, y, new Compare.Options(), Stop.NEVER);
            int size = verify(a, b, hunks);
            if (a.size() <= 30) {
                int best = shortest(a, b);
                Check.that(size >= best && size <= best * 2 + 4, "seed " + seed + ": " + size + " changed lines where " + best + " would do");
            }
            for (int around : new int[]{-1, 0, 3}) {
                Compare.Rows rows = Compare.rows(x, y, hunks, around, Stop.NEVER);
                int i = 0, k = 0;
                for (int n = 0; n < rows.count(); n++) {
                    if (rows.kind(n) == Compare.Rows.FOLDED) {
                        Check.same(i, rows.a(n));
                        Check.same(k, rows.b(n));
                        i += rows.folded(n);
                        k += rows.folded(n);
                        Check.that(rows.folded(n) > 1, "a fold leaves out more than one line");
                        continue;
                    }
                    if (rows.a(n) >= 0) Check.same(i++, rows.a(n));
                    if (rows.b(n) >= 0) Check.same(k++, rows.b(n));
                    boolean same = rows.a(n) >= 0 && rows.b(n) >= 0 && x.line(rows.a(n)).equals(y.line(rows.b(n)));
                    Check.that(same || rows.kind(n) != Compare.Rows.SAME, "a row that says same is the same");
                }
                Check.same(a.size(), i, "all lines are shown");
                Check.same(b.size(), k, "all lines are shown");
            }
        }
    }

    @Test
    public void emptyLinesDontCount() throws IOException {
        Rope a = Rope.of("one\n\n\n\ntwo\nthree\nfour"), b = Rope.of("one\ntwo\n\nthree\nfive");
        Compare.Options o = new Compare.Options();
        o.emptyLines = true;
        Compare.Rows r = Compare.rows(a, b, Compare.lines(a, b, o, Stop.NEVER), -1, Stop.NEVER);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < r.count(); i++) s.append(r.a(i)).append('/').append(r.b(i)).append(r.kind(i) == Compare.Rows.SAME ? " " : "! ");
        Check.same("0/0 1/-1 2/-1 3/-1 4/1 -1/2 5/3 6/4! ", s.toString());
        Check.same(1, r.hunks.length);
        Check.same(7, r.hunks[0]);
        Check.same(6, r.of.get(0).aFrom);
    }

    @Test
    public void findsALineAgain() throws Exception {
        StringBuilder x = new StringBuilder(), y = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            x.append("line ").append(i).append('\n');
            if (i == 20) y.append("new\n");
            y.append(i == 30 ? "other" : "line " + i).append('\n');
        }
        Rope a = Rope.of(x), b = Rope.of(y);
        List<Compare.Hunk> h = Compare.lines(a, b, new Compare.Options(), Stop.NEVER);
        Compare.Rows all = Compare.rows(a, b, h, -1, Stop.NEVER), few = Compare.rows(a, b, h, 3, Stop.NEVER);
        for (int i = 0; i < 40; i++) {
            Check.same(i, all.a(all.row(i, -1)));
            int r = few.row(i, -1);
            Check.that(few.a(r) == i || few.kind(r) == Compare.Rows.FOLDED && few.a(r) < i && i < few.a(r) + few.folded(r), "line " + i);
        }
        Check.same(20, all.b(all.row(-1, 20)));
        Check.same(20, few.b(few.row(-1, 20)));
        Check.same(0, few.hunk(few.row(-1, 20)));
    }

    @Test
    public void foldsOpen() throws IOException {
        StringBuilder a = new StringBuilder(), b = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            a.append("line ").append(i).append('\n');
            b.append(i == 50 ? "other" : "line " + i).append('\n');
        }
        Rope x = Rope.of(a), y = Rope.of(b);
        Compare.Rows r = Compare.rows(x, y, Compare.lines(x, y, new Compare.Options(), Stop.NEVER), 3, Stop.NEVER);
        Check.same(9, r.count());
        Check.same(Compare.Rows.FOLDED, r.kind(0));
        Check.same(47, r.folded(0));
        Check.same(4, r.hunks[0]);
        Check.same(0, r.hunk(0));
        Check.same(0, r.hunk(8));
        r = r.unfold(0);
        Check.same(55, r.count());
        Check.same(50, r.hunks[0]);
        Check.same(Compare.Rows.CHANGED, r.kind(50));
        Check.same(51, r.end(0));
        for (int i = 0; i < 50; i++) Check.same(i, r.a(i));
        Check.same(Compare.Rows.FOLDED, r.kind(54));
        r = r.unfold(54);
        Check.same(x.lines(), r.count());
        for (int i = 0; i < r.count(); i++) Check.that(r.a(i) == i && r.b(i) == i && r.kind(i) != Compare.Rows.FOLDED, "row " + i);
    }

    private static int shortest(List<String> a, List<String> b) {
        int[][] l = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) for (int k = b.size() - 1; k >= 0; k--) l[i][k] = a.get(i).equals(b.get(k)) ? l[i + 1][k + 1] + 1 : Math.max(l[i + 1][k], l[i][k + 1]);
        return a.size() + b.size() - 2 * l[0][0];
    }

    private static String inside(String a, String b) {
        int[][] p = Compare.inside(a, b, new Compare.Options());
        StringBuilder out = new StringBuilder();
        for (int side = 0; side < 2; side++) {
            String s = side == 0 ? a : b;
            int at = 0;
            for (int i = 0; i < p[side].length; i += 2) {
                out.append(s, at, p[side][i]).append('[').append(s, p[side][i], p[side][i + 1]).append(']');
                at = p[side][i + 1];
            }
            out.append(s.substring(at)).append(side == 0 ? " > " : "");
        }
        return out.toString();
    }

    @Test
    public void wordsInsideALine() {
        Check.same("int [size] = 1; > int [count] = 1;", inside("int size = 1;", "int count = 1;"));
        Check.same("return a; > return a[ + b];", inside("return a;", "return a + b;"));
        Check.same("the [old house] is red > the [new car] is red", inside("the old house is red", "the new car is red"));
        Check.same("[abc def] > [xyz]", inside("abc def", "xyz"));
        Check.same(" > ", inside("", ""));
        String big = "x".repeat(30_000);
        Check.same(big + "[a]" + big + " > " + big + "[b]" + big, inside(big + "a" + big, big + "b" + big));
    }

    @Test
    public void linesGoWithTheOnesLikeThem() throws IOException {
        Rope a = Rope.of("int width = 5;\nint height = 6;"), b = Rope.of("// the size\nint width = 7;\nint height = 8;");
        Compare.Rows r = Compare.rows(a, b, Compare.lines(a, b, new Compare.Options(), Stop.NEVER), -1, Stop.NEVER);
        Check.same(3, r.count());
        Check.same(Compare.Rows.ADDED, r.kind(0));
        Check.same(0, r.a(1));
        Check.same(1, r.b(1));
        Check.same(Compare.Rows.CHANGED, r.kind(2));
    }

    @Test(seconds = 120)
    public void largeAndQuiteDifferentTexts() throws IOException {
        Random r = new Random(3);
        StringBuilder a = new StringBuilder(), b = new StringBuilder(), c = new StringBuilder();
        for (int i = 0; i < 300_000; i++) {
            String l = "value " + r.nextInt(1_000_000) + "\n";
            a.append(l);
            if (r.nextInt(50) > 0) b.append(l);
            if (r.nextInt(50) == 0) b.append("new ").append(i).append('\n');
            c.append("x ").append(r.nextInt(40)).append('\n');
        }
        long t = System.nanoTime();
        List<Compare.Hunk> h = Compare.lines(Rope.of(a), Rope.of(b), new Compare.Options(), Stop.NEVER);
        Check.that(h.size() > 5000 && h.size() < 13_000, h.size() + " changes");
        long ms = (System.nanoTime() - t) / 1_000_000;
        t = System.nanoTime();
        String few = c.toString();
        StringBuilder mixed = new StringBuilder();
        for (int i = 0; i < 300_000; i++) mixed.append("x ").append(r.nextInt(40)).append('\n');
        Compare.lines(Rope.of(few), Rope.of(mixed), new Compare.Options(), Stop.NEVER);
        long worst = (System.nanoTime() - t) / 1_000_000;
        Check.that(ms < 15_000 && worst < 60_000, "took " + ms + " and " + worst + " ms");
        System.out.println("      300,000 lines: " + ms + " ms, with nothing in order: " + worst + " ms");
    }
}
