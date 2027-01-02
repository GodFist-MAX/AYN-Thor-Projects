package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Way;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

public final class IndexTest {
    /** Names that mean something if they are in the right place. */
    static final String[] ODD = {"data", "Data", "new", Place.piece(1), Place.piece(2), Place.piece(3)};
    private static final Set<Index.With> NOTHING = EnumSet.noneOf(Index.With.class), ALL = EnumSet.of(Index.With.LEFTOVERS, Index.With.WHOLES);

    private final AtomicInteger changes = new AtomicInteger();

    static void await(String what, Callable<Boolean> done) throws Exception {
        await(what, 20, done);
    }

    /** The queue takes its time with many files on Android's shared storage. */
    static void await(String what, int seconds, Callable<Boolean> done) throws Exception {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (!done.call()) {
            if (System.nanoTime() > end) throw new AssertionError("never: " + what);
            Thread.sleep(1);
        }
    }

    private Index index(Spot... places) throws Exception {
        Index x = new Index(Arrays.asList(places), NOTHING, null, changes::incrementAndGet);
        x.start();
        await("it ends", () -> !x.runs());
        return x;
    }

    /** What the index knows of a place, in the same words as {@link Place#all}. */
    static Set<String> all(Index x, String source) {
        Set<String> all = new TreeSet<>();
        for (int top : x.tops()) if (x.table.source(top).id().equals(source)) all.addAll(in(x, top));
        return all;
    }

    private static Set<String> in(Index x, int top) {
        Set<String> all = new TreeSet<>();
        synchronized (x.table) {
            if (!x.table.is(top, FileTable.GONE)) x.table.all(top, r -> {
                if (r != top) all.add(x.table.item(r).toString());
            });
        }
        return all;
    }

    private static void right(Index x, Place p) throws Exception {
        right(x, p, "/");
    }

    private static void right(Index x, Place p, String folder) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!all(x, p.id()).equals(p.all(folder))) {
            if (System.nanoTime() > end) Check.same(p.all(folder).toString(), all(x, p.id()).toString());
            Thread.sleep(5);
        }
    }

    @Test
    public void eachFileOnce() throws Exception {
        Place a = new Place("index"), b = new Place("index");
        a.fill("/", 3, 4, 3, 5);
        b.fill("/", 2, 4, 3, 5);
        a.link("/folder 1/loop", "/").file("/.1.thorfiles-part", 4);
        Index x = index(a.spot("/folder 1/folder 2"), a.spot("/folder 1"), a.spot("/folder 1"), b.spot("/"), a.spot("/folder 2"));
        Check.same(3, x.tops().size());
        Set<String> want = new TreeSet<>(a.all("/folder 1"));
        want.addAll(a.all("/folder 2"));
        Check.same(want.toString(), all(x, a.id()).toString());
        right(x, b);
        Check.same(2, a.looks.get("/"), "once for each place, because a vault can be around it");
        Check.same(1, a.looks.get("/folder 1/folder 2"));
        Check.that(changes.get() > 10, "it says that there is something new");
        x.close();
        Index parts = new Index(Collections.singletonList(a.spot("/")), ALL, null, () -> { });
        parts.start();
        await("it ends", () -> !parts.runs());
        Check.that(parts.table.is(parts.table.find(a.id(), "/.1.thorfiles-part"), FileTable.PART), "unfinished files, if somebody wants them");
        parts.close();
    }

    /** Somebody compares a folder with one that lies in it. */
    @Test
    public void onePlaceInAnother() throws Exception {
        Place p = new Place("index", Can.WATCH);
        p.fill("/", 2, 3, 2, 5);
        Index x = new Index(Arrays.asList(p.spot("/"), p.spot("/folder 1")), EnumSet.of(Index.With.TWICE), null, () -> { });
        x.start();
        twice(x, p);
        p.file("/folder 1/folder 0/new", 7);
        Events.changed(p.id(), "/folder 1/folder 0");
        twice(x, p);
        p.move("/folder 2", "/folder 1/two");
        x.moved(p.id(), "/folder 2", p.id(), "/folder 1/two");
        Events.changed(p.id(), "/folder 1");
        twice(x, p);
        p.move("/folder 1/folder 0", "/folder 1/two/zero");
        x.moved(p.id(), "/folder 1/folder 0", p.id(), "/folder 1/two/zero");
        twice(x, p);
        p.remove("/folder 1/two");
        x.gone(p.id(), "/folder 1/two");
        twice(x, p);
        Events.forget(p.id(), "/folder 1/folder 2");
        p.remove("/folder 1/folder 2");
        twice(x, p);
        x.close();
    }

    private static void twice(Index x, Place p) throws Exception {
        await("it has two places", () -> x.tops().size() == 2);
        long end = System.nanoTime() + 10_000_000_000L;
        for (int i = 0; i < 2; i++) {
            Set<String> want = p.all(i == 0 ? "/" : "/folder 1");
            while (!in(x, x.tops().get(i)).equals(want)) {
                if (System.nanoTime() > end) Check.same(want.toString(), in(x, x.tops().get(i)).toString());
                Thread.sleep(5);
            }
        }
    }

    @Test
    public void onlyWhatIsRightThere() throws Exception {
        Place p = new Place("index", Can.WATCH);
        p.fill("/", 2, 3, 2, 5);
        Index x = new Index(Collections.singletonList(p.spot("/")), EnumSet.of(Index.With.TOP, Index.With.WHOLES), null, () -> { });
        x.start();
        await("it ends", () -> !x.runs());
        String top = "[/file 0.dat 5, /file 1.dat 5, /folder 0/, /folder 1/, /folder 2/]";
        Check.same(top, all(x, p.id()).toString());
        x.watch(Collections.singletonList(x.table.find(p.id(), "/folder 1")));
        p.file("/folder 1/new", 7).file("/new", 7);
        Events.changed(p.id(), "/folder 1");
        Events.changed(p.id(), "/");
        x.again();
        await("it follows", () -> all(x, p.id()).toString().equals(top.replace("]", ", /new 7]")) && !x.runs());
        Check.same("[/]", p.looks.keySet().toString());
        x.close();
    }

    @Test
    public void followsTheNews() throws Exception {
        Place p = new Place("index");
        p.fill("/", 2, 4, 3, 5);
        Index x = index(p.spot("/"));
        p.file("/folder 1/new", 7).remove("/folder 1/file 1.dat").file("/folder 1/file 2.dat", 77, 5);
        Events.changed(p.id(), "/folder 1");
        right(x, p);
        p.fill("/folder 2/a/b", 1, 2, 2, 9);
        Events.changed(p.id(), "/folder 2/a/b");
        right(x, p);
        p.remove("/folder 3");
        Events.changed(p.id(), "/folder 3/folder 1");
        // The folder isn't there, so the one around it is read again.
        right(x, p);
        // The same with the queue, which tells of folders directly. What was read right after the start is read once more.
        Thread.sleep(2200);
        int before = p.looks.get("/folder 2/folder 3");
        x.again();
        await("somebody looks again", () -> p.looks.get("/folder 2/folder 3") > before && !x.runs());
        int looks = p.looks();
        int row = x.table.find(p.id(), "/folder 2/folder 3");
        p.move("/folder 2", "/folder 1/two");
        x.moved(p.id(), "/folder 2", p.id(), "/folder 1/two");
        right(x, p);
        Check.same("/folder 1/two/folder 3", x.table.path(row));
        Thread.sleep(50);
        Check.that(p.looks() - looks <= 1, "what is in it isn't read for that");
        p.remove("/folder 1/two");
        x.moved(p.id(), "/folder 1/two", "elsewhere", "/two");
        right(x, p);
        p.remove("/folder 0");
        x.gone(p.id(), "/folder 0");
        right(x, p);
        x.moved(p.id(), "/no/such", p.id(), "/folder 1/x");
        x.gone(p.id(), "/no/such");
        Events.changed("elsewhere", "/");
        Thread.sleep(100);
        right(x, p);
        x.close();
    }

    @Test
    public void watchesWhatTheUserSees() throws Exception {
        Place p = new Place("index", Can.WATCH);
        p.fill("/", 2, 4, 3, 5);
        Index x = index(p.spot("/"));
        // Something has happened since the walk, and nobody has told.
        p.file("/folder 1/new", 7);
        int f = x.table.find(p.id(), "/folder 1");
        x.watch(Collections.singletonList(f));
        right(x, p);
        for (int i = 0; i < 5; i++) {
            p.file("/folder 1/more " + i, i).remove("/folder 1/" + (i == 0 ? "new" : "more " + (i - 1)));
            right(x, p);
        }
        int looks = p.looks.get("/folder 1");
        for (int i = 0; i < 1000; i++) p.file("/folder 1/many " + i, i);
        right(x, p);
        Check.that(p.looks.get("/folder 1") - looks < 5, "a thousand changes aren't a thousand looks: " + (p.looks.get("/folder 1") - looks));
        p.move("/folder 1", "/folder 2/moved");
        x.moved(p.id(), "/folder 1", p.id(), "/folder 2/moved");
        right(x, p);
        x.watch(Collections.singletonList(x.table.find(p.id(), "/folder 2/moved")));
        await("the new place is watched", () -> p.watched().contains("/folder 2/moved"));
        x.close();
        await("nothing is watched", () -> p.watched().isEmpty() && p.busy.get() == 0);
    }

    /** Files come, go and move while it walks and after it. In the end it knows exactly what is there. */
    @Test(seconds = 300)
    public void anything() throws Exception {
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 25); seed++) {
            Random random = new Random(seed);
            Place p = new Place("index");
            p.fill("/", 3, 4, 2, 100);
            p.delay = random.nextInt(2);
            Index x = new Index(Collections.singletonList(p.spot("/")), NOTHING, null, () -> { });
            x.start();
            for (int step = 0; step < 120; step++) {
                List<String> folders = p.folders("/");
                String a = folders.get(random.nextInt(folders.size())), b = folders.get(random.nextInt(folders.size()));
                String name = random.nextInt(3) > 0 ? "n" + random.nextInt(50) : ODD[random.nextInt(ODD.length)], to = FilePath.join(b, name);
                FileItem there = p.stat(to, Stop.NEVER);
                switch (random.nextInt(7)) {
                    case 0:
                    case 1:
                        p.file(FilePath.join(a, name.startsWith("n") ? name + ".txt" : name), random.nextInt(1000));
                        Events.changed(p.id(), a);
                        break;
                    case 6:
                        // In the top folder, it would hide all others.
                        if (a.equals("/")) break;
                        // Somebody may still be writing it.
                        if (random.nextInt(4) == 0) p.file(FilePath.join(a, "vault.key"), random.nextInt(Place.KEY));
                        else p.key(a, random.nextBoolean() ? "vault.key" : "Vault (1).KEY");
                        Events.changed(p.id(), a);
                        break;
                    case 2:
                        if (folders.size() < 120 && (there == null || there.folder)) p.fill(to, 1, 3, 2, 50);
                        Events.changed(p.id(), b);
                        break;
                    case 3:
                        if (a.equals("/") || folders.size() < 50) break;
                        p.remove(a);
                        if (random.nextBoolean()) x.gone(p.id(), a);
                        Events.changed(p.id(), FilePath.parent(a));
                        break;
                    case 4:
                        if (a.equals("/") || FilePath.isIn(a, b) || there != null) break;
                        p.move(a, to);
                        if (random.nextBoolean()) x.moved(p.id(), a, p.id(), to);
                        Events.changed(p.id(), FilePath.parent(a));
                        Events.changed(p.id(), b);
                        break;
                    default:
                        Thread.sleep(random.nextInt(10));
                }
            }
            try {
                right(x, p);
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed, e);
            }
            x.close();
            await("all is given back", () -> p.busy.get() == 0);
        }
    }

    /** Waits for a second to begin, and gives back that time. */
    static long freshSecond() throws Exception {
        while (System.currentTimeMillis() % 1000 > 100) Thread.sleep(5);
        return System.currentTimeMillis() / 1000 * 1000;
    }

    /**
     * In the same second, one file comes before somebody looks into the folder and one after that. The time of the folder is
     * the same for both, and the news only name the folder around it.
     */
    @Test
    public void twoFilesInOneSecond() throws Exception {
        long hour = 3_600_000;
        for (long[] clock : new long[][]{{1, 0}, {1000, 0}, {2000, 0}, {1000, -hour}, {1000, hour}, {2000, -400 * 24 * hour}, {1, -hour}, {60_000, -hour}}) {
            String what = "steps of " + clock[0] + " ms, wrong by " + clock[1] / 1000 + " s";
            Place p = new Place("index");
            p.step = clock[0];
            p.wrong = clock[1];
            p.file("/a/b/c/1", 1);
            // Some have a time that is still to come.
            for (int i = 0; i < 20; i++) p.folder("/old " + i).dated("/old " + i, System.currentTimeMillis() + i * hour);
            Index x = index(p.spot("/"));
            await("it ends", () -> !x.runs());
            if (p.step == 60_000) Thread.sleep(2500);
            // So that the step doesn't end in between.
            while (p.step - (System.currentTimeMillis() + p.wrong) % p.step < Math.min(p.step - 100, 1500)) Thread.sleep(5);
            for (int i = 2; i < 5; i++) {
                int looks = p.looks.get("/a/b");
                p.file("/a/b/" + i, i);
                Events.changed(p.id(), "/a");
                await(what + ": somebody looks for file " + i, () -> p.looks.get("/a/b") > looks);
            }
            right(x, p);
            x.close();
        }
    }

    /** Once the time of a folder is over, the same one says that nobody has to look into it. */
    @Test
    public void noLookForNothing() throws Exception {
        Place p = new Place("index");
        p.step = 1000;
        p.fill("/", 3, 4, 2, 100);
        p.folder("/new");
        Index x = index(p.spot("/"));
        await("it ends", () -> !x.runs());
        Thread.sleep(2200);
        for (int i = 0; i < 4; i++) {
            int looks = p.looks();
            Events.changed(p.id(), "/");
            await("somebody looks", () -> p.looks() > looks && !x.runs());
            Thread.sleep(100);
            // The first time, all that were read right after the start count as unread.
            if (i > 0) Check.same(1, p.looks() - looks);
        }
        right(x, p);
        x.close();
    }

    /** The one that began first is slow, and by the time it is done, something else is in the folder. */
    @Test
    public void nobodyReadsAFolderTwiceAtOnce() throws Exception {
        Place p = new Place("index");
        p.file("/a/1", 1);
        Index x = index(p.spot("/"));
        await("it ends", () -> !x.runs());
        p.hangs.add("/a");
        for (int i = 2; i < 5; i++) {
            p.file("/a/" + i, i);
            Events.changed(p.id(), "/a");
            Thread.sleep(400);
        }
        Check.same(2, p.looks.get("/a"));
        p.hangs.clear();
        right(x, p);
        x.close();
    }

    /** Nothing of what is in such a folder is kept, wherever it goes and whatever comes into it. */
    @Test
    public void aVaultIsOneThing() throws Exception {
        Place p = new Place("index");
        p.file("/a/Safe/vault.key", Place.KEY).file("/a/Safe/d/e/1", 100).file("/a/b/2", 20).file("/c/3", 3);
        Index x = new Index(Collections.singletonList(p.spot("/")), ALL, null, () -> { });
        x.start();
        await("it ends", () -> !x.runs());
        right(x, p);
        Check.same("268 in 2", whole(x, p, "/a/Safe"));
        p.move("/a", "/c/a");
        x.moved(p.id(), "/a", p.id(), "/c/a");
        await("it is at the new place", () -> x.table.find(p.id(), "/c/a/Safe") != FileTable.NONE);
        Check.same("268 in 2", whole(x, p, "/c/a/Safe"));
        await("somebody looks once more", () -> p.looks.containsKey("/c/a") && !x.runs());
        p.hangs.add("/Safe 2/d");
        p.move("/c/a/Safe", "/Safe 2");
        x.moved(p.id(), "/c/a/Safe", p.id(), "/Safe 2");
        await("somebody counts again", () -> p.looks.containsKey("/Safe 2/d"));
        Check.same("268 in 2", whole(x, p, "/Safe 2"));
        p.hangs.clear();

        // Something comes into it, and something else gets out.
        await("it ends", () -> !x.runs());
        p.move("/c/a/b", "/Safe 2/b");
        x.moved(p.id(), "/c/a/b", p.id(), "/Safe 2/b");
        await("it is gone", () -> x.table.find(p.id(), "/c/a/b") == FileTable.NONE);
        right(x, p);
        Check.that(!p.looks.containsKey("/Safe 2/b"), "nobody looks into it");
        Events.changed(p.id(), "/Safe 2");
        await("it is larger", () -> whole(x, p, "/Safe 2").equals("288 in 3"));
        p.move("/Safe 2/d", "/d");
        x.moved(p.id(), "/Safe 2/d", p.id(), "/d");
        Events.changed(p.id(), "/Safe 2");
        Events.changed(p.id(), "/");
        right(x, p);
        await("it is smaller", () -> whole(x, p, "/Safe 2").equals("188 in 2"));
        x.close();
        await("all is given back", () -> p.busy.get() == 0);
    }

    /** A key that somebody is still writing has its name before it has its size. */
    @Test
    public void aKeyThatGrows() throws Exception {
        Place p = new Place("index", Can.WATCH);
        p.file("/Safe/d/1", 100);
        Index x = index(p.spot("/"));
        for (int size : new int[]{0, 100, Place.KEY, 100, Place.KEY}) {
            p.file("/Safe/vault.key", size);
            Events.changed(p.id(), "/Safe");
            right(x, p);
        }
        Check.same(FileTable.NONE, x.table.find(p.id(), "/Safe/d/1"));
        x.close();
    }

    /** Whoever copies a vault may bring its pieces first and its keys last. */
    @Test
    public void aVaultThatComes() throws Exception {
        Place p = new Place("index");
        p.file("/Safe/x", 5);
        Index x = new Index(Collections.singletonList(p.spot("/")), ALL, null, () -> { });
        x.start();
        await("it ends", () -> !x.runs());
        p.file("/Safe/new/" + Place.piece(1), 50).file("/Safe/data/" + Place.piece(2) + "/1", 100).file("/Safe/data/" + Place.piece(3) + "/a/2", 200);
        Events.changed(p.id(), "/Safe");
        right(x, p);
        await("the pieces", () -> whole(x, p, "/Safe/new").equals("50 in 1") && whole(x, p, "/Safe/data").equals("300 in 2"));
        Check.that(x.table.find(p.id(), "/Safe/x") != FileTable.NONE, "the rest is like anywhere else");

        // The name of the folder is a part of it.
        for (String[] names : new String[][]{{"data", "other"}, {"other", "DATA"}}) {
            p.move("/Safe/" + names[0], "/Safe/" + names[1]);
            x.moved(p.id(), "/Safe/" + names[0], p.id(), "/Safe/" + names[1]);
            right(x, p);
        }
        await("it is one thing again", () -> whole(x, p, "/Safe/DATA").equals("300 in 2"));

        p.key("/Safe", "vault-abcdefgh.key");
        Events.changed(p.id(), "/Safe");
        right(x, p);
        await("all of it", () -> whole(x, p, "/Safe").equals("523 in 5"));
        Check.same(FileTable.NONE, x.table.find(p.id(), "/Safe/DATA"));
        x.close();
    }

    private static String whole(Index x, Place p, String folder) {
        int row = x.table.find(p.id(), folder);
        return x.wholes.bytes(row) + " in " + x.wholes.files(row);
    }

    @Test
    public void whatCantBeRead() throws Exception {
        Place p = new Place("index"), gone = new Place("index");
        p.fill("/", 2, 3, 3, 5);
        gone.fill("/", 2, 3, 3, 5);
        gone.closed = SourceException.Kind.OFFLINE;
        p.denied.add("/folder 1");
        Index x = index(p.spot("/"), gone.spot("/"), p.spot("/nowhere"));
        right(x, p);
        Check.that(x.table.is(x.table.find(p.id(), "/folder 1"), FileTable.CLOSED), "it says so");
        Check.same("[" + gone.id() + "]", x.lost().keySet().toString());
        p.denied.clear();
        Events.changed(p.id(), "/folder 1");
        right(x, p);
        p.denied.add("/folder 2");
        Events.changed(p.id(), "/folder 2");
        right(x, p);
        gone.closed = null;
        p.denied.clear();
        x.again();
        right(x, p);
        right(x, gone);
        Check.same(0, x.lost().size());
        x.close();
    }

    @Test
    public void lockedForgottenAndTakenOut() throws Exception {
        Place vault = new Place("index", Can.PRIVATE), zip = new Place("indexzip"), deep = new Place("indexzip"), card = new Place("index");
        for (Place p : Arrays.asList(vault, zip, deep, card)) p.fill("/", 2, 3, 3, 5);
        zip.inside = vault.spot("/folder 1/a.zip");
        deep.inside = zip.spot("/folder 2/b.zip");
        Index x = index(vault.spot("/"), zip.spot("/"), deep.spot("/"), card.spot("/"));
        Events.forget(vault.id(), "/folder 2/file 1.dat");
        vault.remove("/folder 2/file 1.dat");
        right(x, vault);
        Events.forget(vault.id(), "/folder 1");
        await("what was in there is gone", () -> all(x, zip.id()).isEmpty() && all(x, deep.id()).isEmpty());
        vault.remove("/folder 1");
        right(x, vault);
        Events.locked(vault.id());
        await("all is gone", () -> all(x, vault.id()).isEmpty());
        right(x, card);
        card.hangs.add("/folder 1");
        Events.changed(card.id(), "/folder 1");
        int looks = card.looks.get("/folder 1");
        await("it is read", () -> card.looks.get("/folder 1") > looks);
        x.leave(card.id());
        await("nothing works with it", () -> card.busy.get() == 0 && card.atOnce.get() == 0);
        await("nothing is left of it", () -> all(x, card.id()).isEmpty() && !x.runs());
        x.close();
        await("the archives are closed", () -> zip.shut && deep.shut);
    }

    /** With a real queue and real files. */
    @Test
    public void withTheQueue() throws Exception {
        File root = Check.folder();
        DeviceSource s = new DeviceSource("index-device", "Disk", root, null);
        Sources.put(s);
        WalkerTest.fill(root, 500);
        Ops ops = new Ops(null);
        // The app does the same: what the queue says goes to everybody.
        ops.listen(new Ops.Listener() {
            @Override
            public void changed(String source, String folder) {
                Events.changed(source, folder);
            }
        });
        Index x = new Index(Collections.singletonList(new Spot(s, "/")), ALL, ops, changes::incrementAndGet);
        x.start();
        await("it ends", () -> !x.runs());
        Check.same(500, count(x));
        int row = x.table.find(s.id(), "/part 1/group 0/folder 1/file number 30.dat");
        end(ops.move(s.id(), Collections.singletonList("/part 1/group 0"), s.id(), "/"));
        await("the same row is at the new place", () -> x.table.path(row).equals("/group 0/folder 1/file number 30.dat"));
        end(ops.copy(s.id(), Collections.singletonList("/part 2"), s.id(), "/part 3"));
        end(ops.trash(s.id(), Collections.singletonList("/part 4")));
        end(ops.transfer(Job.Kind.COPY, Collections.singletonList(Way.of(s.id(), "/part 5/group 0/folder 5/file number 125.dat").to(s.id(), "/one.dat"))));
        await("it knows what is there", () -> all(x, s.id()).equals(real(s, root)));
        // What is in the trash is there as well, but it is marked.
        int[] trash = {0};
        for (int r = 0; r < x.table.rows(); r++) if (!x.table.is(r, FileTable.GONE) && x.table.is(r, FileTable.TRASH) && x.table.name(r).endsWith(".dat")) trash[0]++;
        Check.same(50, trash[0]);
        x.close();
        Sources.drop(s.id());
    }

    private static int count(Index x) {
        int n = 0;
        for (int r = 0; r < x.table.rows(); r++) if (!x.table.is(r, FileTable.GONE | FileTable.FOLDER)) n++;
        return n;
    }

    private static void end(Job j) throws Exception {
        await("the job ends", () -> j.state().ended());
    }

    private static Set<String> real(DeviceSource s, File root) throws Exception {
        Set<String> all = new TreeSet<>();
        List<String> left = new ArrayList<>(Collections.singletonList("/"));
        while (!left.isEmpty()) {
            Collection<String> in = new ArrayList<>();
            s.list(left.remove(0), i -> {
                if (FileSink.isPart(i.name)) return;
                all.add(i.toString());
                if (i.folder) in.add(i.path);
            }, Stop.NEVER);
            left.addAll(in);
        }
        return all;
    }

    @Test
    public void stopsAtOnce() throws Exception {
        Place p = new Place("index");
        p.fill("/", 3, 15, 2, 1);
        p.hangs.addAll(Arrays.asList("/folder 1", "/folder 2"));
        Index x = new Index(Collections.singletonList(p.spot("/")), NOTHING, null, () -> { });
        x.start();
        await("it hangs", () -> p.looks.containsKey("/folder 1") && p.looks.containsKey("/folder 2"));
        long began = System.nanoTime();
        x.close();
        await("it ends", () -> p.atOnce.get() == 0 && p.busy.get() == 0);
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.that(ms < 100, "it took " + ms + " ms");
        x.close();
        x.again();
        Events.changed(p.id(), "/");
    }
}
