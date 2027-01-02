package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Damage;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.zip.CRC32;
import java.util.zip.GZIPOutputStream;

/** Real archives with random damage. Whoever opens one gets what is left of it, or reads what is wrong with it. */
public final class DamagedTest {
    private static final int FILES = 30, MOST = 2 << 20;

    // What is done with each of them.

    private static void walk(ArchiveSource s, String folder, List<FileItem> files, Random r, Stop stop) throws IOException {
        List<FileItem> all = new ArrayList<>();
        try {
            s.list(folder, all::add, stop);
        } catch (SourceException e) {
            fine(e);
        }
        for (FileItem i : all) {
            Check.that(FilePath.isName(i.name) && i.path.equals(FilePath.join(folder, i.name)), i.path + " is in " + folder);
            Check.that(i.size >= -1, i.path + " has " + i.size + " bytes");
            files.add(i);
            if (i.folder && files.size() < 1000) walk(s, i.path, files, r, stop);
        }
    }

    private static void fine(SourceException e) throws SourceException {
        if (!Damage.fine(e)) throw e;
    }

    private static void read(ArchiveSource s, FileItem i, Random r, Stop stop) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(1 + r.nextInt(40_000));
        try (SeekableByteChannel in = s.open(i.path, stop)) {
            boolean jumps = r.nextInt(3) == 0;
            for (long all = 0, n; all < MOST; all += n, b.clear()) {
                if (jumps && all > 200_000) break;
                if (jumps && r.nextBoolean()) in.position(r.nextInt(i.size > 0 ? (int) Math.min(i.size, 1 << 30) : 1000));
                n = in.read(b);
                if (n < 0) break;
                Check.that(n > 0, "a read gives at least one byte");
            }
        } catch (SourceException e) {
            fine(e);
        }
    }

    /** All that the app does with an archive, apart from writing. */
    private static void use(MemorySource files, String name, String password, Random r, Stop stop) throws IOException {
        ArchiveSource s = new ArchiveSource(new Spot(files, "/" + name));
        try {
            if (password != null) {
                try {
                    s.unlock(password.toCharArray(), stop);
                } catch (SourceException e) {
                    fine(e);
                }
            }
            List<FileItem> all = new ArrayList<>();
            walk(s, "/", all, r, stop);
            for (int i = 0; i < FILES && !all.isEmpty(); i++) {
                FileItem f = all.remove(r.nextInt(all.size()));
                if (f.folder) continue;
                if (f.link) s.follow(f.path, stop);
                try {
                    s.ahead(f.path, stop);
                } catch (SourceException e) {
                    fine(e);
                }
                read(s, f, r, stop);
            }
            for (String n : s.notes()) Check.that(!n.isEmpty(), "a note says something");
            s.total(stop);
            s.encrypted(stop);
            s.samples("GBK", stop);
            s.files(stop);
        } finally {
            s.close();
        }
        Check.same(0, files.open.get(), "nothing stays open");
    }

    private static Damage.Use opens(String name, String password) {
        return (b, r, stop) -> {
            MemorySource s = new MemorySource();
            s.files.put("/" + name, b);
            use(s, name, password, r, stop);
        };
    }

    // .zip

    /** The list and the heads of the files are where the numbers are. */
    private static Damage zip(String name, byte[] b) {
        Damage d = new Damage(name, b);
        int end = b.length - 22;
        while (Feed.u32(b, end) != 0x06054B50L) end--;
        int at = (int) Feed.u32(b, end + 16), n = Feed.u16(b, end + 10);
        if (at == -1) at = (int) Feed.i64(b, (int) Feed.i64(b, end - 12) + 48);
        d.hot(at, b.length).hot(end, b.length);
        for (int i = 0; i < n && Feed.u32(b, at) == 0x02014B50L; i++) {
            int head = (int) Feed.u32(b, at + 42);
            if (head >= 0 && head < b.length - 30) d.hot(head, head + 30 + Feed.u16(b, head + 26) + Feed.u16(b, head + 28));
            at += 46 + Feed.u16(b, at + 28) + Feed.u16(b, at + 30) + Feed.u16(b, at + 32);
        }
        return d;
    }

    @Test(seconds = 60)
    public void zip() throws Exception {
        for (String n : new String[] {"album.zip", "album-large.zip", "album-methods.zip"}) zip(n, Mem.sample(n)).rounds(150, opens(n, null));
        zip("large", new MadeZip().large().file("a.txt", "one").file("b/c.txt", "two").file("日本語.txt", "three").file("b/", "").bytes()).rounds(150, opens("large.zip", null));
    }

    /** Without its end, the files are looked for one by one. */
    @Test(seconds = 60)
    public void zipWithoutItsList() throws Exception {
        byte[] b = Mem.sample("album.zip"), names = names();
        int list = (int) Feed.u32(b, b.length - 22 + 16);
        new Damage("album.zip without its list", Arrays.copyOf(b, list)).rounds(150, opens("album.zip", null));
        new Damage("a .zip with second names and without its list", names).rounds(300, opens("names.zip", null));
    }

    /** Names with a second form in Unicode, as Info-ZIP writes them. */
    private static byte[] names() {
        byte[] b = new MadeZip().names("US-ASCII").second("日本.txt").file("#U65e5#U672c.txt", "one").second("b").file("a", "two").second("日/").file("folder#U65e5/", "").bytes();
        return Arrays.copyOf(b, b.length - 22 - (int) Feed.u32(b, b.length - 10));
    }

    @Test(seconds = 60)
    public void zipWithPasswords() throws Exception {
        for (String n : new String[] {"album-aes.zip", "album-old-lock.zip"}) zip(n, Mem.sample(n)).rounds(60, opens(n, "secret"));
    }

    @Test(seconds = 60)
    public void parts() throws Exception {
        String[] zip = {"big.zip", "big.z01", "big.z02"}, seven = {"album-parts.7z.001", "album-parts.7z.002", "album-parts.7z.003"};
        for (String[] all : new String[][] {zip, seven}) {
            for (String bad : all) {
                byte[] b = Mem.sample(bad);
                Damage d = new Damage(bad, b).hot(Math.max(0, b.length - 400), b.length).hot(0, 60);
                d.rounds(50, (damaged, r, stop) -> {
                    MemorySource s = new MemorySource();
                    for (String n : all) s.files.put("/" + n, n.equals(bad) ? damaged : Mem.sample(n));
                    use(s, all[r.nextInt(all.length)], null, r, stop);
                });
            }
        }
    }

    // .7z

    private static long crc(byte[] b, int from, int to) {
        CRC32 c = new CRC32();
        c.update(b, from, to - from);
        return c.getValue();
    }

    private static void put(byte[] b, int at, long crc) {
        for (int i = 0; i < 4; i++) b[at + i] = (byte) (crc >> 8 * i);
    }

    private static Damage seven(String name) throws IOException {
        byte[] b = Mem.sample(name);
        int list = 32 + (int) Feed.i64(b, 12), size = (int) Feed.i64(b, 20);
        return new Damage(name, b).hot(list, list + size).hot(list, list + size).hot(list, list + size).hot(12, 28).seal(x -> {
            if (x.length < 32) return x;
            long from = 32 + Feed.i64(x, 12), n = Feed.i64(x, 20);
            if (x.length != b.length && x.length > list && from == list) put(x, 20, n = x.length - list);
            if (from >= 32 && n >= 0 && from <= x.length && n <= x.length - from) put(x, 28, crc(x, (int) from, (int) (from + n)));
            put(x, 8, crc(x, 12, 32));
            return x;
        });
    }

    @Test(seconds = 60)
    public void sevenZip() throws Exception {
        seven("album-plain.7z").rounds(600, opens("album.7z", null));
        for (String n : new String[] {"album.7z", "album-mixed.7z", "calls.7z"}) seven(n).rounds(100, opens(n, null));
    }

    @Test(seconds = 60)
    public void sevenZipWithPasswords() throws Exception {
        for (String n : new String[] {"album-lock.7z", "album-closed.7z"}) seven(n).rounds(8, opens(n, "secret"));
    }

    // .tar

    private static byte[] tar(String packed) throws IOException {
        Bytes b = Mem.bytes(Mem.sample(packed));
        Decoder.Codec c = packed.endsWith(".gz") ? Codecs.gunzip(b) : new Xz.File(b);
        return Mem.all(c.start(Stop.NEVER), new Random(1));
    }

    /** Every head has a sum. Those of holes that don't fit into the head stand behind it and have none. */
    private static Damage tar(String name, byte[] b) {
        Damage d = new Damage(name, b).step(512);
        for (int at = 0; at + 512 <= b.length && b[at] != 0; ) {
            long size = Long.parseLong(new String(b, at + 124, 11, StandardCharsets.US_ASCII).trim(), 8);
            d.hot(at, at + 512);
            if (b[at + 156] == 'x' || b[at + 156] == 'L' || b[at + 156] == 'K') d.hot(at + 512, at + 512 + (int) size);
            boolean more = b[at + 156] == 'S' && b[at + 482] != 0;
            for (at += 512; more; at += 512) {
                d.hot(at, at + 512);
                more = b[at + 504] != 0;
            }
            at += (size + 511) / 512 * 512;
        }
        return d.seal(x -> {
            for (int h = 0; h + 512 <= x.length; h += 512) {
                if (x[h + 257] != 'u' || x[h + 258] != 's' || x[h + 259] != 't') continue;
                int sum = 8 * ' ';
                for (int i = 0; i < 512; i++) if (i < 148 || i >= 156) sum += x[h + i] & 0xFF;
                System.arraycopy(String.format("%06o\0 ", sum).getBytes(StandardCharsets.US_ASCII), 0, x, h + 148, 8);
            }
            return x;
        });
    }

    private static byte[] gz(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }

    @Test(seconds = 60)
    public void tar() throws Exception {
        for (String n : new String[] {"album-gnu.tar.gz", "album.tar.xz", "holes-gnu.tar.gz", "holes-0.0.tar.gz", "holes-0.1.tar.gz", "holes-1.0.tar.gz"}) {
            byte[] b = tar(n);
            tar(n, b).rounds(120, opens("a.tar", null));
            tar(n, b).rounds(40, (x, r, stop) -> opens("a.tar.gz", null).on(gz(x), r, stop));
        }
    }

    // Single files and what .tar is packed with.

    /** Every block has a head with a sum, and so do the list of the blocks and both ends. */
    private static Damage xz(String name, byte[] b) throws IOException {
        int end = b.length - 12, list = end - ((int) Feed.u32(b, end + 4) + 1) * 4, at = 12;
        Damage d = new Damage(name, b).hot(0, 12).hot(list, b.length).hot(end, b.length);
        List<Integer> heads = new ArrayList<>();
        int[] p = {list + 1};
        for (long n = number(b, p); n > 0; n--) {
            heads.add(at);
            d.hot(at, at + ((b[at] & 0xFF) + 1) * 4);
            at += (int) (number(b, p) + 3) & ~3;
            number(b, p);
        }
        return d.seal(x -> {
            for (int h : heads) {
                if (h >= x.length) continue;
                int to = h + (x[h] & 0xFF) * 4;
                if (to + 4 <= x.length) put(x, to, crc(x, h, to));
            }
            if (x.length < 32) return x;
            put(x, 8, crc(x, 6, 8));
            // What was put in or left out moves the end, and its list of blocks may have another length now.
            int last = x.length - 12, from = list + Math.min(0, x.length - b.length);
            if (x.length % 4 == 0 && from > 12 && from < last - 4) {
                if (x.length > list && x[list] == 0) put(x, last + 4, (last - list) / 4 - 1);
                long start = last - (Feed.u32(x, last + 4) + 1) * 4;
                if (start >= 12 && start < last - 4) put(x, last - 4, crc(x, (int) start, last - 4));
            }
            put(x, last, crc(x, last + 4, last + 10));
            return x;
        });
    }

    private static long number(byte[] b, int[] p) {
        long v = 0;
        for (int i = 0; ; i += 7) {
            int c = b[p[0]++];
            v |= (long) (c & 0x7F) << i;
            if (c >= 0) return v;
        }
    }

    @Test(seconds = 60)
    public void packedFiles() throws Exception {
        for (String n : new String[] {"words.gz", "words.bz2", "words-two.bz2", "words.lzma", "album.tar.bz2", "album-gnu.tar.gz"}) {
            new Damage(n, Mem.sample(n)).hot(0, 40).hot(0, 300).rounds(60, opens(n, null));
        }
        for (String n : new String[] {"words-blocks.xz", "words.xz", "album.tar.xz"}) {
            xz(n, Mem.sample(n)).rounds(150, opens(n, null));
            new Damage(n, Mem.sample(n)).rounds(40, opens(n, null));
        }
        byte[] two = Mem.join(Mem.sample("words.xz"), new byte[64], Mem.sample("words-blocks.xz"));
        new Damage("two .xz files in one", two).hot(two.length - 200, two.length).rounds(60, opens("two.xz", null));
    }
}
