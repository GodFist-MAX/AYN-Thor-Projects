package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.zip.GZIPOutputStream;

/** A .tar has no list, so everything in it has to be taken with care, one head after the other. */
public final class TarTest {
    private static final byte[] NONE = {};

    private static ArchiveSource open(MadeTar t) {
        return MemorySource.archive(t.bytes(), "a.tar");
    }

    private static byte[] gz(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }

    /** One line of a pax head. Its length counts itself. */
    private static String pax(String key, String value) {
        int n = (" " + key + "=" + value + "\n").getBytes(StandardCharsets.UTF_8).length, all = n + 1;
        while (String.valueOf(all).length() + n > all) all++;
        return all + " " + key + "=" + value + "\n";
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    public void namesThatLeadOut() throws Exception {
        ArchiveSource s = open(new MadeTar().file("../../../data/evil.txt", "1").file("/etc/hosts", "2").file("a/../../b.txt", "3").file("./fine.txt", "4")
                .add('x', "pax", "", utf8(pax("path", "../../pax.txt"))).file("ignored", "5").add('L', "././@LongLink", "", utf8("/../../long.txt\0"))
                .file("ignored", "6").file("..", "7"));
        Check.same(Arrays.asList("/a/", "/a/b.txt", "/data/", "/data/evil.txt", "/etc/", "/etc/hosts", "/fine.txt", "/long.txt", "/pax.txt"), ZipTest.paths(s));
        Check.same("5", ZipTest.text(s, "/pax.txt"));
        Check.same("6", ZipTest.text(s, "/long.txt"));
        Check.that(ZipTest.notes(s, "point outside"), "the user is told: " + s.notes());
    }

    @Test
    public void links() throws Exception {
        ArchiveSource s = open(new MadeTar().add('5', "deep/", "", NONE).file("deep/file.txt", "here").add('2', "out", "../../etc/passwd", NONE)
                .add('2', "absolute", "/etc/passwd", NONE).add('2', "folder", "deep", NONE).add('2', "through", "folder/file.txt", NONE)
                .add('2', "one", "two", NONE).add('2', "two", "one", NONE).add('2', "self", "self", NONE).add('2', "gone", "nowhere", NONE)
                .add('2', "up", "deep/../deep/./file.txt", NONE));
        for (String p : new String[] {"/out", "/absolute", "/one", "/self", "/gone"}) {
            Check.same(null, s.follow(p, Stop.NEVER), p);
            Check.fails(Kind.UNSUPPORTED, () -> s.open(p, Stop.NEVER));
        }
        FileItem i = s.stat("/folder", Stop.NEVER);
        Check.that(i.link && !i.folder, "a link to a folder is a link");
        Check.same("/deep", s.follow("/folder", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.open("/folder", Stop.NEVER));
        Check.same("/deep/file.txt", s.follow("/through", Stop.NEVER));
        Check.same("here", ZipTest.text(s, "/through"));
        Check.same("here", ZipTest.text(s, "/up"));
        // What is put "into" a link lands in a folder of this archive, and never where the link leads.
        ArchiveSource trick = open(new MadeTar().add('2', "x", "/data/data", NONE).file("x/evil.txt", "1"));
        Check.same(Arrays.asList("/x (2)", "/x/", "/x/evil.txt"), ZipTest.paths(trick));
        Check.that(trick.stat("/x (2)", Stop.NEVER).link, "the link has another name now");
    }

    @Test
    public void secondNames() throws Exception {
        ArchiveSource s = open(new MadeTar().file("first", "bytes").add('1', "second", "first", NONE).add('1', "third", "second", NONE)
                .add('1', "lost", "nowhere", NONE).add('1', "out", "../first", NONE).add('1', "self", "self", NONE));
        for (String p : new String[] {"/second", "/third", "/out"}) {
            Check.same("bytes", ZipTest.text(s, p));
            Check.same(5L, s.stat(p, Stop.NEVER).size, p);
        }
        for (String p : new String[] {"/lost", "/self"}) Check.fails(Kind.DAMAGED, () -> SourceContract.read(s, p));
    }

    @Test
    public void absurdSizes() throws Exception {
        byte[] base256 = new byte[12], negative = new byte[12], most = new byte[12];
        base256[0] = (byte) 0x80;
        base256[4] = 0x7F;
        Arrays.fill(negative, (byte) 0xFF);
        Arrays.fill(most, (byte) 0xFF);
        most[0] = (byte) 0x80;
        byte[][] sizes = {MadeTar.octal(0777777777777L, 12), base256, negative, most, utf8("12345x"), utf8("99999999999")};
        for (byte[] size : sizes) {
            ArchiveSource s = open(new MadeTar().file("before.txt", "before").claims(size).file("bad.txt", "bad").file("after.txt", "after"));
            List<String> all = ZipTest.paths(s);
            Check.that(all.contains("/before.txt"), "what came before is there: " + all);
            Check.same("before", ZipTest.text(s, "/before.txt"));
            if (all.contains("/bad.txt")) Check.fails(Kind.DAMAGED, () -> ZipTest.pass(s, "/bad.txt"));
            else Check.same("after", ZipTest.text(s, "/after.txt"));
        }
        // The same inside a head that holds a name.
        for (long size : new long[] {1L << 40, 200 << 20}) {
            ArchiveSource s = open(new MadeTar().file("before.txt", "before").claims(MadeTar.octal(size, 12)).add('L', "@LongLink", "", NONE).file("x", "1"));
            Check.same("before", ZipTest.text(s, "/before.txt"));
            Check.that(ZipTest.paths(s).contains("/before.txt"), "no memory is taken for it");
        }
    }

    @Test
    public void hostileHolesAndHeads() throws Exception {
        String[] bad = {pax("GNU.sparse.size", "9999999999999999") + pax("GNU.sparse.numblocks", "1") + pax("GNU.sparse.map", "0,5,3,5"),
                pax("GNU.sparse.realsize", "10") + pax("GNU.sparse.map", "-1,5"), pax("GNU.sparse.realsize", "-10") + pax("GNU.sparse.map", "0,5"),
                pax("GNU.sparse.realsize", "4") + pax("GNU.sparse.map", "0,5"), pax("size", "-5"), pax("size", "99999999999999999999999"), pax("size", "x")};
        for (String b : bad) {
            ArchiveSource s = open(new MadeTar().file("before.txt", "before").add('x', "pax", "", utf8(b)).file("bad.txt", "bytes").file("after.txt", "after"));
            Check.same("before", ZipTest.text(s, "/before.txt"));
            Check.same("after", ZipTest.text(s, "/after.txt"), b);
        }
        // Lines that aren't what they say they are.
        for (String b : new String[] {"5", "999999 path=x\n", "0 path=x\n", "-3 path=x\n", "9 path=x", "11 path=x\n9", " path=x\n", "8 path=\n", "3 \n"}) {
            ArchiveSource s = open(new MadeTar().add('x', "pax", "", utf8(b)).file("fine.txt", "fine"));
            Check.same("fine", ZipTest.text(s, ZipTest.paths(s).get(0)), b);
        }
        // A file that is almost only holes takes no memory.
        ArchiveSource s = open(new MadeTar().add('x', "pax", "", utf8(pax("GNU.sparse.realsize", "8000000000000") + pax("GNU.sparse.map", "7999999999995,5")))
                .file("holes", "12345"));
        Check.same(8_000_000_000_000L, s.stat("/holes", Stop.NEVER).size);
        try (ReadChannel in = (ReadChannel) s.open("/holes", Stop.NEVER)) {
            byte[] b = new byte[100];
            in.position(7_999_999_999_990L);
            ByteBuffer to = ByteBuffer.wrap(b);
            while (in.read(to) >= 0) Thread.yield();
            Check.same("\0\0\0\0\00012345", new String(b, 0, to.position(), StandardCharsets.UTF_8));
        }
    }

    @Test
    public void headsForAllFiles() throws Exception {
        ArchiveSource s = open(new MadeTar().add('g', "global", "", utf8(pax("mtime", "1000.5") + pax("comment", "0123456789"))).file("a", "1")
                .add('x', "pax", "", utf8(pax("mtime", "2000"))).file("b", "2").file("c", "3"));
        Check.same(Arrays.asList(1_000_500L, 2_000_000L, 1_000_500L),
                Arrays.asList(s.stat("/a", Stop.NEVER).modified, s.stat("/b", Stop.NEVER).modified, s.stat("/c", Stop.NEVER).modified));
    }

    @Test
    public void damageInTheMiddle() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 0; i < 20; i++) t.file("file " + i, "text " + i);
        byte[] b = t.bytes();
        Arrays.fill(b, 7 * 1024 + 30, 7 * 1024 + 300, (byte) 0x55);
        ArchiveSource s = MemorySource.archive(b, "a.tar");
        Check.same(19, ZipTest.paths(s).size());
        for (int i = 0; i < 20; i++) if (i != 7) Check.same("text " + i, ZipTest.text(s, "/file " + i));
        Check.that(ZipTest.notes(s, "damaged"), "the user is told: " + s.notes());
    }

    @Test
    public void cut() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 0; i < 10; i++) t.file("file " + i, "text " + i);
        byte[] b = t.open();
        for (int size : new int[] {1024 * 5 + 200, 1024 * 5 + 512, 1024 * 5 + 514, 1024 * 9 + 515}) {
            ArchiveSource s = MemorySource.archive(Arrays.copyOf(b, size), "a.tar");
            List<String> found = new ArrayList<>();
            SourceException e = Check.fails(Kind.DAMAGED, () -> s.list("/", i -> found.add(i.path), Stop.NEVER));
            Check.that(e.getMessage().contains("cut off"), "the user is told: " + e.getMessage());
            Check.that(found.size() >= size / 1024, "what came before is there: " + found);
            for (int i = 0; i < size / 1024; i++) Check.same("text " + i, ZipTest.text(s, "/file " + i));
        }
        // Some programs leave out the zeros at the end. Nothing is missing then.
        ArchiveSource s = MemorySource.archive(b, "a.tar");
        Check.same(10, SourceContract.list(s, "/").size());
    }

    @Test
    public void oldNames() throws Exception {
        String[] chinese = {"新建文件夹/说明文档.txt", "新建文件夹/照片目录.txt", "软件下载.txt"};
        MadeTar t = new MadeTar().names("GBK");
        for (String n : chinese) t.file(n, n);
        ArchiveSource s = open(t.add('2', "链接", "软件下载.txt", NONE));
        for (String n : chinese) Check.same(n, ZipTest.text(s, "/" + n));
        Check.same("软件下载.txt", ZipTest.text(s, "/链接"), "the link's target has the same encoding");
        Check.that(s.charset().startsWith("GB"), "found out: " + s.charset());
        s.useCharset("ISO-8859-1");
        Check.same(null, s.stat("/软件下载.txt", Stop.NEVER));
        s.useCharset("GBK");
        Check.same(chinese[2], ZipTest.text(s, "/" + chinese[2]));
    }

    @Test
    public void whatIsntAFile() throws Exception {
        ArchiveSource s = open(new MadeTar().add('3', "dev/null", "", NONE).add('4', "dev/disk", "", NONE).add('6', "pipe", "", NONE).add('V', "label", "", NONE)
                .file("fine", "1"));
        Check.same(List.of("/fine"), ZipTest.paths(s));
        Check.that(ZipTest.notes(s, "devices"), "the user is told: " + s.notes());
    }

    @Test
    public void sameNameTwice() throws Exception {
        ArchiveSource s = open(new MadeTar().file("a", "old").file("b", "1").file("a", "newer").add('5', "a", "", NONE).file("a", "newest"));
        Check.same(Arrays.asList("/a (2)", "/a/", "/b"), ZipTest.paths(s));
        Check.same("newest", ZipTest.text(s, "/a (2)"), "the last one counts, also after a folder took its name");
        Check.that(ZipTest.notes(s, "2 older versions"), "the user is told: " + s.notes());
    }

    /** Here they end up with the same name. In the archive they don't have it, so none is a newer version of another one. */
    @Test
    public void namesThatOnlyBecomeTheSame() throws Exception {
        String[] names = {"line\nbreak", "line\rbreak", "line_break", "../line_break", "/line_break", "a/line\tbreak", "a/line_break", "b\u0001/x", "b\u0002/x", "b_/x"};
        MadeTar t = new MadeTar();
        for (String n : names) t.file(n, "old").file(n.startsWith("/") ? n : "./" + n, n);
        for (String n : names) t.add('1', "second name of " + n.hashCode(), n, NONE);
        ArchiveSource s = open(t);
        List<String> all = ZipTest.paths(s), texts = new ArrayList<>();
        for (String p : all) if (!p.endsWith("/") && !p.startsWith("/second")) texts.add(ZipTest.text(s, p));
        Collections.sort(texts);
        String[] sorted = names.clone();
        Arrays.sort(sorted);
        Check.same(Arrays.asList(sorted), texts, "nothing is missing: " + all);
        for (String n : names) Check.same(n, ZipTest.text(s, "/second name of " + n.hashCode()), "a second name leads to the right file");
        Check.that(ZipTest.notes(s, "10 older versions"), "the user is told: " + s.notes());
    }

    /** Signs that the encoding doesn't have all look the same. The files are different ones all the same. */
    @Test
    public void namesInAnotherEncoding() throws Exception {
        MadeTar t = new MadeTar().names("ISO-8859-1");
        String[] names = {"\u0081.txt", "\u008D.txt", "\u008F.txt", "\u0090.txt"};
        for (String n : names) t.file(n, n);
        for (String n : names) t.add('1', "second " + (int) n.charAt(0), n, NONE);
        ArchiveSource s = open(t);
        s.useCharset("windows-1252");
        List<String> all = ZipTest.paths(s);
        Check.same(8, all.size(), "nothing is missing: " + all);
        for (String n : names) Check.same(n, ZipTest.text(s, "/second " + (int) n.charAt(0)));
    }

    /** All of them have the same start, and some have the same name here in the end. */
    @Test
    public void longNames() throws Exception {
        String long1 = "夏休みの旅行で撮った写真と動画".repeat(7);
        MadeTar t = new MadeTar();
        int n = 0;
        for (String end : new String[] {" 1.jpg", " 2.jpg", " 1/a.jpg", " 2/a.jpg", "\n.tar.gz", "\r.tar.gz", "\n/b.jpg", "\r/b.jpg"}) {
            t.add('L', "././@LongLink", "", utf8(long1 + end + "\0")).file("short", "old");
            t.add('L', "././@LongLink", "", utf8(long1 + end + "\0")).file("short", "file " + ++n);
            t.add('K', "././@LongLink", "", utf8(long1 + end + "\0")).add('1', "second name " + n, "short", NONE);
        }
        ArchiveSource s = open(t);
        List<String> all = ZipTest.paths(s);
        TreeSet<String> texts = new TreeSet<>();
        int folders = 0;
        for (String p : all) {
            Check.that(FilePath.name(p).getBytes(StandardCharsets.UTF_8).length <= 255, "a name that fits: " + p);
            if (p.endsWith("/")) folders++;
            else if (!p.startsWith("/second")) texts.add(ZipTest.text(s, p));
        }
        Check.same(8, texts.size(), "nothing is missing: " + all);
        Check.that(!texts.contains("old"), "and everything is the newest: " + texts);
        Check.same(3, folders, "different folders stay different: " + all);
        for (int i = 1; i <= n; i++) Check.same("file " + i, ZipTest.text(s, "/second name " + i));
    }

    @Test
    public void behindTheEnd() throws Exception {
        byte[] one = new MadeTar().file("one", "1").bytes(), two = new MadeTar().file("two", "2").bytes();
        ArchiveSource s = MemorySource.archive(Mem.join(one, two), "a.tar");
        Check.same(Arrays.asList("/one", "/two"), ZipTest.paths(s));
        byte[] noise = new byte[5000];
        new Random(1).nextBytes(noise);
        s = MemorySource.archive(Mem.join(one, noise), "a.tar");
        Check.same(List.of("/one"), ZipTest.paths(s));
        Check.same(new ArrayList<String>(), s.notes(), "anything can stand there");
        Check.same(new ArrayList<String>(), ZipTest.paths(MemorySource.archive(new byte[10_240], "empty.tar")));
        Check.same(new ArrayList<String>(), ZipTest.paths(MemorySource.archive(gz(new byte[10_240]), "empty.tar.gz")));
    }

    @Test
    public void damageInsideAPackedOne() throws Exception {
        Random r = new Random(8);
        MadeTar t = new MadeTar();
        byte[][] files = new byte[12][];
        for (int i = 0; i < files.length; i++) t.file("f" + i, files[i] = Mem.data(r, 20_000));
        byte[] z = gz(t.bytes());
        for (int k = 0; k < 60; k++) {
            byte[] b = z.clone();
            for (int i = 0; i < 20; i++) b[100 + r.nextInt(b.length - 108)] ^= 1 << r.nextInt(8);
            ArchiveSource s = MemorySource.archive(b, "a.tar.gz");
            for (String p : ZipTest.paths(s)) {
                byte[] got;
                try {
                    got = SourceContract.read(s, p);
                } catch (SourceException e) {
                    Check.same(Kind.DAMAGED, e.kind);
                    continue;
                }
                Check.same(files[Integer.parseInt(p.substring(2))], got, p + " is right, or it is said to be damaged");
            }
        }
    }

    @Test(seconds = 240)
    public void manyFiles() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 0; i < 60_000; i++) t.file("folder " + i % 7 + "/file " + i, NONE);
        ArchiveSource s = MemorySource.archive(gz(t.bytes()), "a.tar.gz");
        List<FileItem> items = new ArrayList<>();
        s.list("/folder 3", items::add, Stop.NEVER);
        Check.same(8571, items.size());
        Check.same(60_007L, s.count());
    }
}
