package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.archive.ArchiveSource;
import dev.thorfiles.archive.MemorySource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/** Several files as one .zip that is put together while it is read. */
public final class PackingTest {
    private static final long TIME = 1_700_000_000_000L;

    static byte[] read(SeekableByteChannel c, int piece) throws IOException {
        ByteBuffer all = ByteBuffer.allocate((int) c.size());
        while (all.hasRemaining()) {
            ByteBuffer b = all.slice().limit(Math.min(piece, all.remaining()));
            int n = c.read(b);
            Check.that(n > 0, "something comes at " + all.position());
            all.position(all.position() + n);
        }
        Check.same(-1, c.read(ByteBuffer.allocate(1)));
        return all.array();
    }

    private static Packing packing(MemorySource s) {
        Packing p = new Packing();
        s.files.forEach((path, b) -> p.add(path.substring(1), b.length, TIME, stop -> s.open(path, stop)));
        return p;
    }

    private static MemorySource files() {
        MemorySource s = new MemorySource();
        Random r = new Random(4);
        byte[] base = new byte[300_000], split = new byte[70_001];
        r.nextBytes(base);
        r.nextBytes(split);
        s.files.put("/base.apk", base);
        s.files.put("/split_config.de.apk", split);
        s.files.put("/empty", new byte[0]);
        s.files.put("/grüße.txt", "Hello".getBytes(StandardCharsets.UTF_8));
        return s;
    }

    @Test
    public void everybodyCanReadIt() throws IOException {
        MemorySource s = files();
        Packing p = packing(s);
        byte[] b;
        try (SeekableByteChannel c = p.open(Stop.NEVER)) {
            Check.same(p.size(), c.size());
            b = read(c, 7777);
        }
        File f = new File(Check.folder(), "a.zip");
        Files.write(f.toPath(), b);
        int n = 0;
        try (ZipFile z = new ZipFile(f)) {
            for (ZipEntry e : Collections.list(z.entries())) {
                Check.that(Arrays.equals(s.files.get("/" + e.getName()), z.getInputStream(e).readAllBytes()), e.getName());
                Check.that(Math.abs(e.getTime() - TIME) < 2000, e.getName() + " from " + e.getTime());
                n++;
            }
        }
        Check.same(s.files.size(), n);
        // From the front as well, where the checksums have to be right already.
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; n--) Check.that(Arrays.equals(s.files.get("/" + e.getName()), z.readAllBytes()), e.getName());
        }
        Check.same(0, n);
        Check.same(0, s.open.get());
    }

    @Test
    public void fromAnywhere() throws IOException {
        Packing p = packing(files());
        byte[] all = read(p.open(Stop.NEVER), 1 << 20);
        Random r = new Random(5);
        try (SeekableByteChannel c = p.open(Stop.NEVER)) {
            for (int i = 0; i < 2000; i++) {
                int at = r.nextInt(all.length), n = 1 + r.nextInt(5000);
                ByteBuffer b = ByteBuffer.allocate(Math.min(n, all.length - at));
                c.position(at);
                while (b.hasRemaining()) Check.that(c.read(b) > 0, "more");
                Check.that(Arrays.equals(Arrays.copyOfRange(all, at, at + b.capacity()), b.array()), "from " + at);
            }
            try {
                c.write(ByteBuffer.allocate(1));
                Check.that(false, "nobody writes to it");
            } catch (NonWritableChannelException e) {
                // As it should be.
            }
        }
    }

    /** An app can be replaced while somebody copies it. */
    @Test
    public void filesThatChange() throws IOException {
        MemorySource s = files();
        Packing p = packing(s);
        s.files.put("/base.apk", new byte[1000]);
        Check.fails(SourceException.Kind.DAMAGED, () -> read(p.open(Stop.NEVER), 1 << 16));
        StopSwitch stop = new StopSwitch();
        MemorySource t = files();
        SeekableByteChannel c = packing(t).open(stop);
        c.read(ByteBuffer.allocate(100_000));
        stop.stop();
        try {
            read(c.position(0), 1 << 16);
            Check.that(false, "it goes on");
        } catch (StoppedException e) {
            c.close();
        }
        Check.same(0, t.open.get());
    }

    /** A game with files of more than 4 GB, and the reader of archives that the app has itself. */
    @Test(seconds = 120)
    public void moreThanFourGigabytes() throws IOException {
        long large = (1L << 32) + 12_345;
        Packing p = new Packing();
        p.add("base.apk", 5, TIME, stop -> zeros(5));
        p.add("large.obb", large, TIME, stop -> zeros(large));
        p.add("after.txt", "after".getBytes(StandardCharsets.UTF_8), TIME);
        Check.that(p.size() > large, "all of it");
        MemorySource s = new MemorySource() {
            @Override
            public FileItem stat(String path, Stop stop) {
                return FileItem.file(path, p.size(), TIME);
            }

            @Override
            public SeekableByteChannel open(String path, Stop stop) {
                return p.open(stop);
            }
        };
        try (ArchiveSource a = new ArchiveSource(new Spot(s, "/a.xapk"))) {
            FileItem i = a.stat("/large.obb", Stop.NEVER);
            Check.same(large, i.size);
            try (SeekableByteChannel c = a.open("/after.txt", Stop.NEVER)) {
                Check.same("after", new String(read(c, 100), StandardCharsets.UTF_8));
            }
            try (SeekableByteChannel c = a.open("/large.obb", Stop.NEVER)) {
                Check.same(1000, c.position(large - 1000).read(ByteBuffer.allocate(5000)));
            }
        }
    }

    private static SeekableByteChannel zeros(long size) {
        return new SeekableByteChannel() {
            private long at;

            @Override
            public int read(ByteBuffer to) {
                if (at >= size) return -1;
                int n = (int) Math.min(to.remaining(), size - at);
                to.position(to.position() + n);
                at += n;
                return n;
            }

            @Override
            public int write(ByteBuffer from) {
                throw new NonWritableChannelException();
            }

            @Override
            public long position() {
                return at;
            }

            @Override
            public SeekableByteChannel position(long to) {
                at = to;
                return this;
            }

            @Override
            public long size() {
                return size;
            }

            @Override
            public SeekableByteChannel truncate(long to) {
                throw new NonWritableChannelException();
            }

            @Override
            public boolean isOpen() {
                return true;
            }

            @Override
            public void close() {
            }
        };
    }
}
