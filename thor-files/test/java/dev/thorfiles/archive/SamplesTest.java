package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;

/** Archives made by the tools that people use: Info-ZIP, 7-Zip, GNU tar. All hold parts of the same made-up folder. */
public final class SamplesTest {
    private static final long TIME = 1_714_979_290_000L;
    private static final String LONG = "a long name ".repeat(12), LONG_FILE = "x".repeat(120) + ".txt";

    private static Map<String, byte[]> album(String... only) throws IOException {
        Map<String, byte[]> all = new HashMap<>();
        all.put("/album/story.txt", Mem.sample("story.txt"));
        all.put("/album/noise.bin", Mem.sample("noise.bin"));
        all.put("/album/read me.txt", "Hello\n".getBytes(StandardCharsets.UTF_8));
        all.put("/album/empty.txt", new byte[0]);
        all.put("/album/deep/er/est/note.txt", "down here\n".getBytes(StandardCharsets.UTF_8));
        all.put("/album/Grüße/日本語.txt", "こんにちは\n".getBytes(StandardCharsets.UTF_8));
        if (only.length > 0) all.keySet().retainAll(Arrays.asList(only));
        return all;
    }

    /** The whole folder with its links, and nothing that isn't there. */
    private static void whole(FileSource s, boolean names) throws IOException {
        SourceContract.reading(s, album());
        TreeSet<String> wanted = new TreeSet<>(Arrays.asList("story.txt", "noise.bin", "read me.txt", "empty.txt", "deep", "Grüße", "empty folder", "link"));
        if (names) {
            wanted.add(LONG);
            wanted.add("same as read me.txt");
        }
        Map<String, FileItem> top = SourceContract.list(s, "/album");
        Check.same(wanted, new TreeSet<>(top.keySet()));
        Check.same(1, SourceContract.list(s, "/").size());
        Check.same(0, SourceContract.list(s, "/album/empty folder").size());
        Check.that(top.get("empty folder").folder, "an empty folder is a folder");
        Check.same(TIME, top.get("story.txt").modified, "the time of a file");
        Check.same(TIME, top.get("deep").modified, "the time of a folder");
        Check.that(top.get("link").link && !top.get("link").folder, "a link says so");
        Check.same("/album/story.txt", s.follow("/album/link", Stop.NEVER));
        Check.same(Mem.sample("story.txt"), SourceContract.read(s, "/album/link"), "a link gives the file's bytes");
        Check.same(null, s.follow("/album/deep/way out", Stop.NEVER), "a link that leads out");
        Check.fails(Kind.UNSUPPORTED, () -> s.open("/album/deep/way out", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.open("/album/deep", Stop.NEVER));
        Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/album/story.txt"));
        Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/album/nothing"));
        if (!names) return;
        Check.same("far away\n", new String(SourceContract.read(s, "/album/" + LONG + "/" + LONG_FILE), StandardCharsets.UTF_8));
        Check.same("Hello\n", new String(SourceContract.read(s, "/album/same as read me.txt"), StandardCharsets.UTF_8), "a second name for a file");
        Check.same(6L, s.stat("/album/same as read me.txt", Stop.NEVER).size);
    }

    @Test
    public void zip() throws Exception {
        whole(MemorySource.sample("album.zip"), false);
        SourceContract.reading(MemorySource.sample("album-large.zip"), album("/album/story.txt", "/album/noise.bin"));
    }

    @Test
    public void sevenZip() throws Exception {
        whole(MemorySource.sample("album.7z"), false);
    }

    @Test
    public void tar() throws Exception {
        for (String n : new String[] {"album-gnu.tar.gz", "album.tar.xz", "album.tar.bz2"}) whole(MemorySource.sample(n), true);
        whole(MemorySource.archive(unpacked("album-gnu.tar.gz"), "album.tar"), true);
        String[] some = {"/album/story.txt", "/album/noise.bin", "/album/deep/er/est/note.txt"};
        SourceContract.reading(MemorySource.sample("album-ustar.tar.gz"), album(some));
        SourceContract.reading(MemorySource.sample("album-v7.tar.gz"), album(some));
    }

    private static byte[] unpacked(String gz) throws IOException {
        return Mem.all(Codecs.gunzip(Mem.bytes(Mem.sample(gz))).start(Stop.NEVER), new Random(1));
    }

    @Test
    public void methodsOfZip() throws Exception {
        ArchiveSource s = MemorySource.sample("album-methods.zip");
        SourceContract.reading(s, album("/album/story.txt", "/album/noise.bin", "/album/read me.txt"));
        Check.that(Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(s, "/lines.txt")).getMessage().contains("PPMd"), "it says what it can't read");
    }

    @Test
    public void methodsOfSevenZip() throws Exception {
        ArchiveSource s = MemorySource.sample("album-mixed.7z");
        Map<String, byte[]> files = album("/album/story.txt", "/album/noise.bin");
        files.put("/calls.bin", Mem.sample("calls.bin"));
        SourceContract.reading(s, files);
        Check.that(Check.fails(Kind.UNSUPPORTED, () -> SourceContract.read(s, "/lines.txt")).getMessage().contains("PPMd"), "it says what it can't read");
        files.remove("/album/noise.bin");
        SourceContract.reading(MemorySource.sample("calls.7z"), files);
    }

    @Test
    public void holes() throws Exception {
        byte[] b = new byte[3_000_000];
        byte[] start = "start".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(start, 0, b, 0, start.length);
        for (int i = 1; i < 9; i++) {
            byte[] piece = ("piece " + i).repeat(700).getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(piece, 0, b, i * 300_000, piece.length);
        }
        for (String n : new String[] {"gnu", "0.0", "0.1", "1.0"}) SourceContract.reading(MemorySource.sample("holes-" + n + ".tar.gz"), Map.of("/holes.bin", b));
    }

    @Test
    public void onePackedFile() throws Exception {
        byte[] words = unpacked("words.gz");
        for (String n : new String[] {"words.gz", "words.bz2", "words-two.bz2", "words.xz", "words-blocks.xz", "words.lzma"}) {
            SourceContract.reading(MemorySource.sample(n), Map.of("/" + n.substring(0, n.lastIndexOf('.')), words));
        }
    }

    @Test
    public void parts() throws Exception {
        Map<String, byte[]> two = album("/album/story.txt", "/album/noise.bin");
        for (String n : new String[] {"album-parts.zip", "album-parts.7z"}) {
            String[] all = {n + ".001", n + ".002", n + ".003"};
            for (String first : all) SourceContract.reading(MemorySource.sample(first, all), two);
        }
        String gz = "album-parts.tar.gz.";
        whole(MemorySource.sample(gz + "001", gz + "002", gz + "003", gz + "004"), true);
        whole(MemorySource.sample(gz + "003", gz + "001", gz + "002", gz + "004"), true);
        String xz = "album-parts.tar.xz.";
        whole(MemorySource.sample(xz + "aa", xz + "ab", xz + "ac"), true);
        Map<String, byte[]> big = Map.of("/0.bin", Mem.sample("big-0.bin"), "/1.bin", Mem.sample("big-1.bin"), "/2.bin", Mem.sample("big-2.bin"));
        for (String n : new String[] {"big.zip", "big.z01", "big.z02"}) SourceContract.reading(MemorySource.sample(n, "big.zip", "big.z01", "big.z02"), big);
    }

    @Test
    public void passwords() throws Exception {
        Map<String, byte[]> files = album("/album/story.txt", "/album/noise.bin", "/album/read me.txt", "/album/empty.txt");
        ArchiveSource old = MemorySource.sample("album-old-lock.zip"), aes = MemorySource.sample("album-aes.zip"), seven = MemorySource.sample("album-lock.7z");
        for (ArchiveSource s : new ArchiveSource[] {old, aes, seven}) {
            Check.that(SourceContract.list(s, "/album").size() >= 3, "the list is open");
            Check.that(s.encrypted(Stop.NEVER), "it says that it needs a password");
            Check.fails(Kind.LOCKED, () -> SourceContract.read(s, "/album/story.txt"));
            Check.that(!s.unlock("Secret".toCharArray(), Stop.NEVER), "a wrong password");
            Check.fails(Kind.LOCKED, () -> SourceContract.read(s, "/album/story.txt"));
            Check.that(s.unlock("secret".toCharArray(), Stop.NEVER), "the right password");
            if (s == seven) files.remove("/album/empty.txt");
            SourceContract.reading(s, files);
        }
        Check.fails(Kind.LOCKED, () -> SourceContract.read(aes, "/album/deep/er/est/note.txt"));
        Check.that(aes.unlock("other".toCharArray(), Stop.NEVER), "another password for another file");
        SourceContract.reading(aes, album("/album/story.txt", "/album/deep/er/est/note.txt"));

        ArchiveSource closed = MemorySource.sample("album-closed.7z");
        Check.fails(Kind.LOCKED, () -> SourceContract.list(closed, "/"));
        Check.that(!closed.unlock("x".toCharArray(), Stop.NEVER), "a wrong password");
        Check.fails(Kind.LOCKED, () -> SourceContract.list(closed, "/"));
        Check.that(closed.unlock("secret".toCharArray(), Stop.NEVER), "the right password");
        SourceContract.reading(closed, files);
    }
}
