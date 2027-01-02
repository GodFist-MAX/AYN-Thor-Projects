package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class WalkerTest {
    /** Counts everything, and waits for the end. */
    private static final class Count extends Walker<Spot> {
        final AtomicInteger files = new AtomicInteger(), folders = new AtomicInteger();
        final Collection<String> names = Collections.synchronizedCollection(new TreeSet<>()), failed = Collections.synchronizedCollection(new TreeSet<>()),
                lost = Collections.synchronizedCollection(new ArrayList<>());
        volatile CountDownLatch over = new CountDownLatch(1);
        boolean parts;

        Count(int threads) {
            super("test", threads);
        }

        @Override
        protected Spot spot(Spot folder) {
            return folder;
        }

        @Override
        protected List<Spot> found(Spot folder, List<FileItem> items) {
            List<Spot> next = new ArrayList<>();
            folders.incrementAndGet();
            for (FileItem i : items) {
                if (i.folder) next.add(new Spot(folder.source, i.path));
                else files.incrementAndGet();
                if (names.size() < 1000) names.add(i.path);
            }
            return next;
        }

        @Override
        protected boolean parts() {
            return parts;
        }

        @Override
        protected void failed(Spot folder, IOException why) {
            failed.add(folder.path);
        }

        @Override
        protected void lost(Spot folder, IOException why) {
            lost.add(folder.source.id());
        }

        @Override
        protected void over() {
            over.countDown();
        }

        Count end() throws InterruptedException {
            Check.that(over.await(50, TimeUnit.SECONDS), "it ends");
            return this;
        }
    }

    private static Count walk(int threads, Spot... from) throws InterruptedException {
        Count c = new Count(threads);
        c.go(Arrays.asList(from));
        return c.end();
    }

    @Test
    public void everythingOnce() throws Exception {
        Place p = new Place("walk");
        int files = p.fill("/", 4, 6, 20, 5);
        Count c = walk(4, p.spot("/"));
        Check.same(files, c.files.get());
        Check.same(1 + 6 + 36 + 216 + 1296, c.folders.get());
        Check.same(c.folders.get(), p.looks());
        Check.same(0, p.busy.get(), "the source isn't busy any more");
    }

    @Test
    public void linksPartsAndThingsThatComeTwice() throws Exception {
        Place p = new Place("walk");
        p.file("/a/one.txt", 5).link("/a/up", "/").link("/a/self", "/a/self").file("/a/.1234.thorfiles-part", 7);
        p.twice = true;
        Count c = walk(3, p.spot("/"));
        Check.same("[/a, /a/one.txt, /a/self, /a/up]", c.names.toString());
        Check.same(3, c.files.get());
        List<FileItem> twice = Walker.read(p, "/a", true, Stop.NEVER);
        Check.same(4, twice.size());
        for (FileItem i : twice) if (i.name.equals("one.txt")) Check.same(5L, i.size);
        Count all = new Count(3);
        all.parts = true;
        all.go(p.spot("/a"));
        Check.same(4, all.end().files.get());
    }

    @Test
    public void goesOnPastWhatCantBeRead() throws Exception {
        Place p = new Place("walk");
        p.file("/a/1", 1).file("/b/2", 1).file("/b/deep/3", 1).file("/c/4", 1);
        p.denied.add("/b");
        Count c = walk(2, p.spot("/"), p.spot("/nowhere"));
        Check.same("[/b, /nowhere]", c.failed.toString());
        Check.same(2, c.files.get());
        Check.same("[]", c.lost.toString());
    }

    @Test
    public void onePlaceGoesAway() throws Exception {
        Place a = new Place("walk"), b = new Place("walk");
        a.fill("/", 3, 10, 2, 1);
        int files = b.fill("/", 3, 8, 2, 1);
        a.delay = b.delay = 1;
        Count c = new Count(4);
        c.go(Arrays.asList(a.spot("/"), b.spot("/")));
        while (a.looks() < 50) Thread.sleep(1);
        a.closed = SourceException.Kind.OFFLINE;
        c.end();
        Check.same(Collections.singletonList(a.id()), new ArrayList<>(c.lost));
        Check.same("[]", c.failed.toString());
        Check.that(a.looks() < 200, "nobody tries the other folders of a place that is gone: " + a.looks());
        Check.that(c.files.get() > files, "the other place is read to its end");
        for (String path : Arrays.asList("/folder 7/folder 7/folder 7", "/folder 0/folder 0/folder 0")) Check.same(1, b.looks.get(path), path);
        Check.same(0, a.busy.get() + b.busy.get());

        // And it can be tried again once it is back.
        a.closed = null;
        a.delay = 0;
        c.over = new CountDownLatch(1);
        int before = a.looks();
        c.go(a.spot("/"));
        c.end();
        Check.same(1 + 10 + 100 + 1000, a.looks() - before);
    }

    @Test
    public void stopsAtOnce() throws Exception {
        Place p = new Place("walk");
        p.fill("/", 3, 20, 2, 1);
        p.hangs.addAll(Arrays.asList("/folder 1", "/folder 2"));
        Count c = new Count(4);
        c.go(p.spot("/"));
        while (!p.looks.containsKey("/folder 1") || !p.looks.containsKey("/folder 2")) Thread.sleep(1);
        long began = System.nanoTime();
        c.close();
        while (c.runs()) Thread.sleep(1);
        long ms = (System.nanoTime() - began) / 1_000_000;
        int files = c.files.get();
        Check.that(ms < 200, "it took " + ms + " ms");
        Check.same(0, p.busy.get());
        c.go(p.spot("/"));
        Thread.sleep(20);
        Check.same(files, c.files.get(), "nothing comes after the stop");
        Check.same(1L, c.over.getCount(), "a stopped walk isn't over");
    }

    @Test
    public void notMoreAtOnceThanAllowed() throws Exception {
        Place near = new Place("walk"), far = new Place("walk", Can.FAR);
        for (Place p : Arrays.asList(near, far)) {
            p.fill("/", 2, 8, 1, 1);
            p.delay = 2;
            walk(Walker.threads(Collections.singletonList(p.spot("/"))), p.spot("/"));
        }
        Check.same(Walker.HERE, near.most.get());
        Check.same(Walker.FAR, far.most.get());
        Check.same(Walker.FAR, Walker.threads(Arrays.asList(near.spot("/"), far.spot("/"))));
    }

    @Test
    public void manyStartsAndRests() throws Exception {
        Place p = new Place("walk");
        p.file("/a/1", 1);
        for (int i = 0; i < 2000; i++) {
            Count c = walk(3, p.spot("/"));
            Check.same(1, c.files.get());
            // A walk that has just ended takes new folders at any moment, also while its last thread is leaving.
            c.over = new CountDownLatch(1);
            c.go(p.spot("/a"));
            c.end();
            Check.same(2, c.files.get());
        }
        Check.same(0, p.busy.get());
    }

    /** How many threads are best: JAVA_TOOL_OPTIONS=-Dtest.many=100000 ./test.sh WalkerTest.threads */
    @Test(seconds = 1200)
    public void threads() throws Exception {
        int many = Integer.getInteger("test.many", 4000);
        File root = Check.folder();
        fill(root, many);
        DeviceSource s = new DeviceSource("walk-device", "Disk", root, null);
        Sources.put(s);
        StringBuilder times = new StringBuilder();
        for (int round = 0; round < (many > 50_000 ? 3 : 2); round++) {
            for (int threads : new int[] {1, 2, 3, 4, 6}) {
                long began = System.nanoTime();
                Count c = walk(threads, new Spot(s, "/"));
                times.append("  ").append(threads).append(": ").append((System.nanoTime() - began) / 1_000_000).append(" ms");
                Check.same(many, c.files.get());
            }
            times.append("\n");
        }
        System.out.print(times);
        Sources.drop(s.id());
    }

    /** Files of a few sizes in a tree like one on a real device: 25 files in each folder, and folders in folders. */
    static void fill(File root, int many) throws IOException {
        byte[] some = new byte[100];
        Path folder = null;
        for (int i = 0; i < many; i++) {
            if (i % 25 == 0) {
                int n = i / 25;
                folder = new File(root, "part " + n % 10 + "/group " + n / 10 % 20 + "/folder " + n).toPath();
                Files.createDirectories(folder);
            }
            Files.write(folder.resolve("file number " + i + ".dat"), some);
        }
    }
}
