package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.LZMAOutputStream;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;

/** Lists of a .7z that no packer would write. Their checksums are right, as they would be in an archive that is made to do harm. */
public final class SevenZipTest {
    private static final byte[] COPY = {1, 0};

    /** Parts of the list. A number is written in the way of the format, an int as one byte. */
    private static byte[] list(Object... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (Object p : parts) {
            if (p instanceof Integer) b.write((Integer) p);
            else if (p instanceof Long) number(b, (Long) p);
            else b.writeBytes((byte[]) p);
        }
        return b.toByteArray();
    }

    private static void number(ByteArrayOutputStream to, long v) {
        int n = 0;
        while (n < 8 && v >>> 7 * (n + 1) != 0) n++;
        to.write((int) (0xFF00 >> n & 0xFF | (n < 7 ? v >>> 8 * n : 0)));
        MadeZip.number(to, v, n);
    }

    private static byte[] names(String... all) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (String n : all) b.writeBytes((n + "\0").getBytes(StandardCharsets.UTF_16LE));
        return b.toByteArray();
    }

    private static long crc(byte[] b) {
        CRC32 c = new CRC32();
        c.update(b);
        return c.getValue();
    }

    private static byte[] sum(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MadeZip.number(out, crc(b), 4);
        return out.toByteArray();
    }

    /** One group with one file after the other. */
    private static byte[] group(byte[] coder, long packed, String[] names, byte[]... files) {
        ByteArrayOutputStream sizes = new ByteArrayOutputStream(), sums = new ByteArrayOutputStream();
        long all = 0;
        for (int i = 0; i < files.length; i++) {
            if (i < files.length - 1) number(sizes, files[i].length);
            sums.writeBytes(sum(files[i]));
            all += files[i].length;
        }
        byte[] n = names(names);
        return list(1, 4, 6, 0L, 1L, 9, packed, 0, 7, 11, 1L, 0, 1L, coder, 12, all, 0, 8, 13, (long) files.length, files.length > 1 ? list(9, sizes.toByteArray()) : new byte[0],
                10, 1, sums.toByteArray(), 0, 0, 5, (long) files.length, 17, (long) n.length + 1, 0, n, 0, 0);
    }

    private static byte[] archive(byte[] packed, byte[] list) {
        ByteArrayOutputStream start = new ByteArrayOutputStream(), b = new ByteArrayOutputStream();
        MadeZip.number(start, packed.length, 8);
        MadeZip.number(start, list.length, 8);
        MadeZip.number(start, crc(list), 4);
        b.writeBytes(new byte[] {'7', 'z', (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C, 0, 4});
        b.writeBytes(sum(start.toByteArray()));
        b.writeBytes(start.toByteArray());
        b.writeBytes(packed);
        b.writeBytes(list);
        return b.toByteArray();
    }

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static ArchiveSource open(byte[] archive) {
        return MemorySource.archive(archive, "a.7z");
    }

    @Test
    public void namesThatLeadOut() throws Exception {
        String[] names = {"../../evil.txt", "/etc/hosts", "a/../../b.txt", "C:\\Windows\\x.dll", "fine.txt"};
        byte[][] files = {utf8("1"), utf8("2"), utf8("3"), utf8("4"), utf8("5")};
        ArchiveSource s = open(archive(Mem.join(files), group(COPY, 5, names, files)));
        Check.same(Arrays.asList("/C:_Windows_x.dll", "/a/", "/a/b.txt", "/etc/", "/etc/hosts", "/evil.txt", "/fine.txt"), ZipTest.paths(s));
        Check.same("1", ZipTest.text(s, "/evil.txt"));
        Check.same("4", ZipTest.text(s, "/C:_Windows_x.dll"));
        Check.that(ZipTest.notes(s, "point outside"), "the user is told: " + s.notes());
    }

    @Test
    public void giantDictionary() throws Exception {
        byte[] text = Mem.sample("story.txt");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (LZMAOutputStream z = new LZMAOutputStream(b, new LZMA2Options(6), false)) {
            z.write(text);
        }
        for (int size : new int[] {0xFFFFFFFF, 0x7FFFFFFF, 1 << 30}) {
            byte[] coder = {0x23, 3, 1, 1, 5, 0x5D, (byte) size, (byte) (size >> 8), (byte) (size >> 16), (byte) (size >> 24)};
            long memory = Runtime.getRuntime().totalMemory();
            ArchiveSource s = open(archive(b.toByteArray(), group(coder, b.size(), new String[] {"a.txt"}, text)));
            Check.same(text, SourceContract.read(s, "/a.txt"), "no more memory than the file needs");
            Check.that(Runtime.getRuntime().totalMemory() - memory < 200 << 20, "the heap grew a lot");
        }
        // The same with a size that fits to it. It fails, but not by running out of memory.
        byte[] coder = {0x23, 3, 1, 1, 5, 0x5D, -1, -1, -1, -1};
        byte[] n = names("a.txt");
        ArchiveSource s = open(archive(b.toByteArray(), list(1, 4, 6, 0L, 1L, 9, (long) b.size(), 0, 7, 11, 1L, 0, 1L, coder, 12, 1L << 40, 0, 0, 5, 1L, 17, (long) n.length + 1,
                0, n, 0, 0)));
        Check.same(1L << 40, s.stat("/a.txt", Stop.NEVER).size);
        SourceException e = Check.fails(SourceException.class, () -> ZipTest.pass(s, "/a.txt"));
        Check.that(e.kind == Kind.DAMAGED || e.kind == Kind.UNSUPPORTED, "a clear message: " + e);
    }

    @Test
    public void tooManyRounds() throws Exception {
        byte[] coder = {0x24, 6, (byte) 0xF1, 7, 1, 1, 40}, text = new byte[16];
        ArchiveSource s = open(archive(text, group(coder, 16, new String[] {"a.txt"}, text)));
        Check.that(s.encrypted(Stop.NEVER), "it needs a password");
        Check.fails(Kind.LOCKED, () -> SourceContract.read(s, "/a.txt"));
        Check.fails(Kind.UNSUPPORTED, () -> s.unlock("secret".toCharArray(), Stop.NEVER));
    }

    @Test
    public void wrongPasswords() throws Exception {
        for (String n : new String[] {"album-lock.7z", "album-closed.7z"}) {
            ArchiveSource s = MemorySource.sample(n);
            for (int i = 0; i < 12; i++) Check.that(!s.unlock(("wrong" + i).toCharArray(), Stop.NEVER), n + ", password " + i);
            Check.that(!s.unlock(new char[0], Stop.NEVER), "no password at all");
            Check.fails(Kind.LOCKED, () -> SourceContract.read(s, "/album/story.txt"));
            Check.that(s.unlock("secret".toCharArray(), Stop.NEVER), "the right one");
            Check.same(Mem.sample("story.txt"), SourceContract.read(s, "/album/story.txt"));
        }
    }

    @Test
    public void absurdCounts() throws Exception {
        byte[] one = utf8("1");
        byte[][] lists = {list(1, 5, 1L << 40), list(1, 5, 0xFFFFFFFFL), list(1, 4, 6, 0L, 1L << 33, 9), list(1, 4, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L << 32, 0),
                list(1, 4, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L, 0, 33L), list(1, 4, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L, 0, 1L, 0x11, 0, 30L, 30L), list(1), list(1, 4),
                list(1, 4, 6, Long.MAX_VALUE, 1L, 9, Long.MAX_VALUE, 0, 7, 11, 1L, 0, 1L, COPY, 12, Long.MAX_VALUE, 0, 0, 0),
                list(1, 4, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L, 0, 1L, COPY, 12, 1L, 0, 8, 13, 1L << 31, 0, 0, 0),
                list(1, 2, 7, 1L << 50), list(1, 5, 1L, 17, 1L << 62, 0), list(23, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L, 0, 1L, COPY, 12, 1L << 50, 0, 0)};
        for (int i = 0; i < lists.length; i++) {
            byte[] l = lists[i];
            SourceException e = Check.fails(SourceException.class, () -> SourceContract.list(open(archive(one, l)), "/"));
            Check.that(e.kind == Kind.DAMAGED || e.kind == Kind.UNSUPPORTED, "a clear message: " + e);
        }
    }

    /** Which files are empty has to be known before anything about the empty ones can be. */
    @Test
    public void fieldsInTheWrongOrder() throws Exception {
        byte[] start = list(1, 4, 6, 0L, 1L, 9, 1L, 0, 7, 11, 1L, 0, 1L, COPY, 12, 1L, 0, 0), n = names("a", "b", "c"), names = list(17, (long) n.length + 1, 0, n);
        byte[] two = {14, 1, 0x60}, none = {14, 1, 0}, file = {15, 1, 0x40}, gone = {16, 1, 0x40};
        ArchiveSource s = open(archive(utf8("1"), list(start, 5, 3L, two, file, gone, names, 0, 0)));
        Check.same(List.of("/a", "/b/"), ZipTest.paths(s));
        for (byte[] fields : new byte[][] {list(file, two), list(gone, two), list(two, file, none), list(none, file, two), list(two, gone, none), list(file)}) {
            Check.fails(Kind.DAMAGED, () -> SourceContract.list(open(archive(utf8("1"), list(start, 5, 3L, fields, names, 0, 0))), "/"));
        }
    }

    /** Each of these fields says that it is empty, and would be read for a million files. */
    @Test(seconds = 5)
    public void emptyFields() throws Exception {
        for (int kind : new int[] {14, 18, 19, 20, 21}) {
            byte[] fields = new byte[1 << 21];
            for (int i = 0; i < fields.length; i += 2) fields[i] = (byte) kind;
            Check.fails(Kind.DAMAGED, () -> SourceContract.list(open(archive(new byte[0], list(1, 5, 1L << 20, fields, 0, 0))), "/"));
        }
    }

    /** A list that leads to itself, or a list in a list in a list. */
    @Test
    public void listsInLists() throws Exception {
        byte[] inner = group(COPY, 1, new String[] {"a.txt"}, utf8("1")), packed = Mem.join(utf8("1"), inner);
        for (int depth = 0; depth < 10; depth++) {
            ArchiveSource s = open(archive(Arrays.copyOf(packed, packed.length - inner.length), inner));
            if (depth < 5) Check.same(List.of("/a.txt"), ZipTest.paths(s));
            else Check.fails(Kind.DAMAGED, () -> SourceContract.list(s, "/"));
            byte[] outer = list(23, 6, (long) packed.length - inner.length, 1L, 9, (long) inner.length, 0, 7, 11, 1L, 0, 1L, COPY, 12, (long) inner.length, 0, 0);
            packed = Mem.join(packed, outer);
            inner = outer;
        }
    }

    @Test
    public void cut() throws Exception {
        byte[] b = Mem.sample("album.7z");
        for (int size : new int[] {6, 31, 32, b.length / 2, b.length - 1}) {
            SourceException e = Check.fails(Kind.DAMAGED, () -> SourceContract.list(open(Arrays.copyOf(b, size)), "/"));
            Check.that(e.getMessage().contains("cut off"), size + ": " + e.getMessage());
        }
    }

    /** Changes the list in any way, with right sums. Only a clear message may come out, soon, and without much memory. */
    @Test(seconds = 240)
    public void randomLists() throws Exception {
        Random r = new Random(6);
        byte[] text = Mem.sample("story.txt");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (LZMAOutputStream z = new LZMAOutputStream(b, new LZMA2Options(3), false)) {
            z.write(text);
        }
        String[] names = {"a/one.txt", "two.txt", "three.txt"};
        byte[][] files = {Arrays.copyOf(text, 5000), Arrays.copyOfRange(text, 5000, 9000), Arrays.copyOfRange(text, 9000, text.length)};
        byte[] good = group(new byte[] {0x23, 3, 1, 1, 5, 0x5D, 0, 0, 4, 0}, b.size(), names, files);
        int opened = 0;
        for (int k = 0; k < 20_000; k++) {
            byte[] l = good.clone();
            for (int i = 0; i < 1 + r.nextInt(3); i++) {
                int at = r.nextInt(l.length);
                l[at] = (byte) (r.nextInt(3) == 0 ? 255 : r.nextInt(3) == 0 ? l[at] + 1 : r.nextInt(256));
            }
            if (r.nextInt(10) == 0) l = Arrays.copyOf(l, r.nextInt(l.length));
            long began = System.nanoTime();
            ArchiveSource s = open(archive(b.toByteArray(), l));
            List<FileItem> all = new ArrayList<>();
            try {
                s.list("/", all::add, Stop.NEVER);
                opened++;
            } catch (SourceException e) {
                Check.that(e.kind != Kind.OFFLINE && e.kind != Kind.DENIED, "a clear message: " + e);
            }
            for (FileItem i : all) {
                if (i.folder) continue;
                try {
                    ZipTest.pass(s, i.path);
                } catch (SourceException e) {
                    Check.that(e.kind != Kind.OFFLINE && e.kind != Kind.DENIED, "a clear message: " + e);
                }
            }
            s.close();
            long took = (System.nanoTime() - began) / 1_000_000;
            Check.that(took < 4000, "round " + k + " took " + took + " ms");
        }
        Check.that(opened > 2000, "many can still be read: " + opened);
    }
}
