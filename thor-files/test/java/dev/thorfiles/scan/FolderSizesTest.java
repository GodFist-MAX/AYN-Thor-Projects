package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;

import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class FolderSizesTest {
    private final FolderSizes.Pace pace = new FolderSizes.Pace();
    private FolderSizes sizes;

    {
        pace.tell = 20;
        pace.settle = 20;
        pace.linger = 60;
        pace.rewatch = 40;
    }

    /** Hears the news, as a pane does. */
    private static final class Ear implements Consumer<Collection<String>> {
        final List<Long> times = new ArrayList<>();
        final Set<String> paths = new TreeSet<>();

        @Override
        public synchronized void accept(Collection<String> p) {
            times.add(System.nanoTime() / 1_000_000);
            paths.addAll(p);
        }

        synchronized int calls() {
            return times.size();
        }
    }

    private FolderSizes sizes() {
        if (sizes == null) sizes = new FolderSizes(pace);
        return sizes;
    }

    private void await(String what, Callable<Boolean> done) throws Exception {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!done.call()) {
            if (System.nanoTime() > end) {
                StringBuilder left = new StringBuilder("never: " + what);
                if (sizes != null) for (SizeTree t : sizes.trees()) left.append("\n  ").append(t.source().id()).append(": ").append(t.left());
                throw new AssertionError(left.toString());
            }
            Thread.sleep(1);
        }
    }

    private boolean idle(FileSource s) {
        return sizes().tree(s.id()).left() == null;
    }

    private static String text(Sizes.Size s) {
        return s == null ? "null" : s.bytes + " in " + s.files + (s.counting ? "..." : "");
    }

    private String get(FileSource s, String path) {
        return text(sizes().get(s, path));
    }

    /** Waits until nothing is left to do, and then compares every folder in there with what really is in it. */
    private void right(Place p, String folder) throws Exception {
        List<String> wrong = new ArrayList<>();
        try {
            await("idle", () -> {
                if (!idle(p)) return false;
                wrong.clear();
                for (String f : p.folders(folder)) {
                    boolean hidden = false;
                    for (String d : p.denied) hidden |= !f.equals(d) && FilePath.isIn(d, f);
                    if (hidden) continue;
                    long[] sum = p.sum(f);
                    String should = p.denied.contains(f) ? "null" : sum[0] + " in " + sum[1];
                    if (!get(p, f).equals(should)) wrong.add(f + " is " + get(p, f) + " and should be " + should);
                }
                return wrong.isEmpty();
            });
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + " " + wrong, e);
        }
        Check.same(null, sizes().tree(p.id()).check());
    }

    @Test
    public void growsAndEndsRight() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 3, 8, 5, 1000);
        p.file("/folder 0/big.bin", 5_000_000_000L).link("/folder 0/link", "/").file("/folder 1/.12.thorfiles-part", 77).folder("/empty");
        p.delay = 2;
        Ear ear = new Ear();
        Closeable c = sizes().show(p, "/", ear);
        Map<String, Long> last = new HashMap<>();
        boolean all = false;
        while (!idle(p)) {
            int known = 0, counting = 0;
            for (int i = 0; i < 8; i++) {
                Sizes.Size s = sizes().get(p, "/folder " + i);
                if (s == null) continue;
                known++;
                if (s.counting) counting++;
                Check.that(s.bytes >= last.getOrDefault("/folder " + i, 0L), "a number never gets smaller while it is counted");
                last.put("/folder " + i, s.bytes);
            }
            all |= known == 8 && counting == 8;
            Thread.sleep(1);
        }
        Check.that(all, "each folder has a number before the first one is complete");
        right(p, "/");
        Check.same("0 in 0", get(p, "/empty"));
        for (String f : p.folders("/")) Check.same(1, p.looks.get(f), f);
        Check.that(ear.paths.contains("/folder 3") && ear.paths.contains("/") && !ear.paths.contains("/folder 3/folder 1"), "it says what shows: " + ear.paths);
        for (int i = 1; i < ear.times.size(); i++) Check.that(ear.times.get(i) - ear.times.get(i - 1) >= pace.tell / 2, "not too often: " + ear.times);
        c.close();
        await("the source is given back", () -> p.busy.get() == 0);
    }

    /** A vault is one thing for others, but it takes up room like any folder. */
    @Test
    public void whatVaultsTakeUp() throws Exception {
        Place p = new Place("sizes");
        p.file("/Safe/vault.key", Place.KEY).file("/Safe/data/" + Place.piece(1) + "/ab/1", 1000).file("/Half/data/" + Place.piece(1) + "/1", 500).file("/Half/new/" + Place.piece(2), 20);
        sizes().show(p, "/", x -> { });
        sizes().show(p, "/Half", x -> { });
        await("all of it", () -> idle(p));
        Check.same("1168 in 2, 520 in 2, 500 in 1, 20 in 1", get(p, "/Safe") + ", " + get(p, "/Half") + ", " + get(p, "/Half/data") + ", " + get(p, "/Half/new"));
    }

    @Test
    public void theNextFolderIsKnownAlready() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 3, 5, 3, 10);
        Closeable c = sizes().show(p, "/", x -> { });
        right(p, "/");
        int looks = p.looks();
        c.close();
        Ear ear = new Ear();
        sizes().show(p, "/folder 2/folder 1", ear);
        Check.same("180 in 18", get(p, "/folder 2/folder 1"));
        await("who comes later hears what is known", () -> ear.paths.contains("/folder 2/folder 1/folder 0"));
        Thread.sleep(100);
        Check.same(looks, p.looks(), "nothing is read again");
    }

    @Test
    public void fromAnywhereInTheTree() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 4, 4, 2, 10);
        sizes().show(p, "/folder 2/folder 1", x -> { });
        right(p, "/folder 2/folder 1");
        Check.same(1 + 4 + 16, p.looks(), "only what shows is read");
        Check.same("null", get(p, "/folder 1"));
        Check.that(sizes().get(p, "/folder 2").counting, "what is above isn't complete");
        sizes().show(p, "/", x -> { });
        right(p, "/");
        Check.same(1 + 4 + 16 + 64 + 256, p.looks(), "nothing is read twice");
    }

    @Test
    public void twoPanesCountOnce() throws Exception {
        Place p = new Place("sizes"), other = new Place("sizes");
        p.fill("/", 3, 6, 2, 10);
        other.fill("/", 2, 6, 2, 10);
        p.delay = other.delay = 1;
        Ear a = new Ear(), b = new Ear(), c = new Ear();
        Closeable first = sizes().show(p, "/", a);
        sizes().show(p, "/folder 1", b);
        sizes().show(p, "/", c);
        sizes().show(other, "/", x -> { });
        await("some", () -> p.looks() > 20 && other.looks() > 20);
        first.close();
        right(p, "/");
        right(other, "/");
        Check.same(1 + 6 + 36 + 216, p.looks());
        Check.that(b.paths.contains("/folder 1/folder 2") && !b.paths.contains("/folder 2"), b.paths.toString());
        Check.that(c.paths.contains("/folder 2"), c.paths.toString());
    }

    @Test
    public void whatShowsComesFirst() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 2, 300, 1, 10);
        for (int i = 0; i < 300; i++) for (int j = 20; j < 300; j++) p.remove("/folder " + i + "/folder " + j);
        p.delay = 1;
        sizes().show(p, "/", x -> { });
        await("its folders", () -> sizes().get(p, "/folder 150") != null || sizes().tree(p.id()).get("/folder 7") != null);
        List<String> rows = Arrays.asList("/folder 222", "/folder 77", "/folder 123", "/folder 9");
        await("the rows", () -> {
            boolean done = true;
            for (String r : rows) {
                Sizes.Size s = sizes().get(p, r);
                done &= s != null && !s.counting;
            }
            return done;
        });
        Check.that(p.looks() < 1500, "the rows that show were done after " + p.looks() + " of 6301 folders");
    }

    @Test
    public void newsFromTheFolders() throws Exception {
        Place p = new Place("sizes", Can.WATCH);
        p.fill("/", 2, 4, 3, 100);
        sizes().show(p, "/", x -> { });
        right(p, "/");
        p.file("/folder 1/folder 2/new.txt", 5000);
        right(p, "/");
        p.remove("/folder 1/folder 3").file("/folder 2/file 1.dat", 1).fill("/folder 3/more", 2, 3, 2, 7);
        p.tell("/folder 3");
        right(p, "/");
        await("they are watched as well", () -> p.watched().contains("/folder 3/more/folder 1/folder 1"));
        p.file("/folder 3/more/folder 1/folder 1/x", 123_456);
        right(p, "/");
    }

    @Test
    public void newsFromElsewhere() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 2, 4, 3, 100);
        Closeable c = sizes().show(p, "/", x -> { });
        right(p, "/");
        p.file("/folder 1/new.txt", 5000);
        Events.changed(p.id(), "/folder 1");
        right(p, "/");
        // A folder that nobody knows yet: its parent is read.
        p.file("/folder 2/a/b/c/new.txt", 5000);
        Events.changed(p.id(), "/folder 2/a/b/c");
        right(p, "/");
        Events.changed(p.id(), "/no/such/folder");
        Events.changed("somewhere else", "/");
        // While nobody looks, news are kept for later.
        c.close();
        await("all is given back", () -> p.busy.get() == 0);
        Thread.sleep(150);
        int looks = p.looks();
        p.file("/folder 3/new.txt", 8000);
        Events.changed(p.id(), "/folder 3");
        Thread.sleep(150);
        Check.same(looks, p.looks());
        sizes().show(p, "/folder 3", x -> { });
        right(p, "/folder 3");
    }

    /** A folder that changes all the time isn't read all the time, and what comes last is still seen. */
    @Test
    public void manyChangesAtOnce() throws Exception {
        pace.settle = 50;
        Place p = new Place("sizes", Can.WATCH);
        p.fill("/", 1, 3, 1, 1);
        sizes().show(p, "/", x -> { });
        right(p, "/");
        long began = System.nanoTime();
        int before = p.looks.get("/folder 1");
        for (int i = 0; i < 20_000; i++) p.file("/folder 1/new " + i, 10);
        long ms = (System.nanoTime() - began) / 1_000_000;
        right(p, "/");
        int looks = p.looks.get("/folder 1") - before;
        Check.that(looks <= ms / 50 + 3, looks + " looks in " + ms + " ms");
    }

    @Test
    public void movedFoldersKeepTheirNumbers() throws Exception {
        Place p = new Place("sizes", Can.WATCH);
        p.fill("/", 3, 4, 3, 100);
        sizes().show(p, "/", x -> { });
        right(p, "/");
        int looks = p.looks.get("/folder 1/folder 2/folder 3");
        sizes().moved(p.id(), "/folder 1/folder 2", p.id(), "/folder 3/other name");
        p.move("/folder 1/folder 2", "/folder 3/other name");
        await("the number is there at once", () -> get(p, "/folder 3/other name").equals("1500 in 15"));
        right(p, "/");
        Check.same(looks, p.looks.get("/folder 1/folder 2/folder 3"));
        // Once more after its new watch has begun. Here the news come before the folder, so it can also have looked too early.
        int again = p.looks.getOrDefault("/folder 3/other name/folder 3", 0);
        Check.that(again <= 2, "it isn't counted again: " + again);
        await("watched at the new place", () -> p.watched().contains("/folder 3/other name/folder 3") && !p.watched().contains("/folder 1/folder 2"));
        p.file("/folder 3/other name/folder 3/x", 99);
        right(p, "/");

        // Over a folder that is there, up to the top, into itself, and out of the source.
        p.move("/folder 3/other name", "/folder 0");
        sizes().moved(p.id(), "/folder 3/other name", p.id(), "/folder 0");
        right(p, "/");
        sizes().moved(p.id(), "/folder 0", p.id(), "/folder 0/folder 1/folder 0");
        Events.changed(p.id(), "/");
        right(p, "/");
        p.remove("/folder 0");
        sizes().moved(p.id(), "/folder 0", "elsewhere", "/x");
        right(p, "/");
        p.remove("/folder 2");
        sizes().gone(p.id(), "/folder 2");
        await("gone", () -> get(p, "/folder 2").equals("null"));
        right(p, "/");
    }

    /** The folder that shows goes away and comes back. */
    @Test
    public void theShownFolderGoesAway() throws Exception {
        Place p = new Place("sizes", Can.WATCH);
        p.fill("/", 3, 3, 3, 100);
        Ear ear = new Ear();
        sizes().show(p, "/folder 1/folder 1", ear);
        right(p, "/folder 1/folder 1");
        p.move("/folder 1", "/gone");
        sizes().moved(p.id(), "/folder 1", p.id(), "/gone");
        await("nothing is there any more", () -> get(p, "/folder 1/folder 1").equals("null") && idle(p));
        Check.same(null, sizes().tree(p.id()).check());
        p.fill("/folder 1", 2, 3, 2, 50);
        Events.changed(p.id(), "/folder 1");
        sizes().show(p, "/", x -> { });
        right(p, "/");
        ear.paths.clear();
        p.file("/folder 1/folder 1/folder 2/x", 5);
        right(p, "/");
        Check.that(ear.paths.contains("/folder 1/folder 1/folder 2"), "whoever looked at it hears of the new one");
    }

    @Test
    public void whatCantBeRead() throws Exception {
        Place p = new Place("sizes", Can.WATCH);
        p.fill("/", 2, 4, 3, 100);
        p.denied.add("/folder 2");
        sizes().show(p, "/", x -> { });
        right(p, "/");
        Check.same("null", get(p, "/folder 2"));
        Check.same("4800 in 48", get(p, "/"));
        p.denied.remove("/folder 2");
        p.denied.add("/folder 3");
        p.tell("/folder 2");
        p.tell("/folder 3");
        right(p, "/");
        Check.same("null", get(p, "/folder 3"));
        sizes().show(p, "/nowhere/at/all", x -> { });
        await("nothing there", () -> idle(p));
        Check.same("null", get(p, "/nowhere/at/all"));
        Check.same(null, sizes().tree(p.id()).check());
    }

    @Test
    public void goesAwayInTheMiddle() throws Exception {
        Place p = new Place("sizes");
        p.fill("/", 3, 10, 3, 100);
        p.delay = 1;
        sizes().show(p, "/", x -> { });
        await("some", () -> p.looks() > 100);
        p.closed = SourceException.Kind.OFFLINE;
        Thread.sleep(50);
        int looks = p.looks();
        Thread.sleep(200);
        Check.that(p.looks() - looks <= 3, "it isn't asked all the time");
        Sizes.Size known = sizes().get(p, "/folder 1");
        Check.that(known != null && known.counting && known.bytes > 0, "what is known stays: " + text(known));
        await("nothing waits for it", () -> p.busy.get() == 0);
        p.closed = null;
        right(p, "/");
    }

    /** Whatever is going on at that moment, a source that is locked is given back. */
    @Test
    public void lockedAtAnyMoment() throws Exception {
        Random random = new Random(3);
        for (int i = 0; i < 1500; i++) {
            Place p = new Place("sizes", Can.PRIVATE, Can.WATCH);
            p.fill("/", 1, 2, 2, 100);
            sizes().show(p, "/", x -> { });
            for (long until = System.nanoTime() + random.nextInt(400_000); System.nanoTime() < until; ) Thread.onSpinWait();
            Events.locked(p.id());
            await("it is given back, round " + i, () -> p.busy.get() == 0 && p.watched().isEmpty());
        }
    }

    @Test
    public void lockedAndForgotten() throws Exception {
        Place vault = new Place("sizes", Can.PRIVATE, Can.WATCH), zip = new Place("sizeszip"), deep = new Place("sizeszip"), other = new Place("sizeszip");
        vault.fill("/", 2, 10, 3, 100);
        zip.fill("/", 2, 4, 3, 100);
        deep.fill("/", 1, 4, 3, 100);
        other.fill("/", 1, 4, 3, 100);
        zip.inside = vault.spot("/folder 1/a.zip");
        deep.inside = zip.spot("/folder 2/b.zip");
        vault.delay = 1;
        List<Closeable> all = new ArrayList<>();
        for (Place p : Arrays.asList(vault, zip, deep, other)) all.add(sizes().show(p, "/", x -> { }));
        for (Place p : Arrays.asList(zip, deep, other)) right(p, "/");
        Events.forget(vault.id(), "/folder 2");
        Check.same("1500 in 15", get(zip, "/folder 1"));
        Events.forget(vault.id(), "/folder 1");
        Check.same("null", get(zip, "/folder 1"));
        Check.same("null", get(deep, "/folder 1"));
        Check.same("300 in 3", get(other, "/folder 1"));
        await("the archives are given back", () -> zip.shut && deep.shut && !other.shut);

        Events.locked(vault.id());
        Check.same("null", get(vault, "/folder 3"));
        await("nothing works with it", () -> vault.busy.get() == 0 && vault.watched().isEmpty());
        int looks = vault.looks();
        Thread.sleep(50);
        Check.same(looks, vault.looks());
        for (Closeable c : all) c.close();
        // And once more, after it was unlocked.
        vault.remove("/folder 1").remove("/folder 2");
        sizes().show(vault, "/", x -> { });
        right(vault, "/");
    }

    @Test
    public void nothingIsReadUnasked() throws Exception {
        Place p = new Place("sizes", Can.FAR);
        p.fill("/", 3, 4, 3, 100);
        p.delay = 1;
        sizes().show(p, "/", x -> { }).close();
        Closeable pane = sizes().show(p, "/", x -> { });
        for (int i = 0; i < 4; i++) Check.same("null", get(p, "/folder " + i));
        Thread.sleep(100);
        Check.same(0, p.looks());
        Ear ear = new Ear();
        Closeable c = sizes().count(p, Arrays.asList("/folder 1", "/folder 2/folder 2"), ear);
        for (int i = 0; i < 4; i++) sizes().get(p, "/folder " + i);
        right(p, "/folder 1");
        right(p, "/folder 2/folder 2");
        Check.same(1 + 4 + 16 + 1 + 4, p.looks(), "only what was asked for");
        Check.same(Walker.FAR, p.most.get());
        Check.that(ear.paths.contains("/folder 1") && ear.paths.contains("/folder 2/folder 2"), ear.paths.toString());
        c.close();
        await("the numbers go with the one who wanted them", () -> get(p, "/folder 1").equals("null"));
        Check.same(0, sizes().folders());
        pane.close();
        sizes().count(p, Collections.singletonList("/folder 1"), ear);
        right(p, "/folder 1");
    }

    @Test
    public void stopsQuickly() throws Exception {
        Place p = new Place("sizes"), zip = new Place("sizeszip");
        p.fill("/", 3, 15, 2, 1);
        p.hangs.addAll(Arrays.asList("/folder 1", "/folder 2", "/folder 3"));
        zip.fill("/", 3, 15, 2, 1);
        zip.inside = p.spot("/a.zip");
        zip.delay = 1;
        Closeable c = sizes().show(p, "/", x -> { }), d = sizes().show(zip, "/", x -> { });
        await("all threads hang", () -> p.looks.containsKey("/folder 1") && p.looks.containsKey("/folder 2") && p.looks.containsKey("/folder 3") && zip.looks() > 50);
        long began = System.nanoTime();
        c.close();
        d.close();
        await("nothing is read", () -> p.atOnce.get() == 0 && zip.atOnce.get() == 0);
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.that(ms < 50, "it took " + ms + " ms");
        int looks = zip.looks();
        await("the archive is closed", () -> zip.shut);
        Check.same(looks, zip.looks());
        // And it goes on where it was.
        p.hangs.clear();
        sizes().show(p, "/", x -> { });
        right(p, "/");
    }

    @Test
    public void looksAgain() throws Exception {
        pace.again = 120;
        Place p = new Place("sizes");
        p.fill("/", 3, 4, 3, 100);
        sizes().show(p, "/", x -> { });
        right(p, "/");
        p.file("/folder 1/folder 1/folder 1/new", 5).remove("/folder 2/folder 3");
        right(p, "/");
        int looks = p.looks();
        Thread.sleep(600);
        int rounds = (p.looks() - looks) / 80;
        Check.that(rounds >= 2 && rounds <= 6, "it looks again, but not all the time: " + rounds);
        sizes().rest(true);
        Thread.sleep(50);
        looks = p.looks();
        p.file("/folder 1/folder 1/folder 1/more", 5);
        Thread.sleep(300);
        Check.same(looks, p.looks(), "nothing happens while the app doesn't show");
        sizes().rest(false);
        right(p, "/");
    }

    @Test
    public void aFolderWithManyFilesGrows() throws Exception {
        Place p = new Place("sizes");
        p.fill("/big", 0, 0, 30_000, 10);
        p.restAfter = 300;
        sizes().show(p, "/", x -> { });
        List<Long> seen = new ArrayList<>();
        await("it ends", () -> {
            Sizes.Size s = sizes().get(p, "/big");
            if (s != null && (seen.isEmpty() || seen.get(seen.size() - 1) != s.bytes)) seen.add(s.bytes);
            return s != null && !s.counting;
        });
        Check.that(seen.size() > 2, "its number grows: " + seen);
        right(p, "/");
    }

    /** With too many folders, only sums are left at some depth, and they are right as well. */
    @Test
    public void givesUpDetailBeforeMemory() throws Exception {
        pace.folders = 300;
        Place p = new Place("sizes", Can.WATCH), old = new Place("sizes");
        old.fill("/", 2, 12, 1, 1);
        Closeable c = sizes().show(old, "/", x -> { });
        right(old, "/");
        c.close();
        await("given back", () -> old.busy.get() == 0);
        Thread.sleep(100);
        p.fill("/", 4, 6, 2, 100);
        sizes().show(p, "/", x -> { });
        await("counted", () -> idle(p));
        Check.same("null", get(old, "/folder 1"));
        Check.that(sizes().folders() < 700, "it knows " + sizes().folders() + " folders");
        Check.same(null, sizes().tree(p.id()).check());
        for (int i = 0; i < 6; i++) Check.same(p.sum("/folder " + i)[0] + " in " + p.sum("/folder " + i)[1], get(p, "/folder " + i));
        // Something changes where only the sum is known.
        p.file("/folder 1/folder 2/folder 3/folder 4/new", 5555);
        Events.changed(p.id(), "/folder 1/folder 2/folder 3/folder 4");
        await("the sum is right again", () -> get(p, "/folder 1").equals(p.sum("/folder 1")[0] + " in " + p.sum("/folder 1")[1]));
        // And somebody goes there.
        sizes().show(p, "/folder 1/folder 2/folder 3", x -> { });
        await("shown", () -> {
            String at = "/folder 1/folder 2/folder 3/folder 4";
            return idle(p) && get(p, at).equals(p.sum(at)[0] + " in " + p.sum(at)[1]);
        });
        Check.same(null, sizes().tree(p.id()).check());
        for (int i = 0; i < 6; i++) Check.same(p.sum("/folder " + i)[0] + " in " + p.sum("/folder " + i)[1], get(p, "/folder " + i));
    }

    /** Everything at once, in any order. At the end, each number has to be right. */
    @Test(seconds = 300)
    public void anything() throws Exception {
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 60); seed++) {
            pace.folders = seed % 3 == 0 ? 60 : 100_000;
            pace.settle = seed % 5;
            pace.tell = 5;
            pace.linger = seed % 4 * 10;
            pace.again = seed % 2 == 0 ? 30 : 100_000;
            pace.watches = seed % 7 * 10;
            pace.rewatch = seed % 3 * 10;
            sizes = new FolderSizes(pace);
            Random random = new Random(seed);
            Place p = seed % 2 == 0 ? new Place("sizes") : new Place("sizes", Can.WATCH);
            p.fill("/", 3, 4, 2, 100);
            p.delay = random.nextInt(2);
            List<Closeable> shows = new ArrayList<>();
            for (int step = 0; step < 150; step++) {
                List<String> folders = p.folders("/");
                String a = folders.get(random.nextInt(folders.size())), b = folders.get(random.nextInt(folders.size()));
                String name = "n" + random.nextInt(50), to = FilePath.join(b, name);
                switch (random.nextInt(9)) {
                    case 0:
                        if (shows.size() < 4) shows.add(sizes.show(p, a, x -> { }));
                        break;
                    case 1:
                        if (!shows.isEmpty()) shows.remove(random.nextInt(shows.size())).close();
                        break;
                    case 2:
                    case 3:
                        p.file(FilePath.join(a, name + ".txt"), random.nextInt(1000));
                        Events.changed(p.id(), a);
                        break;
                    case 4:
                        if (folders.size() < 120) p.fill(to, 1, 3, 2, 50);
                        Events.changed(p.id(), b);
                        break;
                    case 5:
                        if (a.equals("/") || folders.size() < 50) break;
                        p.remove(a);
                        if (random.nextBoolean()) sizes.gone(p.id(), a);
                        Events.changed(p.id(), FilePath.parent(a));
                        break;
                    case 6:
                        if (a.equals("/") || FilePath.isIn(a, b) || folders.contains(to)) break;
                        p.move(a, to);
                        if (random.nextBoolean()) sizes.moved(p.id(), a, p.id(), to);
                        Events.changed(p.id(), FilePath.parent(a));
                        Events.changed(p.id(), b);
                        break;
                    case 7:
                        if (p.denied.isEmpty() && !a.equals("/")) p.denied.add(a);
                        else p.denied.clear();
                        break;
                    default:
                        Thread.sleep(random.nextInt(8));
                }
                sizes.get(p, a);
            }
            p.denied.clear();
            for (Closeable c : shows) c.close();
            String at = seed % 4 == 0 ? p.folders("/").get(1) : "/";
            sizes.show(p, at, x -> { });
            // What couldn't be read for a while gave no news when it could be again.
            for (String f : p.folders("/")) Events.changed(p.id(), f);
            try {
                if (pace.folders > 100) {
                    right(p, at);
                } else {
                    await("the sums", () -> idle(p) && get(p, at).equals(p.sum(at)[0] + " in " + p.sum(at)[1]));
                    Check.same(null, sizes.tree(p.id()).check());
                }
            } catch (Throwable e) {
                throw new AssertionError("seed " + seed + ", " + get(p, at) + " and not " + Arrays.toString(p.sum(at)) + ", " + sizes.tree(p.id()).check(), e);
            }
            sizes.close();
            await("all is given back", () -> p.busy.get() == 0 && p.watched().isEmpty() && sizes.folders() == 0);
        }
    }

    /** A million files. While they are counted, rows ask for their sizes, which has to stay quick. */
    @Test(seconds = 300)
    public void aMillionFiles() throws Exception {
        pace.tell = 250;
        int files = Integer.getInteger("test.many", 1_000_000) / (1 + 20 + 400 + 8000);
        Place p = new Place("sizes");
        p.madeDeep = 3;
        p.madeFolders = 20;
        p.madeFiles = files;
        long before = used(), began = System.nanoTime(), asked = 0, slowest = 0;
        sizes().show(p, "/", x -> { });
        while (true) {
            Sizes.Size top = null;
            for (int i = 0; i < 20; i++) {
                long a = System.nanoTime();
                top = sizes().get(p, "/folder " + i);
                slowest = Math.max(slowest, System.nanoTime() - a);
                asked++;
            }
            if (top != null && !sizes().get(p, "/").counting) break;
            Thread.sleep(2);
        }
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.same((long) files * 8421, sizes().get(p, "/").files);
        Check.same(421L * files, sizes().get(p, "/folder 7").files);
        long grown = used() - before;
        System.out.println("  " + files * 8421 + " files in " + ms + " ms, " + asked + " questions, the slowest took " + slowest / 1000 + " us, "
                + grown / 1024 + " kB for 8421 folders");
        Check.that(ms < 60_000, "it took " + ms + " ms");
        Check.that(grown < 8_000_000, "it takes " + grown + " bytes");
    }

    /** What is left once the garbage is gone. System.gc() does nothing on Android, and others make new garbage meanwhile. */
    private static long used() throws InterruptedException {
        Runtime r = Runtime.getRuntime();
        long least = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            r.gc();
            least = Math.min(least, r.totalMemory() - r.freeMemory());
            Thread.sleep(20);
        }
        return least;
    }

    /** Real files. JAVA_TOOL_OPTIONS=-Dtest.many=100000 for many of them. */
    @Test(seconds = 1200)
    public void onTheDisk() throws Exception {
        int many = Integer.getInteger("test.many", 5000);
        File root = Check.folder();
        WalkerTest.fill(root, many);
        DeviceSource s = new DeviceSource("sizes-device", "Disk", root, null);
        Sources.put(s);
        long began = System.nanoTime();
        sizes().show(s, "/", x -> { });
        await("counted", () -> {
            Sizes.Size z = sizes().get(s, "/");
            return z != null && !z.counting;
        });
        System.out.println("  " + many + " files in " + (System.nanoTime() - began) / 1_000_000 + " ms");
        Check.same(many * 100L + " in " + many, get(s, "/"));
        Check.same(many * 10L + " in " + many / 10, get(s, "/part 3"));
        sizes().close();
        Sources.drop(s.id());
    }
}
