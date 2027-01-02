package dev.thorfiles.edit;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Stop;

/**
 * A file is opened, something is changed in one place or in many, and the file is saved. Every other byte has to be as
 * before: in any encoding, with and without bytes that fit no character, with all kinds of line ends.
 */
public final class BytesStayTest {
    private static final String[] STEPS = {"Shift_JIS", "EUC-JP", "GB18030", "Big5", "EUC-KR"};
    private static final String[] WORDS = {"\u65E5\u672C", "\u65E5\u672C", "\u4E2D\u6587", "\u4E2D\u6587", "\uD55C\uAD6D"};
    private static final int[] SECOND = {0x0A, 0x20, 0x22, 0x31, 0x39, 0x3C, 0x40, 0x41, 0x5C, 0x61, 0x7E, 0x80, 0x81, 0x8E, 0x8F,
            0xA0, 0xA1, 0xB0, 0xC4, 0xE0, 0xF5, 0xFE, 0xFF};

    private final File drafts = new File(Check.folder(), "drafts");
    private final EditFileTest.TestKeys keys = new EditFileTest.TestKeys();
    private final MemorySource source = new MemorySource("test");

    private interface Change {
        void make(EditFile f, Random r);
    }

    /** What the file has after the change was saved. */
    private byte[] after(byte[] file, Encoding as, Random r, Change change) throws IOException {
        source.put("/a.txt", file);
        EditFile f = EditFile.open(source, "/a.txt", drafts, keys, as, null, null, Stop.NEVER);
        try {
            change.make(f, r);
            EditFile.Saving s = f.saving();
            s.run(Stop.NEVER);
            s.done();
            return source.get("/a.txt");
        } finally {
            f.close(false);
        }
    }

    /** Characters of this encoding as the bytes that stand for them in files, also where a character has two forms. */
    private static byte[][] characters(Encoding e, Random r) {
        List<byte[]> all = new ArrayList<>();
        Charset c = e.charset;
        for (int i = 0; i < 10_000 && all.size() < 200; i++) {
            byte[] b;
            switch (e.shape) {
                case ONE_BYTE:
                    b = new byte[]{(byte) (128 + r.nextInt(128))};
                    break;
                case UTF16:
                    b = new String(Character.toChars(r.nextInt(8) == 0 ? 0x1F300 + r.nextInt(300) : 0xA1 + r.nextInt(0x3000))).getBytes(c);
                    break;
                case UTF8: {
                    int k = r.nextInt(3);
                    b = new String(Character.toChars(k == 0 ? 0xA1 + r.nextInt(0x600) : k == 1 ? 0x3041 + r.nextInt(5000) : 0x1F300 + r.nextInt(300))).getBytes(c);
                    break;
                }
                default:
                    b = new byte[]{(byte) (0x81 + r.nextInt(0x7E)), (byte) (0x40 + r.nextInt(0xBF))};
                    if (r.nextInt(4) > 0) break;
                    if (c.name().equals("EUC-JP")) b = new byte[]{(byte) 0x8F, (byte) (0xA1 + r.nextInt(0x5E)), (byte) (0xA1 + r.nextInt(0x5E))};
                    if (c.name().equals("GB18030")) b = new byte[]{(byte) (0x81 + r.nextInt(0x7E)), (byte) (0x30 + r.nextInt(10)), (byte) (0x81 + r.nextInt(0x7E)), (byte) (0x30 + r.nextInt(10))};
            }
            String s = new String(b, c);
            boolean one = s.length() == 1 || s.length() == 2 && Character.isHighSurrogate(s.charAt(0));
            if (one && s.indexOf('\uFFFD') < 0) all.add(b);
        }
        return all.toArray(new byte[0][]);
    }

    /** brokenIn: after how many characters there are some bytes that fit none, and halves of some; 0: never. */
    private static byte[] document(Encoding e, Random r, int size, int brokenIn) {
        byte[][] own = characters(e, r);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(e.mark, 0, e.mark.length);
        Charset c = e.charset;
        while (b.size() < size) {
            byte[] next;
            int k = r.nextInt(100);
            if (k < 3) next = (r.nextBoolean() ? "\n" : r.nextBoolean() ? "\r\n" : "\r").getBytes(c);
            else if (k < 55 || own.length == 0) next = String.valueOf((char) (' ' + r.nextInt(95))).getBytes(c);
            else next = own[r.nextInt(own.length)];
            b.write(next, 0, next.length);
            if (brokenIn == 0 || r.nextInt(brokenIn) > 0) continue;
            if (e.shape == Encoding.Shape.UTF16) {
                int half = 0xD800 + r.nextInt(0x800);
                b.write(e.bigEndian ? half >> 8 : half);
                b.write(e.bigEndian ? half : half >> 8);
            } else {
                for (int n = 1 + r.nextInt(3); n > 0; n--) b.write(128 + r.nextInt(128));
            }
        }
        return b.toByteArray();
    }

    /** Null if one of the two is the other one with something in between, and else what is different. */
    private static String difference(byte[] a, byte[] b) {
        int from = 0, to = 0, n = Math.min(a.length, b.length);
        while (from < n && a[from] == b[from]) from++;
        while (to < n - from && a[a.length - 1 - to] == b[b.length - 1 - to]) to++;
        return from + to == n ? null : hex(a, from, a.length - to) + "became " + hex(b, from, b.length - to);
    }

    private static String hex(byte[] b, int from, int to) {
        StringBuilder s = new StringBuilder();
        for (int i = from; i < to && i < from + 24; i++) s.append(String.format("%02x ", b[i]));
        return s + (to > from + 24 ? "… (" + (to - from) + " bytes) " : "");
    }

    private void all(int brokenIn, Change change) {
        List<String> bad = new ArrayList<>();
        for (Encoding e : Encoding.choices()) {
            // These are decoded at once, and one with broken bytes can't come back as it was.
            if (e.shape == Encoding.Shape.WHOLE && brokenIn > 0) continue;
            for (int i = 0; i < 60; i++) {
                Random r = new Random(e.label().hashCode() * 31L + i);
                byte[] file = document(e, r, 200 + r.nextInt(12_000), brokenIn);
                String wrong;
                try {
                    wrong = difference(file, after(file, e, r, change));
                } catch (IOException | RuntimeException x) {
                    wrong = x.toString();
                }
                if (wrong == null) continue;
                bad.add(e.label() + ", file " + i + ": " + wrong);
                break;
            }
        }
        Check.same(new ArrayList<>(), bad);
    }

    private static void type(EditFile f, Random r) {
        int at = TextDoc.snap(f.doc.text(), r.nextInt(f.doc.text().length() + 1));
        f.doc.replace(at, at, "x", TextDoc.Kind.TYPE);
    }

    private static void delete(EditFile f, Random r) {
        Rope t = f.doc.text();
        int at = TextDoc.snap(t, r.nextInt(t.length())), to = at + 1;
        while (to < t.length() && TextDoc.snap(t, to) != to) to++;
        f.doc.replace(at, to, "", TextDoc.Kind.DELETE);
    }

    @Test(seconds = 300)
    public void oneLetterMore() {
        all(0, BytesStayTest::type);
    }

    @Test(seconds = 300)
    public void oneLetterMoreInAFileWithBrokenBytes() {
        all(120, BytesStayTest::type);
    }

    @Test(seconds = 300)
    public void oneLetterLessInAFileWithBrokenBytes() {
        all(120, BytesStayTest::delete);
    }

    private static final String[] ENDS = {"\n", "\r\n", "\r"};

    /** Two files that only differ in what stands at some places. brokenIn: as above. */
    private static byte[][] pair(Encoding e, Random r, int places, int brokenIn, String[] before, String after) {
        byte[][] own = characters(e, r);
        Charset c = e.charset;
        ByteArrayOutputStream a = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        a.write(e.mark, 0, e.mark.length);
        b.write(e.mark, 0, e.mark.length);
        for (int i = 0; i < places; i++) {
            for (int k = 1 + r.nextInt(40); k > 0; k--) {
                byte[] next = own.length == 0 || r.nextInt(3) == 0 ? String.valueOf((char) ('A' + r.nextInt(20))).getBytes(c) : own[r.nextInt(own.length)];
                if (brokenIn > 0 && r.nextInt(brokenIn) == 0) {
                    if (e.shape == Encoding.Shape.UTF16) {
                        int half = 0xD800 + r.nextInt(0x800);
                        next = new byte[]{(byte) (e.bigEndian ? half >> 8 : half), (byte) (e.bigEndian ? half : half >> 8)};
                    } else {
                        next = new byte[]{(byte) (128 + r.nextInt(128)), ' ', ' ', ' '};
                    }
                }
                a.write(next, 0, next.length);
                b.write(next, 0, next.length);
            }
            byte[] x = before[r.nextInt(before.length)].getBytes(c), y = after.getBytes(c);
            a.write(x, 0, x.length);
            b.write(y, 0, y.length);
        }
        return new byte[][]{a.toByteArray(), b.toByteArray()};
    }

    private void many(int places, int brokenIn, String[] before, String with, Change change) {
        List<String> bad = new ArrayList<>();
        for (Encoding e : Encoding.choices()) {
            if (e.shape == Encoding.Shape.WHOLE && brokenIn > 0) continue;
            for (int i = 0; i < 40; i++) {
                Random r = new Random(e.label().hashCode() * 31L + i);
                byte[][] p = pair(e, r, places, brokenIn, before, with);
                String wrong;
                try {
                    byte[] now = after(p[0], e, r, change);
                    wrong = Arrays.equals(p[1], now) ? null : String.valueOf(difference(p[1], now));
                } catch (IOException | RuntimeException x) {
                    wrong = x.toString();
                }
                if (wrong == null) continue;
                bad.add(e.label() + ", file " + i + ": " + wrong);
                break;
            }
        }
        Check.same(new ArrayList<>(), bad);
    }

    private static void replaceAll(EditFile f, Random r) {
        Rope t = f.doc.text();
        f.doc.edit(Search.of("x", true, false, false, f.doc.end()).replaceAll(t, 0, t.length(), "yy", Stop.NEVER), 0, 0);
    }

    @Test(seconds = 300)
    public void aFewPlacesReplaced() {
        many(20, 0, new String[]{"x"}, "yy", BytesStayTest::replaceAll);
    }

    @Test(seconds = 300)
    public void manyPlacesReplaced() {
        many(200, 0, new String[]{"x"}, "yy", BytesStayTest::replaceAll);
    }

    @Test(seconds = 300)
    public void manyPlacesReplacedInAFileWithBrokenBytes() {
        many(200, 120, new String[]{"x"}, "yy", BytesStayTest::replaceAll);
    }

    @Test(seconds = 300)
    public void otherLineEnds() {
        many(200, 0, ENDS, "\r\n", (f, r) -> f.doc.setEnd(LineEnd.CRLF));
    }

    @Test(seconds = 300)
    public void otherLineEndsInAFileWithBrokenBytes() {
        many(200, 120, ENDS, "\n", (f, r) -> f.doc.setEnd(LineEnd.LF));
    }

    private static byte[] save(Rope t, Encoding e) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Save.write(t, e, out, Stop.NEVER);
        return out.toByteArray();
    }

    /** What is wrong after this was put into the text between from and to; null if nothing is. */
    private static String wrong(byte[] file, Load.Result r, String was, int from, int to, String with) {
        try {
            Rope t = r.text.replace(from, to, with);
            if (!t.toString().equals(was.substring(0, from) + with + was.substring(to))) return "another text";
            byte[] now = save(t, r.encoding);
            return Math.abs(now.length - file.length) > 4 ? "more bytes than one character" : difference(file, now);
        } catch (IOException | RuntimeException x) {
            return x.toString();
        }
    }

    /** East Asian files with one or two bytes that fit no character, changed at each place. */
    @Test(seconds = 600)
    public void nextToBrokenBytes() throws Exception {
        TreeMap<String, String> bad = new TreeMap<>();
        for (int k = 0; k < STEPS.length; k++) {
            Encoding e = Encoding.named(STEPS[k], false);
            byte[] word = WORDS[k].getBytes(e.charset);
            for (int first = 0x80; first <= 0xFF; first++) {
                for (int second : SECOND) {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    b.write('a');
                    b.write(word);
                    b.write(first);
                    b.write(second);
                    b.write('c');
                    b.write(word);
                    b.write(new byte[]{'\n', 'd', (byte) 0xA9, ' ', 'e', '\n'});
                    byte[] file = b.toByteArray();
                    Load.Result r = Load.as(new Bytes.InMemory(file), e, false, null, Stop.NEVER);
                    String was = r.text.toString();
                    for (int at = 0; at <= was.length(); at++) {
                        if (TextDoc.snap(r.text, at) != at) continue;
                        String typed = wrong(file, r, was, at, at, "x");
                        if (typed != null) bad.putIfAbsent(STEPS[k] + ", typing", hex(file, 0, file.length) + "at " + at + ": " + typed);
                        if (at == was.length() || TextDoc.snap(r.text, at + 1) != at + 1) continue;
                        String gone = wrong(file, r, was, at, at + 1, "");
                        if (gone != null) bad.putIfAbsent(STEPS[k] + ", deleting", hex(file, 0, file.length) + "at " + at + ": " + gone);
                    }
                }
            }
        }
        Check.same(new TreeMap<>(), bad);
    }

    /** As someone does it who cleans up a file by hand. */
    @Test(seconds = 600)
    public void eachBrokenCharacterCanBeDeleted() throws Exception {
        TreeMap<String, String> bad = new TreeMap<>();
        for (String name : STEPS) {
            Encoding e = Encoding.named(name, false);
            for (int i = 0; i < 40; i++) {
                byte[] file = document(e, new Random(i * 77L + name.hashCode()), 3000, 200);
                Load.Result r = Load.as(new Bytes.InMemory(file), e, false, null, Stop.NEVER);
                String was = r.text.toString();
                Check.same(r.broken, was.chars().filter(c -> c == '\uFFFD').count(), name + ": each one counts");
                for (int at = was.indexOf('\uFFFD'); at >= 0; at = was.indexOf('\uFFFD', at + 1)) {
                    String wrong = wrong(file, r, was, at, at + 1, "");
                    if (wrong != null) bad.putIfAbsent(name, wrong);
                }
            }
        }
        Check.same(new TreeMap<>(), bad);
    }

    /** Three lines, and the one in the middle has a byte that isn't UTF-8. fits: the command doesn't have to write it anew. */
    private void line(String what, int from, int to, boolean fits, Consumer<Typing> command) throws IOException {
        byte[] file = {'o', 'n', 'e', '\n', 't', (byte) 0xF6, 'o', '\n', 't', 'h', 'r', 'e', 'e', '\n'};
        int[] said = {0};
        String[] text = new String[2];
        byte[] now = after(file, Encoding.UTF_8, null, (f, r) -> {
            text[0] = f.doc.text().toString();
            f.doc.select(from, to);
            Typing t = new Typing(f.doc, Syntax.NONE);
            t.onUnreadable(() -> said[0]++);
            command.accept(t);
            text[1] = f.doc.text().toString();
        });
        String bytes = new String(now, StandardCharsets.ISO_8859_1);
        Check.that(bytes.contains("t\u00F6o") || bytes.contains("T\u00F6O"), what + ": the byte stays, " + Arrays.toString(now));
        Check.that(!bytes.contains("\u00EF\u00BF\u00BD"), what + ": none was put in, " + Arrays.toString(now));
        Check.same(fits, !text[0].equals(text[1]), what + ": something changed");
        Check.same(fits ? 0 : 1, said[0], what + ": how often it says why not");
    }

    @Test
    public void linesWithUnreadableBytesAreNotWrittenAnew() throws Exception {
        line("the line before goes down over it", 0, 0, false, t -> t.moveLines(true));
        line("the line after goes up over it", 9, 9, false, t -> t.moveLines(false));
        line("it goes down", 5, 5, true, t -> t.moveLines(true));
        line("it goes up", 5, 5, true, t -> t.moveLines(false));
        line("it is put in once more", 5, 5, false, Typing::copyLines);
        line("another one is put in once more", 0, 0, true, Typing::copyLines);
        line("all lines are sorted", 0, 0, false, Typing::sortLines);
        line("its letters become large", 4, 7, false, t -> t.letters(true));
        line("the letters of another line become large", 0, 3, true, t -> t.letters(true));
        line("all lines are indented", 0, 14, true, Typing::tab);
    }
}
