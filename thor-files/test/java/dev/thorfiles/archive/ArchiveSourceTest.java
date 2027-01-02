package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.XZOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** An archive as a place among others: how little is read from it, and what happens when it changes or goes away. */
public final class ArchiveSourceTest {
    private static final int FILES = 60, SIZE = 100_000;

    private interface Packer {
        OutputStream over(OutputStream out) throws IOException;
    }

    private static byte[] data(int i) {
        return Mem.data(new Random(i), SIZE + i);
    }

    private static byte[] tar(Packer p) throws IOException {
        MadeTar t = new MadeTar();
        for (int i = 0; i < FILES; i++) t.file("folder/" + i + ".bin", data(i));
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (OutputStream z = p.over(b)) {
            z.write(t.bytes());
        }
        return b.toByteArray();
    }

    private static byte[] gz() throws IOException {
        return tar(GZIPOutputStream::new);
    }

    private static byte[] zip() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (int i = 0; i < FILES; i++) {
                z.putNextEntry(new ZipEntry("folder/" + i + ".bin"));
                z.write(data(i));
            }
        }
        return b.toByteArray();
    }

    private static MemorySource source(String name, byte[] b) {
        MemorySource m = new MemorySource();
        m.files.put("/" + name, b);
        return m;
    }

    private static ArchiveSource open(MemorySource m) {
        return new ArchiveSource(new Spot(m, m.files.firstKey()));
    }

    @Test
    public void readsOnlyWhatIsNeeded() throws Exception {
        byte[] z = zip();
        MemorySource m = source("a.zip", z);
        ArchiveSource s = open(m);
        Check.same(FILES, SourceContract.list(s, "/folder").size());
        Check.that(m.read.get() < 150_000, "the list of a .zip takes " + m.read.get() + " of " + z.length + " bytes");
        m.read.set(0);
        Check.same(data(40), SourceContract.read(s, "/folder/40.bin"));
        Check.that(m.read.get() < 400_000, "one file takes " + m.read.get() + " bytes");

        // In a packed .tar, everything is passed once. After that, each file is reached from a mark close to it.
        byte[] t = gz();
        m = source("a.tar.gz", t);
        s = open(m);
        Check.same(FILES, SourceContract.list(s, "/folder").size());
        for (int i : new int[] {FILES - 1, 0, 31, 12}) {
            m.read.set(0);
            Check.same(data(i), SourceContract.read(s, "/folder/" + i + ".bin"));
            Check.that(m.read.get() < t.length / 2, "file " + i + " takes " + m.read.get() + " of " + t.length + " bytes");
        }
        // The first file of a .tar doesn't wait for the last one, which counts when a server is slow.
        m = source("a.tar.gz", t);
        m.before = () -> sleep(20);
        s = open(m);
        Check.same(data(0), SourceContract.read(s, "/folder/0.bin"));
        Check.that(m.read.get() < t.length / 3, "the first file takes " + m.read.get() + " of " + t.length + " bytes");
    }

    @Test
    public void tellsHowLongItTakes() throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        MadeTar t = new MadeTar().file("first.bin", data(1)).file("middle.bin", Mem.data(new Random(3), 9_000_000)).file("last.bin", data(2));
        try (OutputStream z = new XZOutputStream(b, new LZMA2Options(1))) {
            z.write(t.bytes());
        }
        ArchiveSource s = open(source("a.tar.xz", b.toByteArray()));
        SourceContract.list(s, "/");
        Check.that(s.ahead("/first.bin", Stop.NEVER).bytes < 1000, "the first file comes at once");
        ArchiveSource.Ahead last = s.ahead("/last.bin", Stop.NEVER);
        Check.that(last.bytes > 10_000 && last.bytes < 9_000_000, "before the last one, some has to be unpacked: " + last.bytes);
        Check.that(last.time < 60_000, "the time for it: " + last.time);
        Check.same(0L, open(source("a.zip", zip())).ahead("/folder/50.bin", Stop.NEVER).bytes, "nothing in a .zip");
        Check.same(null, s.progress());
    }

    @Test
    public void tellsHowFarTheListIs() throws Exception {
        MemorySource m = source("a.tar.gz", gz());
        ArchiveSource s = open(m);
        List<ArchiveSource.Progress> seen = new ArrayList<>();
        m.before = () -> {
            ArchiveSource.Progress p = s.progress();
            if (p != null) seen.add(p);
            sleep(30);
        };
        SourceContract.list(s, "/folder");
        Check.that(seen.size() > 3, "it can be asked while the list is read");
        ArchiveSource.Progress p = seen.get(seen.size() - 1);
        Check.that(p.list && p.done > 0 && p.done <= p.all && p.all == m.files.get("/a.tar.gz").length, p.done + " of " + p.all);
        Check.same(null, s.progress());
    }

    @Test
    public void stopsAndGoesOn() throws Exception {
        MemorySource m = source("a.tar.gz", gz());
        ArchiveSource s = open(m);
        for (int k = 1; k < 8; k++) {
            StopSwitch stop = new StopSwitch();
            AtomicInteger reads = new AtomicInteger(k);
            m.before = () -> {
                if (reads.decrementAndGet() == 0) stop.stop();
            };
            Check.fails(StoppedException.class, () -> s.list("/folder", i -> { }, stop));
        }
        m.before = () -> { };
        List<FileItem> all = new ArrayList<>();
        s.list("/folder", all::add, Stop.NEVER);
        Check.same(FILES, all.size(), "nothing twice and nothing left out");
        StopSwitch stop = new StopSwitch();
        try (SeekableByteChannel in = s.open("/folder/50.bin", stop)) {
            in.read(ByteBuffer.allocate(100));
            stop.stop();
            Check.fails(StoppedException.class, () -> in.position(90_000).read(ByteBuffer.allocate(100)));
        }
        Check.same(data(50), SourceContract.read(s, "/folder/50.bin"));
    }

    @Test(seconds = 240)
    public void severalThreads() throws Exception {
        String[] names = {"a.zip", "a.tar.gz", "a.tar.xz"};
        byte[][] archives = {zip(), gz(), tar(out -> new XZOutputStream(out, new LZMA2Options(1)))};
        ExecutorService threads = Executors.newFixedThreadPool(8);
        for (int k = 0; k < names.length; k++) {
            MemorySource m = source(names[k], archives[k]);
            ArchiveSource s = open(m);
            List<Future<Object>> all = new ArrayList<>();
            for (int n = 0; n < 8; n++) {
                Random r = new Random(n);
                all.add(threads.submit(() -> {
                    for (int i = 0; i < 25; i++) {
                        int f = r.nextInt(FILES);
                        if (r.nextInt(6) == 0) Check.same(FILES, SourceContract.list(s, "/folder").size());
                        Check.same(data(f), SourceContract.read(s, "/folder/" + f + ".bin"), f + ".bin");
                    }
                    return null;
                }));
            }
            for (Future<Object> f : all) f.get();
            s.close();
            Check.same(0, m.open.get(), names[k] + ": files that stay open");
        }
        threads.shutdown();
    }

    @Test
    public void closedWhileAFileIsOpen() throws Exception {
        for (byte[] b : new byte[][] {zip(), gz()}) {
            MemorySource m = source("a", b);
            ArchiveSource s = open(m);
            SeekableByteChannel in = s.open("/folder/3.bin", Stop.NEVER);
            in.read(ByteBuffer.allocate(10));
            s.close();
            s.close();
            ByteBuffer rest = ByteBuffer.allocate(SIZE);
            while (in.read(rest) > 0) Thread.yield();
            Check.same(SIZE + 3 - 10, rest.position(), "what is open can be read to its end");
            in.close();
            Check.same(0, m.open.get(), "files that stay open");
            Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/"));
        }
    }

    @Test
    public void changedFile() throws Exception {
        MemorySource m = source("a.zip", new MadeZip().file("old.txt", "1").bytes());
        ArchiveSource s = open(m);
        int[] told = {0};
        s.watch("/", () -> told[0]++);
        Check.same(List.of("/old.txt"), ZipTest.paths(s));
        m.files.put("/a.zip", new MadeZip().file("new.txt", "2").file("newer.txt", "3").bytes());
        m.time += 5000;
        sleep(2100);
        Check.same(List.of("/new.txt", "/newer.txt"), ZipTest.paths(s));
        Check.same("3", ZipTest.text(s, "/newer.txt"));
        Check.same(1, told[0], "whoever watches is told");
        m.files.clear();
        sleep(2100);
        Check.fails(Kind.NOT_FOUND, () -> SourceContract.list(s, "/"));
    }

    @Test
    public void outOfReach() throws Exception {
        MemorySource m = source("a.tar.gz", gz());
        m.can.add(Can.FAR);
        m.offline = true;
        ArchiveSource s = open(m);
        Check.fails(Kind.OFFLINE, () -> SourceContract.list(s, "/"));
        m.offline = false;
        int[] left = {4};
        m.before = () -> m.offline = --left[0] < 0;
        Check.fails(Kind.OFFLINE, () -> SourceContract.list(s, "/folder"));
        Check.fails(Kind.OFFLINE, () -> SourceContract.read(s, "/folder/55.bin"));
        m.before = () -> { };
        m.offline = false;
        Check.same(FILES, SourceContract.list(s, "/folder").size());
        Check.same(data(55), SourceContract.read(s, "/folder/55.bin"));
        m.offline = true;
        Check.same(FILES, SourceContract.list(s, "/folder").size(), "what is known can still be looked at");
        Check.fails(Kind.OFFLINE, () -> SourceContract.read(s, "/folder/20.bin"));
        m.offline = false;
        Check.same(data(20), SourceContract.read(s, "/folder/20.bin"));
    }

    @Test
    public void whatTheOuterPlaceIs() throws Exception {
        MemorySource m = source("a.zip", zip());
        ArchiveSource s = open(m);
        Check.that(!s.can().contains(Can.PRIVATE) && !s.can().contains(Can.FAR) && !s.can().contains(Can.WRITE), "a plain one: " + s.can());
        m.can.add(Can.PRIVATE);
        m.can.add(Can.FAR);
        Check.that(s.can().contains(Can.PRIVATE) && s.can().contains(Can.FAR), "a vault on a server: " + s.can());
        Check.same("a.zip", s.name());
        Check.same("/a.zip", s.inside().path);
    }

    @Test
    public void cantBeChanged() throws Exception {
        ArchiveSource s = open(source("a.zip", zip()));
        Check.fails(Kind.UNSUPPORTED, () -> s.write("/x", 1, false, Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.makeFolder("/x", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.move("/folder", "/x", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.delete("/folder/1.bin", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.setTime("/folder", 1, Stop.NEVER));
        Check.same(FILES, SourceContract.list(s, "/folder").size());
    }

    @Test
    public void archivesInArchives() throws Exception {
        byte[] inner = gz();
        List<FileSource> before = Sources.open();
        MemorySource m = source("outer.zip", new MadeZip().file("in/inner.tar.gz", inner).file("text.txt", "1").bytes());
        Sources.maker("memory", id -> m);
        ArchiveSource.register();
        String outer = ArchiveSource.id(new Spot(m, "/outer.zip"));
        String id = ArchiveSource.id(new Spot(Sources.get(outer), "/in/inner.tar.gz"));
        FileSource s = Sources.hold(id);
        Check.same("inner.tar.gz", s.name());
        Check.same(FILES, SourceContract.list(s, "/folder").size());
        Check.same(data(9), SourceContract.read(s, "/folder/9.bin"));
        Spot saved = Spot.parse(new Spot(s, "/folder/9.bin").save());
        Check.that(saved.source == s && saved.path.equals("/folder/9.bin"), "a spot in it can be written down");
        Check.same("/in", new Spot(s, "/").up().path, "up from its top");
        SeekableByteChannel in = s.open("/folder/8.bin", Stop.NEVER);
        Check.that(m.open.get() > 0, "something is open");
        in.close();
        Sources.release(s);
        Check.same(0, m.open.get(), "closing the inner one closes the outer one too");
        for (FileSource left : Sources.open()) Check.that(left.inside() == null || before.contains(left), left.id() + " is still there");
        Sources.drop(m.id());
        // In one that is in a .tar.gz, every jump needs the way there. It still works.
        ArchiveSource deep = new ArchiveSource(new Spot(open(source("b.tar.gz", pack(new MadeTar().file("c.zip", zip()).file("d.tar.gz", inner).bytes()))), "/d.tar.gz"));
        Check.same(data(33), SourceContract.read(deep, "/folder/33.bin"));
        ArchiveSource zipInside = new ArchiveSource(new Spot(deep.inside().source, "/c.zip"));
        Check.same(data(33), SourceContract.read(zipInside, "/folder/33.bin"));
    }

    private static byte[] pack(byte[] b) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream z = new GZIPOutputStream(out)) {
            z.write(b);
        }
        return out.toByteArray();
    }

    private static void sleep(int milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
