package dev.thorfiles.edit;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

public final class SearchTest {
    private static Search plain(String s) {
        return Search.of(s, false, false, false, LineEnd.LF);
    }

    private static Search regex(String s) {
        return Search.of(s, true, false, true, LineEnd.LF);
    }

    private static String all(Search s, String text) {
        Search.Hits h = s.all(Rope.of(text), 1000, Stop.NEVER);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < h.count(); i++) b.append(h.from(i)).append('-').append(h.to(i)).append(' ');
        return b.toString().trim();
    }

    private static String replaced(Search s, String text, String with) {
        Rope t = Rope.of(text);
        return s.replaceAll(t, 0, t.length(), with, Stop.NEVER).apply(t).toString();
    }

    @Test
    public void plainText() {
        Check.same("0-3 8-11", all(plain("abc"), "ABC xyz abc"));
        Check.same("8-11", all(Search.of("abc", true, false, false, LineEnd.LF), "ABC xyz abc"));
        Check.same("4-7", all(Search.of("abc", false, true, false, LineEnd.LF), "abcd Abc? xabc".substring(1)));
        Check.same("0-2 2-4", all(plain("aa"), "aaaaa"));
        Check.same("0-3", all(plain("ÄÖÜ"), "äöü"));
        Check.same("", all(plain("abc"), ""));
        Check.same("2-4", all(plain("\uD83D\uDE00"), "a \uD83D\uDE00"));
    }

    @Test
    public void plainMatchesTheSlowWayInLargeTexts() {
        for (int seed = 0; seed < 12; seed++) {
            Random r = new Random(seed);
            StringBuilder b = new StringBuilder();
            int n = (1 << 18) + r.nextInt(1 << 19);
            String letters = "abAB \n";
            for (int i = 0; i < n; i++) b.append(letters.charAt(r.nextInt(letters.length())));
            String text = b.toString(), low = text.toLowerCase();
            Rope rope = RopeTest.loaded(text);
            int length = 1 + r.nextInt(14), at = r.nextInt(n - length);
            String needle = low.substring(at, at + length);
            Search.Hits h = plain(needle).all(rope, Integer.MAX_VALUE, Stop.NEVER);
            int k = 0;
            for (int i = low.indexOf(needle); i >= 0; i = low.indexOf(needle, i + length)) {
                Check.that(k < h.count(), "hit " + k + " at " + i + " is there, seed " + seed);
                Check.same(i, h.from(k++), "seed " + seed);
            }
            Check.same(k, h.count(), "seed " + seed);
            for (int i = 0; i < 20; i++) {
                int from = r.nextInt(n);
                Search.Hit next = plain(needle).next(rope, from, Stop.NEVER), before = plain(needle).previous(rope, from, Stop.NEVER);
                Check.same(low.indexOf(needle, from), next == null ? -1 : next.from);
                if (length > 9) Check.same(from == 0 ? -1 : low.lastIndexOf(needle, from - 1), before == null ? -1 : before.from);
            }
        }
    }

    @Test
    public void expressions() {
        Check.same("0-1 4-5", all(regex("^."), "abc\ndef"));
        Check.same("2-3 6-7", all(regex(".$"), "abc\ndef"));
        Check.same("1-5", all(regex("b[\\s\\S]*d"), "abc\nd\n"));
        Check.same("3-4", all(Search.of("\\n", true, false, true, LineEnd.LF), "abc\ndef"));
        Check.same("3-5", all(Search.of("\\n", true, false, true, LineEnd.CRLF), "abc\r\ndef"));
        Check.same("1-5", all(Search.of("b\\nd", true, false, true, LineEnd.CRLF), "ab\r\nde"));
        Check.same("0-3", all(Search.of("ABC", false, true, true, LineEnd.LF), "abc abcd"));
        Check.same("2-4", all(regex("\\Q\\n\\E"), "a \\n"));
        Check.fails(PatternSyntaxException.class, () -> regex("(a"));
    }

    @Test
    public void expressionsInLargeTexts() {
        StringBuilder b = new StringBuilder();
        Random r = new Random(1);
        while (b.length() < 3 << 20) b.append("key").append(r.nextInt(1000)).append(" = value").append(r.nextInt(1000)).append('\n');
        String text = b.toString();
        Rope rope = RopeTest.loaded(text);
        for (String p : new String[]{"^key(\\d)\\1 = ", "7\\nkey7\\d*", "$", "value9+$"}) {
            Search.Hits h = regex(p).all(rope, Integer.MAX_VALUE, Stop.NEVER);
            Matcher m = Pattern.compile(p, Pattern.MULTILINE).matcher(text);
            int k = 0;
            while (m.find()) {
                Check.that(k < h.count(), p + " hit " + k);
                Check.same(m.start(), h.from(k), p + " hit " + k);
                Check.same(m.end(), h.to(k++), p);
            }
            Check.same(k, h.count(), p);
        }
        Search.Hit last = regex("^key").previous(rope, text.length(), Stop.NEVER);
        Check.same(text.lastIndexOf("\nkey") + 1, last.from);
    }

    @Test
    public void replacing() {
        Check.same("x-x-x", replaced(plain("abc"), "abc-ABC-Abc", "x"));
        Check.same("$1", replaced(plain("abc"), "abc", "$1"));
        Check.same("b=a, d=c", replaced(regex("(\\w)=(\\w)"), "a=b, c=d", "$2=$1"));
        Check.same("a\n\tb$1", replaced(regex("-(.)"), "a-b", "\\n\\t$1\\$1"));
        Check.same("a\r\nb", replaced(Search.of(",", true, false, true, LineEnd.CRLF), "a,b", "\\n"));
        Check.same("> a\n> b\n", replaced(regex("^"), "a\nb\n", "> "));
        Check.same("a12", replaced(regex("(x)"), "ax2", "1"));
        Check.fails(PatternSyntaxException.class, () -> regex("(a)").check("$2"));
        Rope t = Rope.of("one two one");
        Check.same("one two 1", plain("one").replaceAll(t, 3, 11, "1", Stop.NEVER).apply(t).toString());
        Search s = regex("(o)(n)e");
        Check.same("no", s.replacement(t, s.next(t, 2, Stop.NEVER), "$2$1"));
    }

    @Test
    public void replacingThousandsKeepsBrokenBytes() throws Exception {
        byte[] b = "abc \u00E4 x\n".repeat(20_000).getBytes(StandardCharsets.UTF_8);
        b[50_004] = (byte) 0xFF;
        Load.Result l = EncodingTest.load(b);
        Edits e = plain("x").replaceAll(l.text, 0, l.text.length(), "yy", Stop.NEVER);
        Check.same(20_000, e.count());
        Rope t = e.apply(l.text);
        byte[] got = EncodingTest.save(t, l.encoding);
        int broken = 0;
        for (byte c : got) if (c == (byte) 0xFF) broken++;
        Check.same(1, broken);
        Check.same(b.length + 20_000, got.length);
        for (int i = 0; i < e.count(); i += 997) {
            Check.same('y', t.charAt(e.moved(e.from(i), false)));
            Check.same(e.moved(e.from(i), false) + 2, e.moved(e.from(i), true));
            Check.same('\n', t.charAt(e.moved(e.to(i), false)));
        }
    }

    /** With nothing left, the next thing that the screen needs would end the app. */
    @Test
    public void replacingLeavesMemoryForTheScreen() {
        if (EditFileTest.large()) return;
        Rope t = Rope.of("x\n".repeat(20_000));
        Edits all = plain("x").replaceAll(t, 0, t.length(), "y", Stop.NEVER);
        List<byte[]> full = EditFileTest.fill(20);
        int refused = 0;
        try {
            plain("x").replaceAll(t, 0, t.length(), "y", Stop.NEVER);
        } catch (OutOfMemoryError e) {
            refused++;
        }
        try {
            all.apply(t);
        } catch (OutOfMemoryError e) {
            refused++;
        }
        full.clear();
        Check.same(2, refused);
        Check.same("y\n".repeat(20_000), plain("x").replaceAll(t, 0, t.length(), "y", Stop.NEVER).apply(t).toString());
    }

    @Test
    public void stops() {
        Rope t = RopeTest.loaded("abc\n".repeat(1 << 19));
        int[] n = {0};
        Stop after = new Stop() {
            @Override
            public boolean stopped() {
                return ++n[0] > 2;
            }

            @Override
            public void onStop(Runnable close) {
            }
        };
        Check.that(plain("b").all(t, Integer.MAX_VALUE, after).count() < 1 << 19, "ended early");
    }
}
