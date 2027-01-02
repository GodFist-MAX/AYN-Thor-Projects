package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Archives that are broken, old, huge, or made to do harm. */
public final class ZipTest {
    /** Every path in it. Folders end with a slash. */
    static List<String> paths(FileSource s) throws IOException {
        List<String> all = new ArrayList<>();
        walk(s, "/", all);
        all.sort(null);
        return all;
    }

    private static void walk(FileSource s, String folder, List<String> to) throws IOException {
        List<FileItem> items = new ArrayList<>();
        try {
            s.list(folder, items::add, Stop.NEVER);
        } catch (SourceException e) {
            if (e.kind != Kind.DAMAGED && e.kind != Kind.NOT_FOUND) throw e;
        }
        for (FileItem i : items) {
            Check.that(FilePath.isName(i.name) && i.path.equals(FilePath.join(folder, i.name)), i.path + " is in " + folder);
            to.add(i.folder ? i.path + "/" : i.path);
            if (i.folder) walk(s, i.path, to);
        }
    }

    static String text(FileSource s, String path) throws IOException {
        return new String(SourceContract.read(s, path), StandardCharsets.UTF_8);
    }

    /** Reads a file to its end without keeping it, whatever size it claims to have. Returns how much came. */
    static long pass(FileSource s, String path) throws IOException {
        long all = 0;
        try (SeekableByteChannel in = s.open(path, Stop.NEVER)) {
            ByteBuffer b = ByteBuffer.allocate(50_000);
            for (int n; (n = in.read(b)) >= 0; b.clear()) all += n;
        }
        return all;
    }

    static boolean notes(ArchiveSource s, String part) {
        for (String n : s.notes()) if (n.contains(part)) return true;
        return false;
    }

    /** As Java packs it: the sizes stand behind each file. */
    private static byte[] java(Map<String, byte[]> files, Charset names) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b, names)) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                z.putNextEntry(new ZipEntry(f.getKey()));
                z.write(f.getValue());
                z.closeEntry();
            }
        }
        return b.toByteArray();
    }

    @Test
    public void namesThatLeadOut() throws Exception {
        ArchiveSource s = MemorySource.archive(new MadeZip()
                .file("../../../data/evil.txt", "1").file("/etc/hosts", "2").file("C:/Windows/evil.dll", "3").file("a/../../b.txt", "4")
                .file("a/./c//d.txt", "5").file("..", "6").file("/", "7").file("x\\..\\..\\y.txt", "8").maker(0).file("dos\\..\\..\\z.txt", "9")
                .file("dos\\plain.txt", "10").maker(3).file("back\\slash.txt", "11").bytes(), "a.zip");
        Check.same(Arrays.asList("/Windows/", "/Windows/evil.dll", "/a/", "/a/b.txt", "/a/c/", "/a/c/d.txt", "/back\\slash.txt", "/data/", "/data/evil.txt",
                "/dos/", "/dos/plain.txt", "/dos/z.txt", "/etc/", "/etc/hosts", "/x_.._.._y.txt"), paths(s));
        Check.same("1", text(s, "/data/evil.txt"));
        Check.same("8", text(s, "/x_.._.._y.txt"));
        Check.that(notes(s, "point outside"), "the user is told: " + s.notes());
        Check.same(null, s.stat("/../etc/hosts", Stop.NEVER));
    }

    @Test
    public void namesThatDeceive() throws Exception {
        ArchiveSource s = MemorySource.archive(new MadeZip().file("photo\u202Egpj.exe", "1").file("line\nbreak\u0000.txt", "2")
                .file("same.txt", "3").file("same.txt", "4").file("both", "5").file("both/in it.txt", "6").file("x".repeat(400) + ".txt", "7")
                .file("s".repeat(3) + "/../same.txt", "8").bytes(), "a.zip");
        List<String> all = paths(s);
        Check.that(all.contains("/photo_gpj.exe") && all.contains("/line_break_.txt"), "signs that don't show are replaced: " + all);
        Check.same(Arrays.asList("3", "4"), Arrays.asList(text(s, "/same.txt"), text(s, "/same (2).txt")), "two files of the same name");
        Check.same(Arrays.asList("5", "6"), Arrays.asList(text(s, "/both (2)"), text(s, "/both/in it.txt")), "a file and a folder of the same name");
        for (String p : all) Check.that(FilePath.name(p).getBytes(StandardCharsets.UTF_8).length <= 255, "a name that fits: " + p);
        Check.same("8", text(s, "/sss/same.txt"));
    }

    /** Cut to what a file system takes, they are the same. The number that tells them apart has to survive the cut. */
    /** Info-ZIP writes letters that an old program can't show as numbers, and the real name behind that. The real one is shorter. */
    @Test
    public void secondNames() throws Exception {
        byte[] b = new MadeZip().names("US-ASCII").second("日本/").file("#U65e5#U672c/", "").second("日本/語").file("#U65e5#U672c/#U8a9e", "one")
                .second("é").file("#U00e9.txt", "two").second("x/").file("a file", "three").bytes();
        List<String> all = List.of("/x/", "/é", "/日本/", "/日本/語");
        ArchiveSource s = MemorySource.archive(b, "a.zip");
        Check.same(all, paths(s));
        Check.same("one", text(s, "/日本/語"));
        // The same without the list at the end.
        int list = b.length - 22 - (int) Feed.u32(b, b.length - 10);
        s = MemorySource.archive(Arrays.copyOf(b, list), "a.zip");
        Check.same(all, paths(s));
        Check.same("one", text(s, "/日本/語"));
        Check.same("two", text(s, "/é"));
    }

    @Test
    public void longNamesThatAreAlike() throws Exception {
        String japanese = "夏休みの旅行で撮った写真と動画".repeat(7), pictures = "\uD83C\uDF31".repeat(70);
        for (String name : new String[] {japanese, japanese + ".jpg", japanese + ".tar.gz", "x".repeat(400) + ".txt", "a." + "b".repeat(300), "." + "c".repeat(300),
                pictures + ".png", "é".repeat(126) + ".md", "d".repeat(255), "e".repeat(251) + ".txt"}) {
            MadeZip z = new MadeZip();
            for (int i = 0; i < 12; i++) z.file(name, "" + i);
            z.file(name + "/in it.txt", "13").file("other/" + name, "14");
            ArchiveSource s = MemorySource.archive(z.bytes(), "a.zip");
            List<String> all = paths(s);
            TreeSet<String> texts = new TreeSet<>();
            for (String p : all) {
                Check.that(FilePath.name(p).getBytes(StandardCharsets.UTF_8).length <= 255, "a name that fits: " + p);
                Check.same(FilePath.name(p), new String(FilePath.name(p).getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8), "no half signs");
                if (!p.endsWith("/")) texts.add(text(s, p));
            }
            Check.same(14, texts.size(), name + " became " + all);
        }
    }

    /** Every one of them gets a number, and nobody tries all numbers before it for that. */
    @Test(seconds = 20)
    public void manyLongNamesThatAreAlike() throws Exception {
        MadeZip z = new MadeZip();
        for (int i = 0; i < 60_000; i++) z.file("x".repeat(240) + String.format("%05d", i / 2), "");
        ArchiveSource s = MemorySource.archive(z.bytes(), "a.zip");
        Check.same(60_000, SourceContract.list(s, "/").size());
    }

    @Test
    public void absurdSizes() throws Exception {
        byte[] tiny = {1, 2, 3};
        ArchiveSource s = MemorySource.archive(new MadeZip().claims(0xFFFFFFFEL, 3).file("size", tiny).claims(3, 0xFFFFFFFEL).file("packed", tiny)
                .claims(0xFFFFFFFEL, 0xFFFFFFFEL).file("both", tiny).claims(2, 2).file("less", tiny).method(77).file("method", tiny)
                .at(0xFFFFFFF0L).file("place", tiny).claims(0xFFFFFFFEL, 3).method(8).file("packed size", tiny).file("fine", tiny).bytes(), "a.zip");
        Check.same(0xFFFFFFFEL, s.stat("/size", Stop.NEVER).size, "what the list says");
        for (String p : new String[] {"/size", "/both", "/place", "/packed size"}) {
            Check.fails(Kind.DAMAGED, () -> pass(s, p));
        }
        Check.fails(Kind.DAMAGED, () -> SourceContract.read(s, "/less"));
        Check.that(Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(s, "/method")).getMessage().contains("77"), "the method is named");
        Check.same(tiny, SourceContract.read(s, "/fine"));
    }

    @Test
    public void largeFields() throws Exception {
        byte[] z = new MadeZip().large().file("a.txt", "one").file("b.txt", "two").claims(1L << 41, 3).file("c.txt", "abc").bytes();
        for (byte[] all : new byte[][] {z, Mem.join(new byte[900], z)}) {
            ArchiveSource s = MemorySource.archive(all, "a.zip");
            Check.same(Arrays.asList("/a.txt", "/b.txt", "/c.txt"), paths(s));
            Check.same("two", text(s, "/b.txt"));
            Check.same(1L << 41, s.stat("/c.txt", Stop.NEVER).size);
            Check.fails(Kind.DAMAGED, () -> pass(s, "/c.txt"));
        }
    }

    /** One line of the list makes no sense. What came before it stays, and the rest is looked for without the list. */
    @Test
    public void aLineThatMakesNoSense() throws Exception {
        // The size, the packed size and the place of a file are the three long numbers at the end of its line.
        for (int number = 0; number < 3; number++) {
            byte[] all = new MadeZip().large().file("a.txt", "one").file("b.txt", "two").file("c.txt", "three").bytes();
            int lines = all.length - 22 - 20 - 56, line = 46 + 5 + 32;
            all[lines - 2 * line + 46 + 5 + 4 + 8 * number + 7] = (byte) 0x80;
            ArchiveSource s = MemorySource.archive(all, "a.zip");
            Check.same(Arrays.asList("/a.txt", "/b.txt", "/c.txt"), paths(s));
            Check.same("one two three", text(s, "/a.txt") + " " + text(s, "/b.txt") + " " + text(s, "/c.txt"));
            Check.that(notes(s, "looked for one by one"), "the user is told: " + s.notes());
        }
    }

    /** Files that claim to be almost endless, each a little different. Nothing counts up to such a number. */
    @Test(seconds = 20)
    public void endlessSizes() throws Exception {
        for (boolean wraps : new boolean[] {false, true}) {
            MadeZip z = new MadeZip().large().file("real", "here");
            for (int i = 1; i < 60_000; i++) z.claims(i, Long.MAX_VALUE / 2 - i).at(0).file("f" + i, "");
            byte[] all = z.bytes();
            if (wraps) {
                long list = Feed.i64(all, all.length - 22 - 20 - 8) - (1L << 32);
                for (int i = 0; i < 8; i++) all[all.length - 22 - 20 - 8 + i] = (byte) (list >> 8 * i);
            }
            ArchiveSource s = MemorySource.archive(all, "a.zip");
            int files = SourceContract.list(s, "/").size();
            Check.that(wraps || files == 60_000, "all lines of the list: " + files);
            Check.same("here", text(s, "/real"));
            Check.that(wraps || notes(s, "share the same bytes"), "the user is told: " + s.notes());
        }
    }

    @Test
    public void filesThatShareBytes() throws Exception {
        MadeZip z = new MadeZip().file("0", new byte[5000]);
        for (int i = 1; i < 50; i++) z.at(0).file(String.valueOf(i), new byte[5000]);
        ArchiveSource s = MemorySource.archive(z.bytes(), "a.zip");
        Check.same(50, paths(s).size());
        Check.that(notes(s, "share the same bytes"), "the user is told: " + s.notes());
        ArchiveSource fine = MemorySource.sample("album.zip");
        paths(fine);
        Check.same(new ArrayList<String>(), fine.notes());
    }

    @Test
    public void tooDeep() throws Exception {
        ArchiveSource s = MemorySource.archive(new MadeZip().file("d/".repeat(3000) + "x", "1").file("fine", "2").bytes(), "a.zip");
        Check.same(List.of("/fine"), paths(s));
        Check.that(notes(s, "too long"), "the user is told: " + s.notes());
    }

    @Test
    public void somethingAround() throws Exception {
        byte[] z = new MadeZip().file("a.txt", "one").file("b.txt", "two").bytes("a comment with PK\5\6 in it, and more behind that");
        for (byte[] all : new byte[][] {z, Mem.join(new byte[70_000], z), Mem.join(z, new byte[700])}) {
            ArchiveSource s = MemorySource.archive(all, "a.zip");
            Check.same(Arrays.asList("/a.txt", "/b.txt"), paths(s));
            Check.same("two", text(s, "/b.txt"));
            Check.same(new ArrayList<String>(), s.notes());
        }
        ArchiveSource program = MemorySource.archive(Mem.join(new byte[] {'M', 'Z'}, new byte[9000], z), "setup.exe");
        Check.same("one", text(program, "/a.txt"));
    }

    @Test
    public void empty() throws Exception {
        Check.same(new ArrayList<String>(), paths(MemorySource.archive(new MadeZip().bytes(), "a.zip")));
        Check.fails(Kind.DAMAGED, () -> SourceContract.list(MemorySource.archive(new byte[0], "a.zip"), "/"));
        Check.fails(Kind.UNSUPPORTED, () -> SourceContract.list(MemorySource.archive(new byte[5000], "a.zip"), "/"));
        Check.fails(Kind.UNSUPPORTED, () -> SourceContract.list(MemorySource.archive(new byte[] {'R', 'a', 'r', '!', 0x1A, 7, 1, 0}, "a.zip"), "/"));
    }

    @Test
    public void withoutItsEnd() throws Exception {
        Random r = new Random(4);
        Map<String, byte[]> files = new HashMap<>();
        for (int i = 0; i < 30; i++) files.put("f" + i + ".bin", Mem.data(r, r.nextInt(30_000)));
        byte[] z = java(files, StandardCharsets.UTF_8);
        int most = 0;
        for (int k = 0; k < 40; k++) {
            ArchiveSource s = MemorySource.archive(Arrays.copyOf(z, 20_000 + r.nextInt(z.length - 20_000)), "a.zip");
            List<String> found = paths(s);
            int right = 0;
            for (String p : found) {
                try {
                    Check.same(files.get(p.substring(1)), SourceContract.read(s, p), p);
                    right++;
                } catch (SourceException e) {
                    Check.same(Kind.DAMAGED, e.kind);
                }
            }
            Check.that(right >= found.size() - 1, "all but the last are whole: " + right + " of " + found.size());
            Check.that(!s.notes().isEmpty(), "the user is told");
            most = Math.max(most, right);
        }
        Check.that(most > 15, "most were found in the longest piece: " + most);
    }

    /** The list of an archive that is packed inside isn't taken for that of the one around it, whose own list is gone. */
    @Test
    public void withoutItsEndAndArchivesInside() throws Exception {
        byte[] inner = new MadeZip().file("inner.txt", "inner").bytes();
        byte[] z = new MadeZip().file("first.zip", inner).file("folder/second.zip", inner).file("last.bin", new byte[3000]).bytes();
        for (int left : new int[] {z.length - 1, z.length - 60, z.length - 1000}) {
            ArchiveSource s = MemorySource.archive(Arrays.copyOf(z, left), "a.zip");
            Check.same(Arrays.asList("/first.zip", "/folder/", "/folder/second.zip", "/last.bin"), paths(s));
            Check.same(inner, SourceContract.read(s, "/folder/second.zip"));
            Check.same(1, s.notes().size());
            Check.that(notes(s, "The end of this archive is missing"), s.notes().toString());
        }
    }

    /** Several that somebody put together with "cat": the list is that of the last one. */
    @Test
    public void joined() throws Exception {
        ArchiveSource parts = MemorySource.archive(Mem.join(Mem.sample("big.z01"), Mem.sample("big.z02"), Mem.sample("big.zip")), "big.zip");
        Check.same(Arrays.asList("/0.bin", "/1.bin", "/2.bin"), paths(parts));
        for (int i = 0; i < 3; i++) Check.same(Mem.sample("big-" + i + ".bin"), SourceContract.read(parts, "/" + i + ".bin"));
        Check.same(1, parts.notes().size());
        ArchiveSource two = MemorySource.archive(Mem.join(new MadeZip().file("1.txt", "one").bytes(), new MadeZip().file("2.txt", "two").bytes()), "a.zip");
        Check.same(Arrays.asList("/1.txt", "/2.txt"), paths(two));
        Check.same(1, two.notes().size());
        Check.that(notes(two, "doesn't fit its files"), two.notes().toString());
    }

    /** As macOS makes them: all numbers of more than 4 GB are cut off. */
    @Test
    public void overFourGigabytesWithoutLargeNumbers() throws Exception {
        long giga = 1L << 30;
        long[][] all = {{giga, 2 * giga, giga + 5, 77, 1900 * (giga >> 10), 3}, {5 * giga, 9, 4 * giga + 1, 9 * giga + 2, 8, 4 * giga + 100}};
        for (long[] sizes : all) {
            TreeMap<Long, byte[]> pieces = new TreeMap<>();
            MadeZip list = new MadeZip();
            long at = 0;
            for (int i = 0; i < sizes.length; i++) {
                String name = "disc " + i + ".iso";
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                for (long[] v : new long[][] {{0x04034B50L, 4}, {20, 2}, {8, 2}, {0, 6}, {0, 12}, {name.length(), 2}, {0, 2}}) MadeZip.number(head, v[0], (int) v[1]);
                head.writeBytes(name.getBytes(StandardCharsets.US_ASCII));
                head.write('0' + i);
                pieces.put(at, head.toByteArray());
                list.claims(sizes[i] % (1L << 32), sizes[i] % (1L << 32)).at(at % (1L << 32)).file(name, "");
                at += 30 + name.length() + sizes[i] + 16;
            }
            byte[] end = list.bytes();
            for (int i = 0; i < 4; i++) end[end.length - 6 + i] = (byte) (at >> 8 * i);
            pieces.put(at, end);
            ArchiveSource s = new ArchiveSource(new Spot(holes(pieces), "/Discs.zip"));
            for (int i = 0; i < sizes.length; i++) {
                String path = "/disc " + i + ".iso";
                Check.same(sizes[i], s.stat(path, Stop.NEVER).size, path);
                try (SeekableByteChannel c = s.open(path, Stop.NEVER)) {
                    ByteBuffer b = ByteBuffer.allocate(1);
                    c.read(b);
                    Check.same((byte) ('0' + i), b.get(0), path);
                }
            }
            Check.same(new ArrayList<String>(), s.notes());
        }
    }

    /** A large file that has zeros between these pieces. */
    private static MemorySource holes(TreeMap<Long, byte[]> pieces) {
        long size = pieces.lastKey() + pieces.lastEntry().getValue().length;
        return new MemorySource() {
            @Override
            public FileItem stat(String path, Stop stop) {
                return FileItem.file(path, size, time);
            }

            @Override
            public SeekableByteChannel open(String path, Stop stop) {
                return new ReadChannel() {
                    @Override
                    public int read(ByteBuffer to) {
                        if (at >= size) return -1;
                        int n = (int) Math.min(to.remaining(), size - at);
                        byte[] b = new byte[n];
                        for (Map.Entry<Long, byte[]> p : pieces.headMap(at + n).entrySet()) {
                            long from = Math.max(at, p.getKey()), end = Math.min(at + n, p.getKey() + p.getValue().length);
                            if (from < end) System.arraycopy(p.getValue(), (int) (from - p.getKey()), b, (int) (from - at), (int) (end - from));
                        }
                        to.put(b);
                        at += n;
                        return n;
                    }

                    @Override
                    public long size() {
                        return size;
                    }

                    @Override
                    void closed() {
                    }
                };
            }
        };
    }

    @Test
    public void aHoleInTheList() throws Exception {
        MadeZip z = new MadeZip();
        for (int i = 0; i < 40; i++) z.file("file " + i, "text " + i);
        byte[] b = z.bytes();
        Arrays.fill(b, b.length - 1200, b.length - 1100, (byte) 0);
        ArchiveSource s = MemorySource.archive(b, "a.zip");
        // The line that the hole starts in can name a place where no file is.
        Check.that(paths(s).size() <= 41, "nothing twice: " + paths(s));
        for (int i = 0; i < 40; i++) Check.same("text " + i, text(s, "/file " + i));
        Check.that(notes(s, "damaged"), "the user is told: " + s.notes());
    }

    @Test
    public void oldNames() throws Exception {
        String[] japanese = {"新しいフォルダ/日本語.txt", "写真/表紙.jpg", "ソフト能力表.doc"};
        MadeZip z = new MadeZip().names("Shift_JIS").maker(0);
        for (String n : japanese) z.file(n, n);
        ArchiveSource s = MemorySource.archive(z.bytes(), "a.zip");
        for (String n : japanese) Check.same(n, text(s, "/" + n));
        Check.same("Shift_JIS", s.charset());
        Check.that(s.samples("IBM437", Stop.NEVER).size() == 3, "names to choose an encoding by");

        ArchiveSource russian = MemorySource.archive(new MadeZip().names("IBM866").maker(0).file("Новая папка/Привет.txt", "1").bytes(), "a.zip");
        Check.same("1", text(russian, "/Новая папка/Привет.txt"));
        russian.useCharset("IBM437");
        Check.same(null, russian.stat("/Новая папка/Привет.txt", Stop.NEVER), "read in another encoding now");
        Check.same(3, paths(russian).size() + 1);
        russian.useCharset(null);
        Check.same("1", text(russian, "/Новая папка/Привет.txt"));

        ArchiveSource unicode = MemorySource.archive(java(Map.of("Grüße/日本.txt", new byte[] {'x'}), StandardCharsets.UTF_8), "a.zip");
        Check.same("x", text(unicode, "/Grüße/日本.txt"));
        Check.same(null, unicode.charset(), "nothing to guess");
    }

    @Test
    public void wrongPasswords() throws Exception {
        ArchiveSource s = MemorySource.sample("album-old-lock.zip");
        for (int i = 0; i < 2000; i++) Check.that(!s.unlock(("wrong" + i).toCharArray(), Stop.NEVER), "password " + i);
        Check.that(s.unlock("secret".toCharArray(), Stop.NEVER), "the right one");
    }

    @Test
    public void passwordsInOldEncodings() throws Exception {
        for (byte[] p : Passwords.bytes("Grüße".toCharArray())) Check.that(p.length == 5 || p.length == 7 || p.length > 7, "bytes of a password");
        Check.same(1, Passwords.bytes("plain".toCharArray()).size());
        Check.that(Passwords.bytes("Grüße".toCharArray()).size() >= 3, "several encodings to try");
    }

    @Test(seconds = 240)
    public void manyFiles() throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            z.setLevel(Deflater.BEST_SPEED);
            for (int i = 0; i < 70_000; i++) {
                z.putNextEntry(new ZipEntry("folder " + i % 7 + "/file " + i + ".txt"));
                z.write(i);
                z.closeEntry();
            }
        }
        ArchiveSource s = MemorySource.archive(b.toByteArray(), "a.zip");
        List<FileItem> items = new ArrayList<>();
        s.list("/folder 3", items::add, Stop.NEVER);
        Check.same(10_000, items.size());
        Check.same(70_007L, s.count());
        Check.same((byte) 66_993, SourceContract.read(s, "/folder 3/file 66993.txt")[0]);
    }

    @Test
    public void missingParts() throws Exception {
        String[] all = {"big.zip", "big.z01", "big.z02"};
        // Each holds 64 KB, and the files have 45,000 bytes each: the first is in part 1, the second in 1 and 2, the third in 2 and 3.
        String[][] left = {{"/0.bin", "/1.bin"}, {"/2.bin"}, {"/0.bin"}};
        for (int gone = 0; gone < 3; gone++) {
            List<String> there = new ArrayList<>(Arrays.asList(all));
            there.remove(gone);
            for (String start : there) {
                ArchiveSource s = MemorySource.sample(start, there.toArray(new String[0]));
                List<String> found = paths(s), right = new ArrayList<>();
                for (String p : found) {
                    try {
                        Check.same(Mem.sample("big-" + p.charAt(1) + ".bin"), SourceContract.read(s, p), p);
                        right.add(p);
                    } catch (SourceException e) {
                        Check.that(e.getMessage().contains(all[gone]), start + ": the missing part is named: " + e.getMessage());
                    }
                }
                Check.same(Arrays.asList(left[gone]), right, start + " without " + all[gone] + ", found " + found);
            }
        }
    }
}
