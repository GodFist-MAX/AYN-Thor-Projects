package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

/** What an archive tells about itself: how far something is, what is wrong with it, and what it comes to. */
public final class AboutTest {
    private static byte[] gz(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }

    private static ArchiveSource open(MemorySource m) {
        return new ArchiveSource(new Spot(m, m.files.firstKey()));
    }

    @Test
    public void tellsWhatTakesLonger() throws Exception {
        MadeTar t = new MadeTar();
        for (int i = 0; i < 40; i++) t.file(i + ".bin", Mem.data(new Random(i), 50_000));
        MemorySource m = new MemorySource();
        m.files.put("/a.tar.gz", gz(t.bytes()));
        m.before = () -> sleep(60);
        ArchiveSource s = open(m);
        List<ArchiveSource.Progress> told = Collections.synchronizedList(new ArrayList<>());
        ArchiveSource.Talk before = ArchiveSource.talk;
        ArchiveSource.talk = new ArchiveSource.Talk() {
            @Override
            public Note note(ArchiveSource about, String folder) {
                return Note.of(folder);
            }

            @Override
            public void slow(ArchiveSource about, ArchiveSource.Progress now) {
                if (about == s) told.add(now);
            }
        };
        int[] heard = {0};
        try (Closeable c = s.onNote(() -> heard[0]++)) {
            Check.same("/x", s.note("/x").text);
            SourceContract.list(s, "/");
            Check.that(told.size() > 1, "told " + told.size() + " times");
            Check.same(null, told.get(told.size() - 1), "at the end it's over");
            ArchiveSource.Progress p = told.get(told.size() - 2);
            Check.that(p.list && p.part() > 0 && p.part() <= 1 && p.time > 0 && p.left >= 0, p.done + " of " + p.all + " in " + p.time + ", " + p.left + " left");
            Check.that(heard[0] >= told.size(), "the pane asks for its note again");
        } finally {
            ArchiveSource.talk = before;
        }
        int last = heard[0];
        s.useCharset("UTF-8");
        Check.same(last, heard[0], "nobody listens any more");
    }

    @Test
    public void comesTo() throws Exception {
        ArchiveSource s = MemorySource.archive(new MadeZip().file("a/1.txt", "12345").file("a/b/2.txt", "123").file("3.txt", "").bytes(), "a.zip");
        ArchiveSource.Total t = s.total(Stop.NEVER);
        Check.that(t.files == 3 && t.bytes == 8 && !t.trap, t.files + " files, " + t.bytes);
        Check.same("zip", s.kind());
        ArchiveSource bomb = MemorySource.archive(new MadeZip().claims(4_000_000_000L, 1).file("big", "1").bytes(), "a.zip");
        Check.that(bomb.total(Stop.NEVER).trap, "4 GB out of a few hundred bytes");
        ArchiveSource absurd = MemorySource.archive(new MadeZip().large().claims(Long.MAX_VALUE - 5, 1).file("1", "1").claims(Long.MAX_VALUE - 5, 1).file("2", "1").bytes(), "a.zip");
        Check.that(absurd.total(Stop.NEVER).bytes > 0, "sizes that don't fit into a number");
    }

    @Test
    public void filesInTheirOrder() throws Exception {
        String[] names = {"z.txt", "b/2.txt", "a/1.txt", "b/1.txt"};
        MadeZip z = new MadeZip();
        MadeTar t = new MadeTar();
        List<String> paths = new ArrayList<>();
        for (String n : names) {
            z.file(n, n);
            t.file(n, n);
            paths.add("/" + n);
        }
        t.add('2', "link", "z.txt", new byte[0]);
        Check.same(paths, MemorySource.archive(z.bytes(), "a.zip").files(Stop.NEVER));
        Check.same(paths, MemorySource.archive(gz(t.bytes()), "a.tar.gz").files(Stop.NEVER), "without the link");
        List<String> marked = Arrays.asList("/a", "/b", "/gone.txt", "/z.txt"), wanted = Arrays.asList("/z.txt", "/b", "/a", "/gone.txt");
        Check.same(wanted, MemorySource.archive(z.bytes(), "a.zip").inOrder(marked, Stop.NEVER));
        Check.same(wanted, MemorySource.archive(gz(t.bytes()), "a.tar.gz").inOrder(marked, Stop.NEVER));
    }

    @Test
    public void testing() throws Exception {
        MadeZip z = new MadeZip().file("1.txt", "first file").file("2.txt", "second file");
        int second = z.last();
        byte[] b = z.file("3.txt", "third file").bytes();
        Checkup good = new Checkup(MemorySource.archive(b.clone(), "a.zip"));
        List<String> seen = new ArrayList<>();
        good.run((bytes, files, path) -> seen.add(path), Stop.NEVER);
        Check.that(good.bad.isEmpty() && good.files() == 3 && good.bytes() == 31 && good.fault() == null, "nothing is wrong");
        Check.that(seen.contains("/2.txt") && seen.get(seen.size() - 1) == null, "told: " + seen);

        b[second + 30 + 5] ^= 1;
        Checkup bad = new Checkup(MemorySource.archive(b, "a.zip"));
        bad.run((bytes, files, path) -> { }, Stop.NEVER);
        Check.same(1, bad.bad.size());
        Check.same("/2.txt", bad.bad.get(0).path);
        Check.same(3L, bad.files(), "the files behind it are read too");

        // It holds a file with another password than the others.
        ArchiveSource s = MemorySource.sample("album-aes.zip");
        Checkup locked = new Checkup(s);
        for (String password : new String[] {"other", "secret"}) {
            long before = locked.files();
            Check.fails(Kind.LOCKED, () -> locked.run((bytes, files, path) -> { }, Stop.NEVER));
            Check.that(before == 0 || locked.files() > before, "it goes on where it was");
            Check.that(s.unlock(password.toCharArray(), Stop.NEVER), password);
        }
        locked.run((bytes, files, path) -> { }, Stop.NEVER);
        Check.that(locked.bad.isEmpty() && locked.files() == 5, locked.files() + " files with both passwords");

        byte[] cut = new MadeTar().file("1.txt", "1").file("2.txt", Mem.data(new Random(1), 5000)).bytes();
        ArchiveSource t = MemorySource.archive(Arrays.copyOf(cut, 4000), "a.tar");
        Checkup c = new Checkup(t);
        c.run((bytes, files, path) -> { }, Stop.NEVER);
        Check.that(c.fault() != null || !c.bad.isEmpty(), "a cut .tar");
    }

    @Test
    public void lockedOutside() throws Exception {
        MemorySource m = new MemorySource();
        m.can.add(Can.PRIVATE);
        m.files.put("/a.zip", Mem.sample("album-aes.zip"));
        Sources.maker("memory", id -> m);
        ArchiveSource.register();
        FileSource s = Sources.hold(ArchiveSource.id(new Spot(m, "/a.zip")));
        List<String> locked = new ArrayList<>();
        try (Closeable c = Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                locked.add(source);
            }
        })) {
            String file = "/album/story.txt";
            Check.that(!Check.fails(Kind.LOCKED, () -> SourceContract.read(s, file)).getMessage().contains("story"), "no name from a private place");
            Check.that(((ArchiveSource) s).unlock("secret".toCharArray(), Stop.NEVER), "open");
            SourceContract.read(s, file);
            Events.locked(m.id());
            Check.that(locked.contains(s.id()), "what shows the archive hears that it is closed: " + locked);
            Check.same(0, m.open.get(), "nothing stays open");
            Check.fails(Kind.LOCKED, () -> SourceContract.read(s, file));
        } finally {
            Sources.release(s);
            Sources.drop(m.id());
        }
    }

    @Test
    public void namesWithoutEndings() {
        Check.same("photos", Formats.stem("photos.tar.gz"));
        Check.same("photos", Formats.stem("photos.zip.001"));
        Check.same("photos", Formats.stem("photos.z01"));
        Check.same("photos", Formats.stem("photos.7z.part2"));
        Check.same("photos 2.0", Formats.stem("photos 2.0.zip"));
        Check.same("app", Formats.stem("app.apks"));
    }

    /** What a file is, by its name and by its first bytes. */
    @Test
    public void whatIsAnArchive() throws IOException {
        for (File f : Check.sample("archive").listFiles()) {
            String n = f.getName();
            byte[] head = Arrays.copyOf(Files.readAllBytes(f.toPath()), 4096);
            boolean later = n.matches(".*\\.(00[2-9]|a[b-z]|z02|zip)") && !n.matches("album[^.]*\\.zip"), other = n.matches(".*\\.(bin|txt|sh)");
            Check.same(!other, Formats.opens(n), n);
            // .lzma has nothing at its front to know it by.
            Check.same(!other && !later && !n.endsWith(".lzma"), Formats.fits(head), "the first bytes of " + n);
        }
        for (String n : new String[] {"a.apk", "a.xapk", "a.docx", "a.zip", "a.apk.001"}) Check.that(Formats.canLookInside(n), n);
        for (String n : new String[] {"a.apk", "a.docx", "a.txt", "zip", "a.zip.txt", "a", "a.rar"}) Check.that(!Formats.opens(n), n);
        for (byte[] b : new byte[][] {{}, {'P'}, {'P', 'K'}, new byte[4096], "PK is no archive".getBytes("US-ASCII"), "BZh is none".getBytes("US-ASCII")}) Check.that(!Formats.fits(b), Arrays.toString(Arrays.copyOf(b, 8)));
    }

    private static void sleep(int milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
