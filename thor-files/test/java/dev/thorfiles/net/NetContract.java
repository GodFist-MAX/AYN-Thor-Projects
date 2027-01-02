package dev.thorfiles.net;

import static dev.thorfiles.Check.fails;
import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

/** What every server has to do on top of {@link SourceContract}, whatever it speaks. */
final class NetContract {
    interface Maker {
        /** A source for the same server, through the proxy if it isn't null. */
        FileSource make(Proxy through) throws IOException;
    }

    /** What a server doesn't do, through no fault of the client. */
    static final class Limits {
        /** Signs that it doesn't allow in names. */
        String badInFiles = "";
        String badInFolders = "";
        /** It leaves names that start with a dot out of its lists. So the app leaves the folders there. */
        boolean hides;
        /** It leaves links out of its lists. */
        boolean noLinks;
        /** An upload survives a break. */
        boolean goesOn;

        static Limits names(String badInFiles, String badInFolders) {
            Limits l = new Limits();
            l.badInFiles = badInFiles;
            l.badInFolders = badInFolders;
            return l;
        }

        Limits goesOn() {
            goesOn = true;
            return this;
        }
    }

    static final String[] NAMES = {
        "plain.txt", "with some spaces.txt", "Ärger mit Ümläuten é ñ.txt", "日本語のファイル.txt", "emoji 😀👩‍🚀.txt",
        "(brackets) {x}.txt", "100% & more #1 + 2 = 3.txt", "semi;colon, comma.txt", "'quote' `tick`.txt",
        "-starts with a dash", ".hidden", "tilde~ $HOME !x.txt", "two  spaces.txt", "%41%2f.txt"
    };
    /** Not every server allows these. */
    static final String[] UNIX_NAMES = {"star * and ? [a-z].txt", " starts with a space", "back\\slash", "a \"b\" <c> | d:e.txt"};

    private final FileSource s;
    private final Maker maker;
    private final Proxy proxy;
    private final Limits limits;
    private final String top;

    private NetContract(Maker maker, Proxy proxy, String root, Limits limits) throws IOException {
        this.maker = maker;
        this.proxy = proxy;
        this.limits = limits;
        s = maker.make(null);
        top = root + "/test " + Long.toString(System.nanoTime(), 36);
    }

    /** @param root the folder that gets the test folder, or "" for the top */
    static void all(Maker maker, Proxy proxy, String root, Limits limits) throws Exception {
        NetContract c = new NetContract(maker, proxy, root, limits);
        boolean good = false;
        try {
            c.s.makeFolder(c.top, Stop.NEVER);
            c.contract();
            c.names();
            c.times();
            c.anywhere();
            c.together();
            c.inside();
            c.stopping();
            if (proxy != null) {
                c.broken();
                c.brokenWrite();
                c.gone();
            }
            if (Servers.BIG) c.big();
            good = true;
        } finally {
            try {
                clear(c.s, c.top, limits);
            } catch (IOException e) {
                if (good) throw e;
            }
            c.s.close();
        }
    }

    /** @param inside whether the server takes two connections, which a copy inside it needs */
    static void fewConnections(FileSource s, boolean inside) throws Exception {
        NetContract c = new NetContract(through -> s, null, "", new Limits());
        s.makeFolder(c.top, Stop.NEVER);
        try {
            c.together();
            if (inside) c.inside();
        } finally {
            clear(s, c.top, c.limits);
        }
    }

    private void contract() throws IOException {
        try {
            SourceContract.writing(s, top);
        } catch (SourceException e) {
            // That is near the end, when the contract deletes its only folder.
            if (!limits.hides || e.kind != Kind.UNSUPPORTED || !e.getMessage().contains("hidden")) throw e;
            clear(s, top, limits);
            s.makeFolder(top, Stop.NEVER);
        }
    }

    static byte[] read(SeekableByteChannel c, long from, int length) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(length);
        c.position(from);
        while (b.hasRemaining()) if (c.read(b) < 0) break;
        return Arrays.copyOf(b.array(), b.position());
    }

    static void write(FileSource s, String path, byte[] data, boolean replace) throws IOException {
        try (FileSink out = s.write(path, data.length, replace, Stop.NEVER)) {
            for (int i = 0; i < data.length; i += 50_000) out.write(data, i, Math.min(50_000, data.length - i));
            out.commit();
        }
    }

    static void clear(FileSource s, String folder, Limits limits) throws IOException {
        // A server can still be busy with an upload that was stopped.
        for (int tries = 0; tries < 5; tries++) {
            try {
                clearOnce(s, folder, limits);
                return;
            } catch (SourceException e) {
                if (!e.getMessage().contains("empty")) throw e;
                Wire.pause(500, Stop.NEVER);
            }
        }
        clearOnce(s, folder, limits);
    }

    private static void clearOnce(FileSource s, String folder, Limits limits) throws IOException {
        for (FileItem i : SourceContract.list(s, folder).values()) {
            try {
                if (i.folder) clear(s, i.path, limits);
                else s.delete(i.path, Stop.NEVER);
            } catch (SourceException e) {
                // A write that was stopped removes its part in the background.
                if (e.kind != Kind.NOT_FOUND || !FileSink.isPart(i.name)) throw e;
            }
        }
        deleteFolder(s, folder, limits);
    }

    private static void deleteFolder(FileSource s, String folder, Limits limits) throws IOException {
        if (!limits.hides) {
            s.delete(folder, Stop.NEVER);
            return;
        }
        fails(Kind.UNSUPPORTED, () -> s.delete(folder, Stop.NEVER));
        ((DavSource) s).removeFolder(folder, Stop.NEVER);
    }

    private static boolean has(String name, String signs) {
        return name.chars().anyMatch(c -> signs.indexOf(c) >= 0);
    }

    private void names() throws IOException {
        List<String> all = new ArrayList<>(Arrays.asList(NAMES));
        all.addAll(Arrays.asList(UNIX_NAMES));
        String folder = top + "/names";
        s.makeFolder(folder, Stop.NEVER);
        for (String n : new ArrayList<>(all)) {
            byte[] data = n.getBytes(StandardCharsets.UTF_8);
            if (has(n, limits.badInFiles)) {
                fails(Kind.BAD_NAME, () -> write(s, folder + "/" + n, data, false));
                all.remove(n);
                continue;
            }
            write(s, folder + "/" + n, data, false);
            FileItem i = s.stat(folder + "/" + n, Stop.NEVER);
            that(i != null, "stat of " + n);
            same(n, i.name, "name");
            same((long) data.length, i.size, "size of " + n);
            same(data, SourceContract.read(s, folder + "/" + n), "content of " + n);
        }
        Map<String, FileItem> got = SourceContract.list(s, folder);
        if (limits.hides) for (String n : all) if (n.startsWith(".")) got.put(n, s.stat(folder + "/" + n, Stop.NEVER));
        for (String n : all) that(got.containsKey(n), n + " is missing in " + got.keySet());
        same(all.size(), got.size(), "files");
        for (String n : all) {
            String sub = folder + "/" + n + "_folder";
            if (has(n, limits.badInFolders)) {
                fails(Kind.BAD_NAME, () -> s.makeFolder(sub, Stop.NEVER));
                continue;
            }
            s.makeFolder(sub, Stop.NEVER);
            write(s, sub + "/" + n, new byte[] {1}, false);
            that(SourceContract.list(s, sub).containsKey(n) || limits.hides && n.startsWith("."), "in a folder with a name like " + n);
            s.move(sub + "/" + n, sub + "/" + n + "2", Stop.NEVER);
            s.delete(sub + "/" + n + "2", Stop.NEVER);
            deleteFolder(s, sub, limits);
        }
    }

    private void anywhere() throws IOException {
        byte[] data = SourceContract.bytes(5_000_000, 3);
        String p = top + "/read.bin";
        write(s, p, data, false);
        try (SeekableByteChannel c = s.open(p, Stop.NEVER)) {
            Random r = new Random(4);
            for (int i = 0; i < 40; i++) {
                int from = r.nextInt(data.length);
                int length = Math.min(data.length - from, 1 + r.nextInt(i % 4 == 0 ? 400_000 : 3_000));
                same(Arrays.copyOfRange(data, from, from + length), read(c, from, length), length + " bytes at " + from);
            }
            same(0, read(c, data.length + 1000L, 10).length, "far behind the end");
            same(Arrays.copyOfRange(data, data.length - 22, data.length), read(c, data.length - 22, 100), "the end");
            that(Arrays.equals(data, read(c, 0, data.length)), "everything");
        }
    }

    private void together() throws Exception {
        byte[] data = SourceContract.bytes(600_000, 5);
        List<Thread> threads = new ArrayList<>();
        AtomicReference<Throwable> bad = new AtomicReference<>();
        for (int i = 0; i < 8; i++) {
            String p = top + "/together " + i;
            Thread t = new Thread(() -> {
                try {
                    write(s, p, data, false);
                    that(Arrays.equals(data, SourceContract.read(s, p)), p);
                    SourceContract.list(s, top);
                    s.delete(p, Stop.NEVER);
                } catch (Throwable e) {
                    bad.set(e);
                }
            });
            t.start();
            threads.add(t);
        }
        for (Thread t : threads) t.join();
        if (bad.get() != null) throw new AssertionError(bad.get());
    }

    /**
     * Copies inside a server, several at a time, as if it couldn't do that by itself. Each one reads and writes at once
     * and looks something up meanwhile. Where a server takes few connections, they must not wait for each other.
     */
    private void inside() throws Exception {
        String from = top + "/inside", to = top + "/copies";
        byte[] small = SourceContract.bytes(200_000, 10), big = SourceContract.bytes(20_000_000, 11);
        s.makeFolder(from, Stop.NEVER);
        s.makeFolder(to, Stop.NEVER);
        write(s, from + "/big", big, false);
        for (int i = 0; i < 12; i++) write(s, from + "/" + i, small, false);
        List<Thread> threads = new ArrayList<>();
        AtomicReference<Throwable> bad = new AtomicReference<>();
        long start = System.nanoTime();
        for (int i = 0; i < 5; i++) {
            int first = i;
            Thread t = new Thread(() -> {
                try {
                    if (first == 4) copy(from + "/big", to + "/big");
                    else for (int n = first; n < 12; n += 4) copy(from + "/" + n, to + "/" + n);
                } catch (Throwable e) {
                    bad.set(e);
                }
            });
            t.start();
            threads.add(t);
        }
        for (Thread t : threads) t.join();
        if (bad.get() != null) throw new AssertionError(bad.get());
        long took = (System.nanoTime() - start) / 1_000_000;
        that(took < 20_000, "The copies took " + took + " ms");
        that(Arrays.equals(big, SourceContract.read(s, to + "/big")), "the big copy");
        for (int i = 0; i < 12; i++) that(Arrays.equals(small, SourceContract.read(s, to + "/" + i)), "copy " + i);
    }

    private void copy(String from, String to) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(64 * 1024);
        try (SeekableByteChannel in = s.open(from, Stop.NEVER)) {
            // The one starts to read before it writes, the other the other way round.
            if (from.hashCode() % 2 == 0) in.read(b);
            try (FileSink out = s.write(to, in.size(), false, Stop.NEVER)) {
                do {
                    out.write(b.array(), 0, b.position());
                    b.clear();
                } while (in.read(b) >= 0);
                that(s.stat(from, Stop.NEVER) != null, "the original");
                out.commit();
            }
        }
    }

    private void times() throws IOException {
        long t = 1_234_567_890_000L;
        for (boolean replace : new boolean[] {false, true}) {
            try (FileSink out = s.write(top + "/time.txt", 3, replace, Stop.NEVER)) {
                out.setTime(t);
                out.write(new byte[] {1, 2, 3});
                out.commit();
            }
            long got = s.stat(top + "/time.txt", Stop.NEVER).modified;
            that(!s.can().contains(Can.SET_TIME) || Math.abs(got - t) <= 2000, "the time that came with the file: " + got);
            t -= 86_400_000;
        }
        s.delete(top + "/time.txt", Stop.NEVER);
    }

    private void stopping() throws IOException {
        StopSwitch stop = new StopSwitch();
        byte[] data = SourceContract.bytes(3_000_000, 6);
        write(s, top + "/stop.bin", data, false);
        try (SeekableByteChannel c = s.open(top + "/stop.bin", stop)) {
            read(c, 0, 100_000);
            stop.stop();
            fails(StoppedException.class, () -> read(c, 200_000, 2_500_000));
        }
        StopSwitch stop2 = new StopSwitch();
        try (FileSink out = s.write(top + "/stopped", -1, false, stop2)) {
            out.write(data);
            stop2.stop();
            fails(StoppedException.class, () -> {
                for (int i = 0; i < 50; i++) out.write(data);
                out.commit();
            });
        }
        same(null, s.stat(top + "/stopped", Stop.NEVER), "the stopped file");
    }

    private void broken() throws IOException {
        byte[] data = SourceContract.bytes(6_000_000, 7);
        String p = top + "/break.bin";
        write(s, p, data, false);
        try (FileSource far = maker.make(proxy); SeekableByteChannel c = far.open(p, Stop.NEVER)) {
            read(c, 0, 10);
            proxy.cutDown.set(2_000_000);
            that(Arrays.equals(data, read(c, 0, data.length)), "the content after a break");
            that(proxy.cutDown.get() > 1L << 50, "the connection was cut");
            proxy.cutNow();
            that(Arrays.equals(Arrays.copyOfRange(data, 1_000_000, 3_000_000), read(c, 1_000_000, 2_000_000)),
                "the content after another break");
            proxy.cutNow();
            that(SourceContract.list(far, top).containsKey("break.bin"), "the list after a break");
            write(s, p, SourceContract.bytes(6_000_001, 8), true);
            // Not from where it was, because what comes next there is in the memory already.
            fails(Kind.DAMAGED, () -> read(c, 0, 200_000));
        }
    }

    private void brokenWrite() throws Exception {
        String p = top + "/cut.bin";
        byte[] data = SourceContract.bytes(8_000_000, 9);
        try (FileSource far = maker.make(proxy)) {
            same(null, far.stat(p, Stop.NEVER), "before");
            proxy.cutUp.set(1_500_000);
            if (limits.goesOn) {
                write(far, p, data, false);
                that(proxy.cutUp.get() > 1L << 50, "the connection was cut");
                that(Arrays.equals(data, SourceContract.read(s, p)), "the upload goes on after a break");
                proxy.refuse = true;
                proxy.cutUp.set(1_500_000);
                fails(Kind.OFFLINE, () -> write(far, top + "/cut2.bin", data, false));
                proxy.refuse = false;
                same(null, s.stat(top + "/cut2.bin", Stop.NEVER), "the cut file");
                write(far, top + "/cut2.bin", data, false);
                that(Arrays.equals(data, SourceContract.read(s, top + "/cut2.bin")), "the second try");
            } else {
                boolean whole = false;
                try {
                    write(far, p, data, false);
                    whole = true;
                } catch (SourceException e) {
                    same(Kind.OFFLINE, e.kind, e.toString());
                }
                that(proxy.cutUp.get() > 1L << 50, "the connection was cut");
                // On a busy machine the break can come before the server has confirmed anything. Then the upload starts again.
                if (whole) that(Arrays.equals(data, SourceContract.read(s, p)), "an upload that went well in spite of the break");
                else same(null, s.stat(p, Stop.NEVER), "the cut file");
                write(far, p, data, whole);
                that(Arrays.equals(data, SourceContract.read(s, p)), "the second try");
            }
            for (int i = 0; SourceContract.list(s, top).keySet().stream().anyMatch(FileSink::isPart); i++) {
                that(i < 50, "left over: " + SourceContract.list(s, top).keySet());
                Thread.sleep(100);
            }
        }
    }

    private void gone() throws IOException {
        try (FileSource far = maker.make(proxy); SeekableByteChannel c = far.open(top + "/read.bin", Stop.NEVER)) {
            read(c, 0, 10);
            proxy.refuse = true;
            proxy.cutNow();
            fails(Kind.OFFLINE, () -> read(c, 3_000_000, 1_000_000));
            fails(Kind.OFFLINE, () -> far.stat(top, Stop.NEVER));
            fails(Kind.OFFLINE, () -> far.list(top, i -> { }, Stop.NEVER));
            fails(Kind.OFFLINE, () -> far.move(top + "/a", top + "/b", Stop.NEVER));
            proxy.refuse = false;
            that(far.stat(top, Stop.NEVER) != null, "back again");
            same(10, read(c, 3_000_000, 10).length, "the open file goes on");
        } finally {
            proxy.refuse = false;
        }
    }

    /** Every 4096 bytes start with their own position, so that a mix-up at 2 or 4 GB shows. */
    private static void stamp(byte[] block, long position) {
        ByteBuffer b = ByteBuffer.wrap(block);
        for (int i = 0; i < block.length; i += 4096) b.putLong(i, position + i);
    }

    private void big() throws IOException {
        long size = (4L << 30) + (64 << 20) + 5;
        String p = top + "/big file.bin";
        byte[] block = new byte[1 << 20];
        long start = System.nanoTime();
        try (FileSink out = s.write(p, size, false, Stop.NEVER)) {
            for (long at = 0; at < size; at += block.length) {
                stamp(block, at);
                out.write(block, 0, (int) Math.min(block.length, size - at));
            }
            out.commit();
        } catch (SourceException e) {
            // Some servers are set up to take only smaller ones. Then that has to be plain.
            if (e.kind != Kind.TOO_BIG) throw e;
            System.out.println("      " + e.getMessage());
            same(null, s.stat(p, Stop.NEVER), "nothing is left of it");
            return;
        }
        System.out.printf("      wrote %d MB/s%n", size * 1000 / (System.nanoTime() - start));
        same(size, s.stat(p, Stop.NEVER).size, "size");
        same(size, SourceContract.list(s, top).get("big file.bin").size, "size in the list");
        try (SeekableByteChannel c = s.open(p, Stop.NEVER)) {
            for (long from : new long[] {0, (2L << 30) - 4096, 2L << 30, (4L << 30) - 8192, 4L << 30, (4L << 30) + (60 << 20)}) {
                byte[] got = read(c, from, 300_000);
                for (int i = 0; i + 8 <= got.length; i += 4096) {
                    same(from + i, ByteBuffer.wrap(got).getLong(i), "position");
                }
            }
            same(5, read(c, size - 5, 100).length, "the end");
            start = System.nanoTime();
            c.position(0);
            ByteBuffer b = ByteBuffer.wrap(block);
            for (long at = 0; at < 1L << 30; at += block.length) {
                b.clear();
                while (b.hasRemaining()) if (c.read(b) < 0) throw new IOException("ended");
                same(at + 4096, b.getLong(4096), "position");
            }
            System.out.printf("      read %d MB/s%n", (1L << 30) * 1000 / (System.nanoTime() - start));
        }
        s.delete(p, Stop.NEVER);
    }

    /** What the container's start script puts there. */
    static void files(FileSource s, String root, Limits limits) throws IOException {
        Map<String, FileItem> all = SourceContract.list(s, root.isEmpty() ? "/" : root);
        same(5368709120L, all.get("big.bin").size, "size of the big file");
        try (SeekableByteChannel c = s.open(root + "/big.bin", Stop.NEVER)) {
            same("END", new String(read(c, 5368709117L, 10), StandardCharsets.US_ASCII), "the end of the big file");
        }
        long old = all.get("old.txt").modified;
        that(Math.abs(old - 1_583_298_367_000L) < 86_400_000, "an old time: " + old);
        long listed = all.get("random.bin").modified, exact = s.stat(root + "/random.bin", Stop.NEVER).modified;
        that(Math.abs(listed - exact) < 60_000, "a new time: " + listed + ", exact " + exact);
        that(all.containsKey(".hidden file") || limits.hides, "hidden files show");
        if (limits.badInFolders.indexOf('*') < 0) {
            that(SourceContract.list(s, root + "/[brackets] {x} *").containsKey("in.txt"), "a folder with signs for patterns");
        }
        same("inner", new String(SourceContract.read(s, root + "/A folder with spaces/ä é ñ 😀 日本.txt"),
            StandardCharsets.UTF_8).trim(), "a file with a name of many kinds");
    }

    /** The links in the same folder. Servers that don't tell about links show what they lead to. */
    static void links(FileSource s, String root, Limits limits) throws IOException {
        Map<String, FileItem> all = SourceContract.list(s, root.isEmpty() ? "/" : root);
        if (limits.noLinks) {
            that(!all.containsKey("link to folder"), "links don't show");
            return;
        }
        FileItem folder = all.get("link to folder"), file = all.get("link to file");
        FileItem asked = s.stat(folder.path, Stop.NEVER);
        same(folder.link, asked.link, "the link to a folder, asked for alone");
        same(folder.folder, asked.folder, "the link to a folder, asked for alone");
        if (folder.link) {
            same(false, folder.folder, "a link is no folder");
            String to = s.follow(folder.path, Stop.NEVER);
            that(to != null && s.stat(to, Stop.NEVER).folder, "the link to a folder leads to " + to);
            that(SourceContract.list(s, to).containsKey("inner"), "the folder behind the link");
            same(root + "/random.bin", s.follow(file.path, Stop.NEVER), "the link to a file");
            FileItem broken = all.get("broken link");
            // ProFTPD leaves it out of its lists.
            if (broken != null) {
                that(broken.link && !broken.folder, "a broken link");
                same(null, s.follow(broken.path, Stop.NEVER), "it leads nowhere");
                fails(SourceException.class, () -> s.open(broken.path, Stop.NEVER));
            }
        } else {
            that(folder.folder, "a link to a folder shows as a folder");
        }
        same(3_000_000, SourceContract.read(s, root + "/link to file").length, "the file behind the link");
    }
}
