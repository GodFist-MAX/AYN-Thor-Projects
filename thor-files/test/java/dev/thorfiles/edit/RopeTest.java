package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.nio.charset.StandardCharsets;
import java.util.Random;

public final class RopeTest {
    private static final String[] PIECES = {"\n", "\r\n", "\r", "a", "word ", "ü", "\uD83D\uDE00", "some longer text with nothing special in it ", "\n\n", "\r\r\n\n", "x\r"};

    static String random(Random r, int pieces) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pieces; i++) b.append(PIECES[r.nextInt(PIECES.length)]);
        return b.toString();
    }

    private static void compare(String want, Rope got) {
        Check.same(want.length(), got.length());
        Check.same(want, got.toString());
        Check.same(Rope.breaks(want), got.breaks(), "breaks");
        Check.that(got.balanced(), "balanced");
    }

    /** Where every line of a text starts, found the plain way. */
    private static void lines(String want, Rope got, Random r) {
        int line = 0, start = 0;
        for (int i = 0; i <= want.length(); i++) {
            boolean over = i > 0 && (want.charAt(i - 1) == '\n' || want.charAt(i - 1) == '\r' && (i == want.length() || want.charAt(i) != '\n'));
            if (over) {
                line++;
                start = i;
                Check.same(start, got.lineStart(line), "start of line " + line);
                int end = i - (want.charAt(i - 1) == '\n' && i > 1 && want.charAt(i - 2) == '\r' ? 2 : 1);
                Check.same(end, got.lineEnd(line - 1), "end of line " + (line - 1));
            }
            if (r.nextInt(4) == 0 || i == want.length()) Check.same(line, got.lineAt(i), "line at " + i);
        }
        Check.same(line + 1, got.lines());
        Check.same(want.length(), got.lineEnd(line));
    }

    @Test
    public void randomChangesMatchAStringBuilder() {
        for (int seed = 0; seed < 30; seed++) {
            Random r = new Random(seed);
            StringBuilder want = new StringBuilder(random(r, seed * 200));
            Rope got = seed % 2 == 0 ? Rope.of(want) : loaded(want.toString());
            for (int i = 0; i < 200; i++) {
                int from = r.nextInt(want.length() + 1), to = Math.min(want.length(), from + (r.nextInt(5) == 0 ? r.nextInt(5000) : r.nextInt(6)));
                // A pair of surrogates stays together, as it does in the editor.
                if (from > 0 && from < want.length() && Character.isLowSurrogate(want.charAt(from))) from--;
                if (to > from && to < want.length() && Character.isLowSurrogate(want.charAt(to))) to++;
                to = Math.max(from, to);
                String with = random(r, r.nextInt(3) == 0 ? r.nextInt(2000) : r.nextInt(4));
                want.replace(from, to, with);
                got = got.replace(from, to, with);
            }
            compare(want.toString(), got);
            if (seed % 5 < 2) lines(want.toString(), got, r);
        }
    }

    static Rope loaded(String s) {
        try {
            return Load.as(new Bytes.InMemory(s.getBytes(StandardCharsets.UTF_8)), Encoding.UTF_8, false, null, Stop.NEVER).text;
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void partsAndOldTextsStay() {
        Random r = new Random(7);
        String s = random(r, 6000);
        Rope all = loaded(s);
        for (int i = 0; i < 300; i++) {
            int from = TextDoc.snap(all, r.nextInt(s.length())), to = TextDoc.snap(all, from + r.nextInt(s.length() - from));
            compare(s.substring(from, to), all.part(from, to));
            Check.same(s.substring(from, to), all.text(from, to));
        }
        Rope before = all;
        Rope after = all.replace(10, 20, "new");
        Check.same(s, before.toString());
        Check.same(s.substring(0, 10) + "new" + s.substring(20), after.toString());
    }

    @Test
    public void typingKeepsTheTreeSmall() {
        Rope t = loaded("x".repeat(1 << 20));
        int at = 500_000;
        for (int i = 0; i < 20_000; i++) t = t.replace(at + i, at + i, "k");
        int[] n = {0};
        t.leaves(l -> n[0]++);
        Check.that(n[0] < 320, "few parts, not " + n[0]);
        Check.same((1 << 20) + 20_000, t.length());
        Check.that(t.height() < 14, "flat");
    }

    @Test
    public void walkStartsAnywhere() {
        String s = random(new Random(3), 9000);
        Rope t = loaded(s);
        for (int from : new int[]{0, 1, 4095, 4096, 5000, s.length() - 1, s.length()}) {
            Rope.Walk w = new Rope.Walk(t, from);
            StringBuilder b = new StringBuilder();
            int first = -1;
            for (Rope.Leaf l = w.next(); l != null; l = w.next()) {
                if (first < 0) first = w.at;
                b.append(l.once());
            }
            Check.that(first <= from, "starts at or before " + from);
            Check.same(s.substring(first), b.toString());
        }
    }

    @Test
    public void linesInTurn() {
        for (int seed = 0; seed < 20; seed++) {
            Random r = new Random(seed);
            Rope t = loaded(random(r, 4000));
            for (int i = 0; i < 30; i++) {
                int at = TextDoc.snap(t, r.nextInt(t.length()));
                t = t.replace(at, at, r.nextBoolean() ? "\n" : "\r");
            }
            int from = r.nextInt(t.lines()), line = from;
            Rope.Lines lines = new Rope.Lines(t, from, 1 << 20);
            for (String l = lines.next(); l != null; l = lines.next()) Check.same(t.line(line++), l, "line " + (line - 1));
            Check.same(t.lines(), line);
            lines = new Rope.Lines(t, 0, 7);
            line = 0;
            for (String l = lines.next(); l != null; l = lines.next()) {
                String whole = t.line(line++);
                Check.same(whole.substring(0, Math.min(7, whole.length())), l);
            }
        }
    }

    @Test
    public void emptyText() {
        Check.same(1, Rope.EMPTY.lines());
        Check.same(0, Rope.EMPTY.lineAt(0));
        Check.same("", Rope.EMPTY.line(0));
        Check.same("a", Rope.EMPTY.replace(0, 0, "a").toString());
        Check.same("", Rope.of("abc").replace(0, 3, "").toString());
    }
}
