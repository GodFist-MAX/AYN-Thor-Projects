package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Files that were cut into parts: which names belong together, and what is left when one is missing. */
public final class PartsTest {
    private static final byte[] TAR = new MadeTar().file("one.txt", "1").file("two.txt", "2").file("three.txt", "3").bytes();

    /** The bytes in so many pieces, under these names. */
    private static MemorySource cut(byte[] b, String... names) {
        MemorySource s = new MemorySource();
        int size = (b.length + names.length - 1) / names.length;
        for (int i = 0; i < names.length; i++) s.files.put("/" + names[i], Arrays.copyOfRange(b, i * size, Math.min(b.length, (i + 1) * size)));
        return s;
    }

    private static ArchiveSource open(MemorySource s, String name) {
        return new ArchiveSource(new Spot(s, "/" + name));
    }

    @Test
    public void names() throws Exception {
        String[][] table = {{"a.zip.001", "a.zip"}, {"a.zip.002", "a.zip"}, {"a.tar.gz.001", "a.tar.gz"}, {"a.7z.0001", "a.7z"}, {"a.tar.gz.part1", "a.tar.gz"},
                {"a.zip.part01", "a.zip"}, {"a.tar.part-3", "a.tar"}, {"a.part2", "a"}, {"a.z01", "a.zip"}, {"A.Z12", "A.zip"}, {"a.tar.xz.aa", "a.tar.xz"},
                {"a.tgz-ab", "a.tgz"}, {"a.zip.partaa", "a.zip"}, {"a.tar.gzaa", "a.tar.gz"}, {"a.zip", null}, {"a.7z", null}, {"a.tar.gz", null},
                {"a.tar.xz", null}, {"a.tar.bz", null}, {"a.tar.lzma", null}, {"a.tar.gz.asc", null}, {"a.zip.bak", null}, {"a.zip.part", null}, {"a.zip.txt", null},
                {"a.txt", null}, {"part1", null}, {".001", null}, {"a.zz", null}, {"a.1", null}};
        for (String[] t : table) Check.same(t[1], Parts.whole(t[0]), t[0]);
    }

    @Test
    public void fromAnyPart() throws Exception {
        String[][] names = {{"a.tar.001", "a.tar.002", "a.tar.003"}, {"a.tar.000", "a.tar.001", "a.tar.002"}, {"a.tar.part1", "a.tar.part2", "a.tar.part3"},
                {"a.tar.aa", "a.tar.ab", "a.tar.ac"}, {"A.TAR.001", "a.tar.002", "a.Tar.003"},
                {"a.tar.part01", "a.tar.part02", "a.tar.part03", "a.tar.part04", "a.tar.part05", "a.tar.part06", "a.tar.part07", "a.tar.part08", "a.tar.part09",
                        "a.tar.part10", "a.tar.part11"},
                {"a.tar.part1", "a.tar.part2", "a.tar.part3", "a.tar.part4", "a.tar.part5", "a.tar.part6", "a.tar.part7", "a.tar.part8", "a.tar.part9",
                        "a.tar.part10", "a.tar.part11"}};
        for (String[] n : names) {
            for (String start : n) {
                if (start.length() != n[0].length()) continue;
                ArchiveSource s = open(cut(TAR, n), start);
                Check.same(Arrays.asList("/one.txt", "/three.txt", "/two.txt"), ZipTest.paths(s), start);
                Check.same("3", ZipTest.text(s, "/three.txt"));
            }
        }
    }

    @Test
    public void onlyWhatBelongsTogether() throws Exception {
        MemorySource s = cut(TAR, "a.tar.001", "a.tar.002");
        s.files.put("/b.tar.003", new byte[10]);
        s.files.put("/a.tar.003.txt", new byte[10]);
        s.files.put("/a.tar", new byte[10]);
        Check.same(2, Parts.of(s, "/a.tar.001", Stop.NEVER).all.size());
        // A year at the end of a name isn't the number of a part.
        s.files.put("/report.2023", TAR);
        s.files.put("/report.2024", TAR);
        Check.same(null, Parts.of(s, "/report.2024", Stop.NEVER));
        Check.same(3, ZipTest.paths(open(s, "report.2024")).size());
    }

    @Test
    public void splitInNameOnly() throws Exception {
        ArchiveSource s = open(cut(TAR, "a.tar.001"), "a.tar.001");
        Check.same("2", ZipTest.text(s, "/two.txt"));
    }

    @Test
    public void missingInTheMiddle() throws Exception {
        String[] n = new String[9];
        for (int i = 0; i < n.length; i++) n[i] = "a.tar.00" + (i + 1);
        byte[] tar = TAR;
        for (int gone = 0; gone < n.length; gone++) {
            MemorySource m = cut(tar, n);
            m.files.remove("/" + n[gone]);
            ArchiveSource s = open(m, n[gone == 0 ? 1 : 0]);
            List<String> found = new ArrayList<>();
            SourceException e = null;
            try {
                s.list("/", i -> found.add(i.path), Stop.NEVER);
            } catch (SourceException x) {
                e = x;
            }
            // The last parts hold only the zeros at the end, and nothing tells that one more should be there.
            if (gone == n.length - 1) Check.same(3, found.size());
            else Check.that(e != null && e.getMessage().contains(n[gone]), "the missing part is named: " + e);
        }
    }

    @Test
    public void missingAtTheEnd() throws Exception {
        String[] n = {"a.tar.001", "a.tar.002", "a.tar.003", "a.tar.004"};
        MemorySource m = cut(new MadeTar().file("one.txt", "1").file("two.bin", new byte[10_000]).bytes(), n);
        m.files.remove("/a.tar.003");
        m.files.remove("/a.tar.004");
        ArchiveSource s = open(m, "a.tar.001");
        SourceException e = Check.fails(Kind.DAMAGED, () -> SourceContract.list(s, "/"));
        Check.that(e.getMessage().contains("“a.tar.003”"), "the next part is named: " + e.getMessage());
        Check.same("1", ZipTest.text(s, "/one.txt"));

        m = new MemorySource();
        m.files.put("/album-parts.7z.001", Mem.sample("album-parts.7z.001"));
        ArchiveSource seven = open(m, "album-parts.7z.001");
        e = Check.fails(Kind.DAMAGED, () -> SourceContract.list(seven, "/"));
        Check.that(e.getMessage().contains("“album-parts.7z.002”"), "the next part is named: " + e.getMessage());

        m = new MemorySource();
        m.files.put("/album-parts.tar.gz.001", Mem.sample("album-parts.tar.gz.001"));
        ArchiveSource packed = open(m, "album-parts.tar.gz.001");
        e = Check.fails(Kind.DAMAGED, () -> SourceContract.list(packed, "/album"));
        Check.that(e.getMessage().contains("“album-parts.tar.gz.002”"), "the next part is named: " + e.getMessage());
    }

    @Test
    public void aPartThatShrinks() throws Exception {
        MemorySource m = cut(new MadeTar().file("big.bin", new byte[100_000]).bytes(), "a.tar.001", "a.tar.002");
        ArchiveSource s = open(m, "a.tar.001");
        Check.same(1, SourceContract.list(s, "/").size());
        m.files.put("/a.tar.002", new byte[10]);
        Check.fails(Kind.DAMAGED, () -> ZipTest.pass(s, "/big.bin"));
    }
}
