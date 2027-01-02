package dev.thorfiles.archive;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.archive.Packer.Kind;
import dev.thorfiles.archive.Packer.Level;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.tukaani.xz.SeekableFileInputStream;
import org.tukaani.xz.SeekableXZInputStream;

/** Archives that this app makes, read by this app and by what Java and its libraries have for that. */
public final class PackerTest {
    private static final long TIME = 1_690_000_001_000L;
    private static final Packer.Access DIRECT = new Packer.Access() {
        @Override
        public <T> T get(FileSource source, Callable<T> call, Stop stop) throws IOException {
            try {
                return call.call();
            } catch (IOException | RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IOException(e);
            }
        }
    };

    /** Counts, and stops or does something else on its way. */
    private static class Count implements Packer.Way {
        long bytes, files, allBytes, allFiles;

        @Override
        public void total(long b, long f) {
            allBytes = b;
            allFiles = f;
        }

        @Override
        public void done(long b, long f) {
            Check.that(b >= bytes && f >= files, "it only goes on: " + b + " " + f);
            bytes = b;
            files = f;
        }

        @Override
        public void now(String name) {
        }
    }

    private static byte[] words(int seed, int size) {
        Random r = new Random(seed);
        StringBuilder s = new StringBuilder();
        while (s.length() < size) s.append(Integer.toString(r.nextInt(3000), 36)).append(r.nextInt(9) == 0 ? "\n" : " ");
        return Arrays.copyOf(s.toString().getBytes(StandardCharsets.US_ASCII), size);
    }

    private static byte[] noise(int seed, int size) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        return b;
    }

    /** A folder "Album" with everything that could make trouble. */
    private static MemorySource album(int large) {
        MemorySource m = new MemorySource();
        m.time = TIME;
        StringBuilder deep = new StringBuilder("/Album");
        m.folders.add("/Album");
        for (int i = 0; i < 12; i++) m.folders.add(deep.append("/a folder with a long name ").append(i).toString());
        m.folders.add("/Album/empty folder");
        m.files.put(deep + "/deep.txt", words(1, 300));
        m.files.put("/Album/empty.txt", new byte[0]);
        m.files.put("/Album/one", new byte[] {7});
        m.files.put("/Album/Grüße 写真 \uD83D\uDE00.txt", words(2, 5000));
        m.files.put("/Album/photo.jpg", noise(3, 300_000));
        for (int i = 0; i < 40; i++) m.files.put("/Album/small " + i + ".txt", words(10 + i, 700 * i));
        m.files.put("/Album/large.txt", words(4, large));
        m.files.put("/Album/large.mp4", noise(5, large));
        // Starts like something that packs well, and then doesn't.
        m.files.put("/Album/mixed.bin", Mem.join(words(6, large / 2), noise(7, large)));
        return m;
    }

    private static Packer.Options options(Kind kind, Level level) {
        Packer.Options o = new Packer.Options();
        o.kind = kind;
        o.level = level;
        return o;
    }

    private static Packer pack(FileSource from, FileSource to, String name, Packer.Options o, String... paths) throws IOException {
        Packer p = new Packer(from, Arrays.asList(paths), to, "/", name, o);
        Count c = new Count();
        p.run(c, DIRECT, Stop.NEVER);
        Check.same(c.allBytes, c.bytes, "bytes");
        Check.same(c.allFiles, c.files, "files");
        return p;
    }

    /** Every file and folder in a source, by its path. */
    private static Map<String, FileItem> walk(FileSource s, String folder) throws IOException {
        Map<String, FileItem> all = new TreeMap<>();
        for (FileItem i : SourceContract.list(s, folder).values()) {
            all.put(i.path, i);
            if (i.folder) all.putAll(walk(s, i.path));
        }
        return all;
    }

    private static void same(MemorySource from, ArchiveSource got) throws IOException {
        Map<String, FileItem> there = walk(got, "/");
        for (Map.Entry<String, FileItem> e : walk(from, "/").entrySet()) {
            FileItem i = there.remove(e.getKey());
            Check.that(i != null, e.getKey() + " is missing");
            Check.same(e.getValue().folder, i.folder, e.getKey());
            Check.same(TIME, i.modified, e.getKey());
            if (i.folder) continue;
            Check.same(e.getValue().size, i.size, e.getKey());
            Check.same(from.files.get(e.getKey()), SourceContract.read(got, e.getKey()), e.getKey());
        }
        Check.same(Collections.emptySet(), there.keySet());
    }

    private static ArchiveSource open(FileSource s, String path, String password) throws IOException {
        ArchiveSource a = new ArchiveSource(new Spot(s, path));
        if (password != null && a.encrypted(Stop.NEVER)) Check.that(a.unlock(password.toCharArray(), Stop.NEVER), "the password");
        return a;
    }

    private static void both(Packer.Options o, int large) throws IOException {
        MemorySource from = album(large);
        String name = "Album." + o.kind.ending, password = o.password == null ? null : new String(o.password);
        File folder = Check.folder();
        for (FileSource to : new FileSource[] {new DeviceSource("device", "Here", folder, null), memory()}) {
            Packer p = pack(from, to, name, o, "/Album");
            Check.same(0, p.left().size());
            Check.same(from.files.size(), p.files());
            long size = 0;
            for (String path : p.made()) {
                long s = to.stat(path, Stop.NEVER).size;
                if (o.part > 0) Check.that(s <= o.part && s > 0, path);
                size += s;
            }
            Check.same(size, p.size());
            Check.same(p.made().size(), SourceContract.list(to, "/").size());
            try (ArchiveSource a = open(to, p.made().get(0), password)) {
                same(from, a);
            }
        }
    }

    private static MemorySource memory() {
        MemorySource m = new MemorySource();
        m.can.add(Can.MOVE);
        return m;
    }

    // Everything there and back.

    @Test(seconds = 120)
    public void zip() throws IOException {
        for (Level l : Level.values()) both(options(Kind.ZIP, l), 3_000_000);
    }

    @Test(seconds = 240)
    public void sevenZip() throws IOException {
        both(options(Kind.SEVEN, Level.STORE), 9_000_000);
        both(options(Kind.SEVEN, Level.FAST), 5_000_000);
        both(options(Kind.SEVEN, Level.NORMAL), 1_500_000);
        both(options(Kind.SEVEN, Level.BEST), 1_500_000);
    }

    @Test(seconds = 240)
    public void tar() throws IOException {
        both(options(Kind.TAR, Level.STORE), 2_000_000);
        for (Level l : Level.values()) both(options(Kind.TAR_GZ, l), 2_000_000);
        for (Level l : Level.values()) both(options(Kind.TAR_XZ, l), l == Level.FAST ? 5_000_000 : 1_200_000);
    }

    @Test(seconds = 120)
    public void passwords() throws IOException {
        for (Kind k : new Kind[] {Kind.ZIP, Kind.SEVEN}) {
            for (boolean hide : new boolean[] {false, true}) {
                if (hide && k == Kind.ZIP) continue;
                for (Level l : new Level[] {Level.STORE, Level.FAST}) {
                    Packer.Options o = options(k, l);
                    o.password = "Grüße, 42".toCharArray();
                    o.hideNames = hide;
                    both(o, 1_300_000);
                }
            }
        }
    }

    @Test
    public void aWrongPasswordOpensNothing() throws IOException {
        for (Kind k : new Kind[] {Kind.ZIP, Kind.SEVEN}) {
            Packer.Options o = options(k, Level.NORMAL);
            o.password = "secret".toCharArray();
            o.hideNames = true;
            MemorySource to = memory();
            pack(album(1000), to, "a", o, "/Album");
            ArchiveSource a = new ArchiveSource(new Spot(to, "/a"));
            Check.that(a.encrypted(Stop.NEVER), "encrypted");
            Check.that(!a.unlock("Secret".toCharArray(), Stop.NEVER), "a wrong one");
            if (k == Kind.SEVEN) Check.fails(SourceException.Kind.LOCKED, () -> SourceContract.list(a, "/"));
            else Check.fails(SourceException.Kind.LOCKED, () -> SourceContract.read(a, "/Album/one"));
            // What could be seen without the password.
            String all = new String(to.files.get("/a"), StandardCharsets.ISO_8859_1);
            Check.same(k == Kind.ZIP, all.contains("photo.jpg"));
            Check.that(!all.contains("p\0h\0o\0t\0o"), "no names");
            a.close();
        }
    }

    @Test(seconds = 120)
    public void parts() throws IOException {
        for (Kind k : Kind.values()) {
            Packer.Options o = options(k, Level.FAST);
            o.part = 1_000_003;
            both(o, 1_500_000);
            // The start of a .7z, and what stands in front of a large file in a .zip, can lie across a border.
            o.level = Level.STORE;
            o.part = 64 << 10;
            both(o, 1_200_000);
        }
    }

    @Test
    public void aSinglePartIsTheWholeFile() throws IOException {
        Packer.Options o = options(Kind.ZIP, Level.NORMAL);
        o.part = 1 << 30;
        MemorySource to = memory();
        Check.same(Collections.singletonList("/a.zip"), pack(album(100), to, "a.zip", o, "/Album").made());
        Check.same(Collections.singleton("/a.zip"), to.files.keySet());
    }

    @Test
    public void tinyParts() throws IOException {
        for (Kind k : Kind.values()) {
            MemorySource m = new MemorySource();
            m.time = TIME;
            m.files.put("/a.txt", words(1, 2_000_000));
            Packer.Options o = options(k, Level.FAST);
            o.part = 5000;
            File folder = Check.folder();
            DeviceSource to = new DeviceSource("device", "Here", folder, null);
            Packer p = pack(m, to, "a", o, "/a.txt");
            Check.that(p.made().size() > 100, p.made().size() + " parts");
            try (ArchiveSource a = open(to, p.made().get(0), null)) {
                same(m, a);
            }
        }
    }

    // What others say to it.

    @Test
    public void javaReadsZip() throws IOException {
        MemorySource from = album(2_500_000);
        for (Level l : Level.values()) {
            File folder = Check.folder();
            pack(from, new DeviceSource("device", "Here", folder, null), "a.zip", options(Kind.ZIP, l), "/Album");
            int files = 0;
            try (ZipFile z = new ZipFile(new File(folder, "a.zip"))) {
                for (ZipEntry e : Collections.list(z.entries())) {
                    if (e.isDirectory()) continue;
                    files++;
                    Check.same(from.files.get("/" + e.getName()), z.getInputStream(e).readAllBytes(), e.getName());
                    Check.same(TIME, e.getTime(), e.getName());
                }
            }
            Check.same(from.files.size(), files);
            // From the start to the end, without the list. What is stored has its size in front of it here.
            MemorySource far = memory();
            pack(from, far, "a.zip", options(Kind.ZIP, l), "/Album");
            for (byte[] b : new byte[][] {Files.readAllBytes(new File(folder, "a.zip").toPath()), far.files.get("/a.zip")}) {
                files = 0;
                try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b))) {
                    for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                        if (e.isDirectory()) continue;
                        files++;
                        Check.same(from.files.get("/" + e.getName()), z.readAllBytes(), e.getName());
                    }
                }
                Check.same(from.files.size(), files);
            }
        }
    }

    @Test
    public void javaReadsPackedStreams() throws IOException {
        MemorySource from = album(5_000_000);
        File folder = Check.folder();
        DeviceSource to = new DeviceSource("device", "Here", folder, null);
        pack(from, to, "a.tar", options(Kind.TAR, Level.STORE), "/Album");
        pack(from, to, "a.tar.gz", options(Kind.TAR_GZ, Level.FAST), "/Album");
        pack(from, to, "a.tar.xz", options(Kind.TAR_XZ, Level.FAST), "/Album");
        byte[] tar = Files.readAllBytes(new File(folder, "a.tar").toPath());
        Check.same(0, tar.length % 10_240);
        try (InputStream z = new GZIPInputStream(Files.newInputStream(new File(folder, "a.tar.gz").toPath()))) {
            Check.same(tar, z.readAllBytes());
        }
        // It reads the list of the blocks at the end first.
        try (SeekableXZInputStream z = new SeekableXZInputStream(new SeekableFileInputStream(new File(folder, "a.tar.xz")))) {
            Check.same((tar.length + (4 << 20) - 1) / (4 << 20), z.getBlockCount());
            Check.same((long) tar.length, z.length());
            Check.same(tar, z.readAllBytes());
        }
    }

    @Test(seconds = 60)
    public void moreFilesThanOldZipsCanCount() throws IOException {
        MemorySource m = new MemorySource();
        m.time = TIME;
        for (int i = 0; i < 66_000; i++) m.files.put("/" + i, new byte[i % 3]);
        for (Kind k : new Kind[] {Kind.ZIP, Kind.SEVEN}) {
            MemorySource to = memory();
            String[] paths = m.files.keySet().toArray(new String[0]);
            Check.same(66_000, pack(m, to, "a", options(k, Level.FAST), paths).files());
            try (ArchiveSource a = open(to, "/a", null)) {
                Check.same(66_000, SourceContract.list(a, "/").size());
                Check.same(m.files.get("/65999"), SourceContract.read(a, "/65999"));
            }
        }
    }

    // What goes wrong.

    private static MemorySource few() {
        MemorySource m = new MemorySource();
        m.time = TIME;
        m.files.put("/a.txt", words(1, 20_000));
        m.files.put("/b.txt", words(2, 30_000));
        m.files.put("/c large.txt", words(3, 3_000_000));
        m.files.put("/d.txt", words(4, 40_000));
        m.files.put("/e large.jpg", noise(5, 3_000_000));
        m.files.put("/f.txt", words(6, 50_000));
        return m;
    }

    private static String[] paths(MemorySource m) {
        return m.files.keySet().toArray(new String[0]);
    }

    /** Both on a disk, where the front can be written over, and elsewhere. */
    private static FileSource[] places() {
        return new FileSource[] {new DeviceSource("device", "Here", Check.folder(), null), memory()};
    }

    private static boolean nothing(FileSource to) throws IOException {
        if (to instanceof MemorySource) Check.same(0, ((MemorySource) to).open.get(), "open files");
        return SourceContract.list(to, "/").isEmpty();
    }

    @Test
    public void aFileThatCannotBeReadIsLeftOut() throws IOException {
        for (Kind k : Kind.values()) {
            for (String bad : new String[] {"/b.txt", "/c large.txt", "/e large.jpg"}) {
                for (FileSource to : places()) {
                    MemorySource m = few();
                    m.wrong.put(bad, new SourceException(SourceException.Kind.DENIED, "Not this one."));
                    Packer p = pack(m, to, "a", options(k, Level.FAST), paths(m));
                    Check.same(1, p.left().size());
                    Check.same(bad.substring(1), p.left().get(0).name);
                    Check.same("Not this one.", p.left().get(0).why);
                    Check.same(5, p.files());
                    try (ArchiveSource a = open(to, "/a", null)) {
                        m.files.remove(bad);
                        same(m, a);
                    }
                }
            }
        }
    }

    @Test
    public void aFileThatBreaksOff() throws IOException {
        for (Kind k : Kind.values()) {
            for (String bad : new String[] {"/b.txt", "/c large.txt", "/e large.jpg"}) {
                for (FileSource to : places()) {
                    MemorySource m = few();
                    m.wrong.put(bad, new SourceException(SourceException.Kind.DAMAGED, "It ends here."));
                    m.wrongAfter = bad.equals("/b.txt") ? 20_000 : 2_500_000;
                    Packer.Options o = options(k, Level.FAST);
                    if (k.locks()) o.password = "secret".toCharArray();
                    Packer p = pack(m, to, "a", o, paths(m));
                    Check.same(1, p.left().size());
                    Check.that(p.left().get(0).why.contains("It ends here."), p.left().get(0).why);
                    try (ArchiveSource a = open(to, "/a", "secret")) {
                        // In front of a large file in a .tar stands its size, and nobody can take that back.
                        boolean there = !bad.equals("/b.txt") && k != Kind.ZIP && k != Kind.SEVEN;
                        byte[] b = m.files.remove(bad);
                        if (there) m.files.put(bad, Arrays.copyOf(Arrays.copyOf(b, m.wrongAfter), b.length));
                        Check.same(m.files.size(), p.files());
                        same(m, a);
                    }
                }
            }
        }
    }

    /** The connection is gone again and again, each time for a moment. */
    @Test
    public void goesOnAfterABreak() throws IOException {
        int[] pauses = Input.PAUSES.clone();
        Arrays.fill(Input.PAUSES, 1);
        try {
            for (Kind k : Kind.values()) {
                MemorySource m = few();
                m.most = 64 << 10;
                int[] calls = {0};
                m.before = () -> {
                    synchronized (calls) {
                        m.breaks = ++calls[0] % 7 == 0;
                    }
                };
                MemorySource to = memory();
                Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", options(k, Level.FAST));
                p.run(new Count(), DIRECT, Stop.NEVER);
                Check.that(calls[0] > 20, calls[0] + " reads");
                Check.same(0, p.left().size());
                m.before = () -> { };
                m.breaks = false;
                try (ArchiveSource a = open(to, "/a", null)) {
                    same(m, a);
                }
            }
        } finally {
            System.arraycopy(pauses, 0, Input.PAUSES, 0, pauses.length);
        }
    }

    @Test
    public void endsWhenThePlaceStaysAway() throws IOException {
        int[] pauses = Input.PAUSES.clone();
        Arrays.fill(Input.PAUSES, 1);
        try {
            for (Kind k : Kind.values()) {
                for (FileSource to : places()) {
                    MemorySource m = few();
                    m.most = 64 << 10;
                    int[] calls = {0};
                    m.before = () -> {
                        synchronized (calls) {
                            m.offline |= ++calls[0] == 20;
                        }
                    };
                    Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", options(k, Level.FAST));
                    Check.fails(SourceException.Kind.OFFLINE, () -> p.run(new Count(), DIRECT, Stop.NEVER));
                    Check.that(nothing(to), "nothing stays");
                    Check.same(0, m.open.get());
                }
            }
        } finally {
            System.arraycopy(pauses, 0, Input.PAUSES, 0, pauses.length);
        }
    }

    @Test
    public void nothingStaysWhenThePlaceIsFull() throws IOException {
        for (Kind k : Kind.values()) {
            for (long part : new long[] {0, 100_000}) {
                MemorySource to = memory(), m = few();
                to.files.put("/other", new byte[10]);
                to.room = 3_500_000;
                Packer.Options o = options(k, Level.FAST);
                o.part = part;
                Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", o);
                Check.fails(SourceException.Kind.NO_SPACE, () -> p.run(new Count(), DIRECT, Stop.NEVER));
                Check.same(Collections.singleton("/other"), to.files.keySet());
                Check.same(0, to.open.get());
                Check.same(0, m.open.get());
            }
        }
    }

    @Test
    public void stops() throws IOException {
        for (Kind k : Kind.values()) {
            for (int at : new int[] {0, 90_000, 2_500_000}) {
                for (FileSource to : places()) {
                    MemorySource m = few();
                    StopSwitch stop = new StopSwitch();
                    Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", options(k, Level.FAST));
                    Check.fails(StoppedException.class, () -> p.run(new Count() {
                        @Override
                        public void total(long b, long f) {
                            if (at == 0) stop.stop();
                        }

                        @Override
                        public void done(long b, long f) {
                            if (b > at) stop.stop();
                        }
                    }, DIRECT, stop));
                    Check.that(nothing(to), "nothing stays");
                }
            }
        }
    }

    @Test
    public void neverTakesAnotherFilesPlace() throws IOException {
        for (long part : new long[] {0, 100_000}) {
            for (FileSource to : places()) {
                String there = part > 0 ? "/a.001" : "/a";
                SourceContract.write(to, there, new byte[] {1, 2, 3}, false);
                Packer.Options o = options(Kind.ZIP, Level.FAST);
                o.part = part;
                MemorySource m = few();
                Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", o);
                Check.fails(SourceException.Kind.EXISTS, () -> p.run(new Count(), DIRECT, Stop.NEVER));
                Check.same(new byte[] {1, 2, 3}, SourceContract.read(to, there));
            }
        }
    }

    /** What is listed with one size can have another one when its turn comes. */
    @Test
    public void filesThatChangeMeanwhile() throws IOException {
        byte[][] sizes = {words(3, 100), words(3, 1_100_000), words(3, 1_400_000), new byte[0]};
        for (Kind k : Kind.values()) {
            for (byte[] before : sizes) {
                for (byte[] after : sizes) {
                    if (before == after) continue;
                    for (FileSource to : places()) {
                        MemorySource m = new MemorySource();
                        m.time = TIME;
                        m.files.put("/a.txt", words(1, 20_000));
                        m.files.put("/b.txt", before);
                        m.files.put("/c.txt", words(2, 30_000));
                        Packer p = new Packer(m, Arrays.asList(paths(m)), to, "/", "a", options(k, Level.FAST));
                        p.run(new Count() {
                            @Override
                            public void total(long b, long f) {
                                m.files.put("/b.txt", after);
                            }
                        }, DIRECT, Stop.NEVER);
                        Check.same(0, p.left().size());
                        try (ArchiveSource a = open(to, "/a", null)) {
                            same(m, a);
                        }
                    }
                }
            }
        }
    }

    // What goes in.

    @Test
    public void twoWithTheSameName() throws IOException {
        MemorySource m = new MemorySource();
        m.folders.addAll(Arrays.asList("/1", "/2", "/2/Pictures", "/3", "/3/pictures"));
        m.files.put("/1/a.txt", new byte[] {1});
        m.files.put("/2/a.txt", new byte[] {2});
        m.files.put("/2/Pictures/p", new byte[] {3});
        m.files.put("/3/pictures/p", new byte[] {4});
        MemorySource to = memory();
        pack(m, to, "a", options(Kind.ZIP, Level.FAST), "/1/a.txt", "/2/a.txt", "/2/Pictures", "/3/pictures");
        try (ArchiveSource a = open(to, "/a", null)) {
            Check.same(new byte[] {1}, SourceContract.read(a, "/a.txt"));
            Check.same(new byte[] {2}, SourceContract.read(a, "/a (2).txt"));
            Check.same(new byte[] {3}, SourceContract.read(a, "/Pictures/p"));
            Check.same(new byte[] {4}, SourceContract.read(a, "/pictures (2)/p"));
        }
    }

    @Test
    public void links() throws IOException {
        File folder = Check.folder();
        DeviceSource s = new DeviceSource("device", "Here", folder, null);
        s.makeFolder("/in", Stop.NEVER);
        SourceContract.write(s, "/in/real.txt", new byte[] {1, 2, 3}, false);
        s.makeFolder("/in/folder", Stop.NEVER);
        try {
            Files.createSymbolicLink(new File(folder, "in/file link").toPath(), new File(folder, "in/real.txt").toPath());
        } catch (FileSystemException e) {
            return; // Android's shared storage has no links.
        }
        Files.createSymbolicLink(new File(folder, "in/folder link").toPath(), new File(folder, "in").toPath());
        Files.createSymbolicLink(new File(folder, "in/broken").toPath(), new File(folder, "nothing").toPath());
        Files.createSymbolicLink(new File(folder, "in/outside").toPath(), new File("/etc/passwd").toPath());
        for (Kind k : Kind.values()) {
            MemorySource to = memory();
            Packer p = pack(s, to, "a", options(k, Level.FAST), "/in");
            List<String> left = new ArrayList<>();
            for (Packer.Left l : p.left()) left.add(l.name);
            Collections.sort(left);
            Check.same(Arrays.asList("in/broken", "in/folder link", "in/outside"), left);
            try (ArchiveSource a = open(to, "/a", null)) {
                Check.same(new byte[] {1, 2, 3}, SourceContract.read(a, "/in/file link"));
                Check.same(4, walk(a, "/").size());
            }
        }
    }

    /** Out of one archive into another one. What the first one knows nothing about are sizes. */
    @Test
    public void outOfAnArchive() throws IOException {
        MemorySource m = new MemorySource(), to = memory();
        for (String n : new String[] {"album-gnu.tar.gz", "album.7z", "words.xz", "words.bz2", "album.zip"}) m.files.put("/" + n, Mem.sample(n));
        for (String n : m.files.keySet().toArray(new String[0])) {
            for (Kind k : Kind.values()) {
                try (ArchiveSource from = new ArchiveSource(new Spot(m, n))) {
                    String[] paths = SourceContract.list(from, "/").keySet().stream().map(x -> "/" + x).toArray(String[]::new);
                    String name = n.substring(1) + "." + k.ending;
                    Packer p = new Packer(from, Arrays.asList(paths), to, "/", name, options(k, Level.FAST));
                    p.run(new Count(), DIRECT, Stop.NEVER);
                    try (ArchiveSource a = open(to, "/" + name, null)) {
                        for (Map.Entry<String, FileItem> e : walk(from, "/").entrySet()) {
                            if (e.getValue().folder || e.getValue().link) continue;
                            Check.same(SourceContract.read(from, e.getKey()), SourceContract.read(a, e.getKey()), name + e.getKey());
                        }
                    }
                }
            }
        }
    }

    @Test
    public void nothingToPack() throws IOException {
        MemorySource m = few();
        Packer p = new Packer(m, Collections.singletonList("/gone"), memory(), "/", "a", options(Kind.ZIP, Level.FAST));
        Check.fails(SourceException.Kind.UNSUPPORTED, () -> p.run(new Count(), DIRECT, Stop.NEVER));
        Check.same("gone", p.left().get(0).name);
    }
}
