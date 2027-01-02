package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Trash;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

/** Files that are there more than once, and what happens to them. */
public class DuplicatesTest {
    private final AtomicInteger news = new AtomicInteger();

    private Analysis analysis(Spot... places) {
        Analysis a = new Analysis(Arrays.asList(places), null, news::incrementAndGet);
        a.start();
        return a;
    }

    private static void ends(Analysis a) throws Exception {
        IndexTest.await("it ends", () -> !a.results().runs && !a.duplicates().results().runs);
    }

    /** Something that is different everywhere, and for each number. */
    private static Place.Bytes bytes(long number) {
        return p -> (byte) ((number * 1_000_003 + p) * 0x9E3779B97F4A7C15L >>> 56);
    }

    /** A time that is later the larger the number is, and differs on a card as well. */
    private static long at(int number) {
        return 1_600_000_000_000L + number * 10_000;
    }

    /** The same with one other byte. */
    private static Place.Bytes but(Place.Bytes b, long where) {
        return p -> (byte) (p == where ? ~b.at(p) : b.at(p));
    }

    /** The groups in their order, each with its files in their order. */
    private static String groups(Analysis a) {
        Duplicates.Results r = a.duplicates().results();
        StringBuilder s = new StringBuilder();
        for (int g = 0; g < r.groups(); g++) {
            for (int f = r.start(g); f < r.start(g + 1); f++) s.append(f > r.start(g) ? " " : g > 0 ? ", " : "").append(a.table.path(r.row(f)));
        }
        return s.toString();
    }

    private static void gives(String expected, Analysis a) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!groups(a).equals(expected)) {
            if (System.nanoTime() > end) Check.same(expected, groups(a));
            Thread.sleep(2);
        }
    }

    @Test
    public void sameContent() throws Exception {
        Place p = new Place("copies"), q = new Place("copies");
        p.file("/a.bin", 1000, at(5), bytes(1)).file("/deep/down/b.bin", 1000, at(7), bytes(1)).file("/deep/c", 1000, at(6), bytes(1));
        p.file("/other", 1000, at(5), bytes(2)).file("/alone", 999, at(5), bytes(1)).file("/unknown", -1, 5, bytes(1)).file("/unknown2", -1, 5, bytes(1));
        q.file("/x.iso", 500_000, at(3), bytes(3));
        p.file("/y.iso", 500_000, at(4), bytes(3)).file("/z.iso", 500_000, at(5), but(bytes(3), 100_000)).file("/w.iso", 500_000, at(6), but(bytes(3), 499_999));
        Analysis a = analysis(p.spot("/"), q.spot("/"));
        ends(a);
        Check.same("/y.iso /x.iso, /deep/down/b.bin /deep/c /a.bin", groups(a));
        Duplicates.Results r = a.duplicates().results();
        Check.same("2 5 3 502000 0", r.groups() + " " + r.files() + " " + r.extra + " " + r.gain + " " + r.unread);
        Check.same("500000 1000", r.size(0) + " " + r.size(1));
        Check.that(r.time(2) == at(7) && r.time(3) == at(6) && r.time(4) == at(5), "the times");
        Check.same("0 0 1 1 1", r.group(0) + " " + r.group(1) + " " + r.group(2) + " " + r.group(3) + " " + r.group(4));
        // Nothing is read that isn't needed.
        Check.same("{/a.bin=1, /deep/c=1, /deep/down/b.bin=1, /other=1, /w.iso=1, /y.iso=2, /z.iso=2}", new TreeMap<>(p.opened).toString());
        Check.same(0, p.channels.get() + q.channels.get());
        a.close();
    }

    @Test
    public void whatDoesntCount() throws Exception {
        Place p = new Place("copies");
        for (int i = 1; i <= 2; i++) {
            p.file("/empty" + i, 0).link("/link" + i, "/a").file("/.hidden" + i, 500, at(9 - i), bytes(1)).file("/.h/" + i, 600, at(9 - i), bytes(2));
            p.file("/.thorfiles/trash/1/1/" + i, 700, at(1), bytes(3)).file("/" + i + "/" + FileSink.partName(), 800, at(1), bytes(4));
        }
        p.file("/b", 900, at(1), bytes(5)).file("/.thorfiles/trash/1/1/b", 900, at(1), bytes(5)).file("/.b", 900, at(2), bytes(5));
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Check.same("", groups(a));
        Check.same(0, p.opened.size());
        a.duplicates().hidden(true);
        gives("/.b /b, /.h/1 /.h/2, /.hidden1 /.hidden2", a);
        a.duplicates().hidden(false);
        gives("", a);
        a.close();
    }

    /** What matters most is there first, and the results have it while the rest is still being read. */
    @Test
    public void theLargestFirst() throws Exception {
        Place p = new Place("copies");
        for (int i = 10; i < 40; i++) for (int k = 1; k <= 2; k++) p.file("/" + i + "/" + k, i * 100_000, at(k), bytes(i));
        Analysis a = analysis(p.spot("/"));
        List<Integer> found = new ArrayList<>();
        long read = 0;
        for (boolean runs = true; runs; Thread.sleep(1)) {
            Duplicates.Results r = a.duplicates().results();
            runs = r.runs || a.results().runs;
            Check.that(r.read >= read && r.left >= 0 && r.groups() >= found.size(), "it only grows");
            read = r.read;
            List<Integer> now = new ArrayList<>();
            for (int g = 0; g < r.groups(); g++) now.add((int) (r.size(g) / 100_000));
            now.removeAll(found);
            found.addAll(now);
        }
        Check.same(30, found.size());
        Check.that(found.indexOf(39) < 6 && found.indexOf(38) < 6 && found.indexOf(10) > 20 && found.indexOf(11) > 20, "the order was " + found);
        Duplicates.Results r = a.duplicates().results();
        Check.same(0L, r.left);
        Check.that(r.read >= 2 * r.gain && r.read < 2 * r.gain + 60 * 3 * 16384 + 1, "everything was read once: " + r.read + " of " + 2 * r.gain);
        a.close();
    }

    @Test
    public void hugeFilesDontHoldUpTheOthers() throws Exception {
        Place p = new Place("copies");
        for (int i = 1; i <= 4; i++) {
            p.file("/huge " + i, 10_000_000 + i / 3, at(9 - i), bytes(i / 3));
            p.hangs.add("/huge " + i);
        }
        Analysis a = analysis(p.spot("/"));
        IndexTest.await("it is in the middle of them", () -> p.channels.get() >= 2 && p.opened.values().stream().mapToInt(i -> i).sum() >= 6);
        p.file("/a", 1000, at(2), bytes(5)).file("/b", 1000, at(1), bytes(5));
        Events.changed(p.id(), "/");
        gives("/a /b", a);
        Check.that(a.duplicates().results().runs && a.duplicates().results().left > 30_000_000, "there is more to come");
        p.hangs.clear();
        ends(a);
        Check.same("/huge 3 /huge 4, /huge 1 /huge 2, /a /b", groups(a));
        a.close();
    }

    /** What is compared is the file as it is now, also if somebody writes to it in the middle of that. */
    @Test
    public void filesThatChange() throws Exception {
        Place p = new Place("copies");
        boolean[] done = {false};
        Place.Bytes moving = at -> {
            if (at == 150_000 && !done[0]) {
                done[0] = true;
                p.file("/b", 200_000, at(7), bytes(2));
            }
            return bytes(1).at(at);
        };
        p.file("/a", 200_000, at(5), bytes(1)).file("/b", 200_000, at(6), moving).file("/c", 200_000, at(4), bytes(1)).file("/d", 200_000, at(3), bytes(2));
        Analysis a = analysis(p.spot("/"));
        // Nobody has told of it. The comparison has seen it itself.
        gives("/b /d, /a /c", a);
        ends(a);
        Check.same("/b /d, /a /c", groups(a));
        // Now somebody tells.
        p.file("/c", 200_000, at(8), bytes(2));
        Events.changed(p.id(), "/");
        gives("/c /b /d", a);
        p.file("/c", 200_001, at(8), bytes(2));
        Events.changed(p.id(), "/");
        gives("/b /d", a);
        a.close();
    }

    /** A file that is written twice in the same second has the same time both times. */
    @Test
    public void filesThatWereJustWritten() throws Exception {
        for (int size : new int[]{50, 200_000}) {
            Place p = new Place("copies");
            long now = IndexTest.freshSecond();
            p.file("/a", size, at(5), bytes(1)).file("/b", size, now, bytes(1)).file("/c", size, at(4), bytes(1));
            Analysis a = analysis(p.spot("/"));
            gives("/a /c", a);
            Thread.sleep(300);
            p.file("/b", size, now, bytes(2));
            Events.changed(p.id(), "/");
            ends(a);
            Check.same("/a /c", groups(a));
            a.close();
        }
    }

    @Test
    public void followsWhatHappens() throws Exception {
        Place p = new Place("copies");
        p.file("/x/a", 1000, at(5), bytes(1)).file("/b", 1000, at(4), bytes(1)).file("/c", 1000, at(3), bytes(1)).file("/d", 2000, at(3), bytes(2));
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Check.same("/x/a /b /c", groups(a));
        p.remove("/b");
        Events.forget(p.id(), "/b");
        gives("/x/a /c", a);
        p.move("/c", "/x/c");
        Events.changed(p.id(), "/");
        Events.changed(p.id(), "/x");
        gives("/x/a /x/c", a);
        p.file("/x/d", 2000, at(2), bytes(2));
        Events.changed(p.id(), "/x");
        gives("/d /x/d, /x/a /x/c", a);
        p.remove("/x/c");
        Events.changed(p.id(), "/x");
        gives("/d /x/d", a);
        ends(a);
        Check.that(p.opened.get("/x/a") == 1 && p.opened.get("/d") == 1, "what stays is read once: " + p.opened);
        a.close();
    }

    @Test
    public void whatCantBeRead() throws Exception {
        Place p = new Place("copies");
        p.file("/a", 1000, at(5), bytes(1)).file("/b", 1000, at(4), bytes(1)).file("/c", 1000, at(3), bytes(1)).file("/big 1", 100_000, at(2), bytes(2)).file("/big 2", 100_000, at(1), bytes(2));
        p.denied.addAll(Arrays.asList("/b", "/big 1"));
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Check.same("/a /c", groups(a));
        Check.same(2, a.duplicates().results().unread);
        p.denied.clear();
        a.again();
        gives("/big 1 /big 2, /a /b /c", a);
        Check.same(0, a.duplicates().results().unread);
        a.close();
    }

    /** Somebody takes out the card, locks the vault, leaves the app or closes the screen. */
    @Test
    public void stopsAtOnce() throws Exception {
        for (int way = 0; way < 4; way++) {
            Place card = new Place("copies"), other = new Place("copies");
            for (int i = 0; i < 6; i++) {
                card.file("/" + i, 1_000_000, at(9 - i), bytes(1));
                other.file("/" + i, 1000, at(9 - i), bytes(2));
            }
            for (int i = 0; i < 6; i++) card.hangs.add("/" + i);
            Analysis a = analysis(card.spot("/"), other.spot("/"));
            IndexTest.await("it reads", () -> card.channels.get() == 3 && a.duplicates().results().groups() == 1);
            long began = System.nanoTime();
            if (way == 0) a.leave(card.id());
            if (way == 1) Events.locked(card.id());
            if (way == 2) a.close();
            if (way == 3) a.rest(true);
            IndexTest.await("nothing is open", () -> card.channels.get() == 0 && (card.busy.get() == 0 || way(a)));
            long ms = (System.nanoTime() - began) / 1_000_000;
            Check.that(ms < 200, "way " + way + " took " + ms + " ms");
            if (way == 3) {
                int opened = card.opened.values().stream().mapToInt(i -> i).sum();
                card.hangs.clear();
                Thread.sleep(50);
                Check.that(a.duplicates().results().runs, "there is more to do");
                Check.same(opened, card.opened.values().stream().mapToInt(i -> i).sum());
                a.rest(false);
                gives("/0 /1 /2 /3 /4 /5, /0 /1 /2 /3 /4 /5", a);
                ends(a);
            }
            if (way < 2) {
                ends(a);
                Check.same("/0 /1 /2 /3 /4 /5", groups(a));
                Check.same(1000L, a.duplicates().results().size(0));
            }
            a.close();
            IndexTest.await("nothing is held", () -> card.busy.get() == 0 && other.busy.get() == 0);
        }
    }

    /** With another place, its walk can still have both. */
    private static boolean way(Analysis a) {
        return a.results().runs || a.duplicates().results().runs;
    }

    /** In far places, nothing is read before somebody wants it. */
    @Test
    public void farPlaces() throws Exception {
        Place p = new Place("copies", Can.FAR);
        p.file("/a", 1000, at(2), bytes(1)).file("/b", 1000, at(1), bytes(1));
        Analysis a = analysis(p.spot("/"));
        IndexTest.await("it ends", () -> !a.results().runs);
        Thread.sleep(300);
        Check.same(0, p.opened.size());
        Check.that(!a.duplicates().isStarted(), "it waits");
        a.duplicates().start();
        gives("/a /b", a);
        Check.that(p.most.get() <= Walker.FAR, "only a few at once");
        a.close();
    }

    @Test
    public void realNames() throws Exception {
        String[][] same = {
                {"/storage/emulated/0/DCIM/a.jpg", "/data/media/0/DCIM/a.jpg", "/mnt/user/0/emulated/0/DCIM/a.jpg", "/mnt/runtime/full/emulated/0/DCIM/a.jpg",
                        "/mnt/pass_through/0/emulated/0/DCIM/a.jpg"},
                {"/storage/1A2B-3C4D/x", "/mnt/media_rw/1A2B-3C4D/x", "/mnt/user/0/1A2B-3C4D/x", "/mnt/runtime/read/1A2B-3C4D/x"},
                {"/data/data/some.app/files/x", "/data/user/0/some.app/files/x"},
                {"/data/user/10/some.app/files/x"}, {"/storage/emulated/10/DCIM/a.jpg", "/data/media/10/DCIM/a.jpg"}, {"/storage/emulatedX/0/a"}, {"/data/user/01/x"},
                {"/storage/emulated/0", "/data/media/0"}, {"/a/storage/emulated/0/x"}, {"/"}, {"/mnt/media_rwx/1/2"}};
        TreeSet<String> all = new TreeSet<>();
        for (String[] names : same) {
            for (String n : names) Check.same(RealFile.plain(names[0]), RealFile.plain(n));
            all.add(RealFile.plain(names[0]));
        }
        Check.same(same.length, all.size());
        Place p = new Place("copies"), q = new Place("copies");
        p.file("/a", 1);
        Check.that(RealFile.number(p, "/a") == RealFile.number(p, "/a"), "always the same");
        Check.that(RealFile.number(p, "/a") != RealFile.number(q, "/a") && RealFile.number(p, "/a") != RealFile.number(p, "/b"), "and only for one file");
    }

    /** Two names of one file, and links to it, are no copies. */
    @Test
    public void linksOnTheDisk() throws Exception {
        File root = Check.folder();
        Path a = new File(root, "a").toPath(), b = new File(root, "b").toPath(), c = new File(root, "in/c").toPath();
        Files.createDirectories(c.getParent());
        Files.write(a, new byte[2000]);
        try {
            Files.createLink(b, a);
            Files.createSymbolicLink(new File(root, "l").toPath(), a);
            Files.createSymbolicLink(new File(root, "in/circle").toPath(), root.toPath());
        } catch (IOException | UnsupportedOperationException e) {
            System.out.println("  no links here: " + e);
            return;
        }
        DeviceSource d = new DeviceSource("copies-links", "Disk", root, null);
        Sources.put(d);
        Analysis one = analysis(new Spot(d, "/"));
        ends(one);
        Check.same("", groups(one));
        Files.write(c, new byte[2000]);
        Files.setLastModifiedTime(c, FileTime.fromMillis(1));
        one.again();
        IndexTest.await("the copy", () -> one.duplicates().results().groups() == 1);
        Check.that(groups(one).matches("/[ab] /in/c"), groups(one));
        Check.same(2000L, one.duplicates().results().gain);
        one.close();
        // The same folder twice, and one in the other, are only one place.
        Analysis twice = analysis(new Spot(d, "/in"), new Spot(d, "/in"), new Spot(d, "/in/circle/in"));
        ends(twice);
        Check.same("", groups(twice));
        twice.close();
        Sources.drop(d.id());
    }

    private static Marks marks(Analysis a) {
        return new Marks(a.table, a.duplicates().results());
    }

    private static String marked(Analysis a, Marks m) {
        Duplicates.Results r = a.duplicates().results();
        StringBuilder s = new StringBuilder(m.count() + ", " + m.bytes() + ":");
        for (int f = 0; f < r.files(); f++) if (m.is(f)) s.append(' ').append(a.table.path(r.row(f)));
        return s.toString();
    }

    @Test
    public void oneOfEachStays() throws Exception {
        Place p = new Place("copies");
        p.file("/x/a", 1000, at(5), bytes(1)).file("/b", 1000, at(4), bytes(1)).file("/x/y/c", 1000, at(3), bytes(1)).file("/d", 200, at(1), bytes(2)).file("/e", 200, at(2), bytes(2));
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Check.same("/x/a /b /x/y/c, /e /d", groups(a));
        Marks m = marks(a);
        Check.same("0, 0:", marked(a, m));
        Check.that(m.mark(0) && m.mark(1) && m.mark(1) && !m.mark(2) && m.mark(4) && !m.mark(3), "all but one of each");
        Check.same("3, 2200: /x/a /b /d", marked(a, m));
        m.unmark(0);
        m.unmark(0);
        Check.that(m.mark(2), "now it can");
        Check.same("3, 2200: /b /x/y/c /d", marked(a, m));
        m.keepNewest();
        Check.same("3, 2200: /b /x/y/c /d", marked(a, m));
        m.keepOldest();
        Check.same("3, 2200: /x/a /b /e", marked(a, m));
        m.keep(1);
        Check.same("3, 2200: /x/a /x/y/c /e", marked(a, m));
        m.keepIn(a.table.find(p.id(), "/x"));
        Check.same("1, 1000: /b", marked(a, m));
        m.keepIn(a.table.find(p.id(), "/x/y"));
        Check.same("2, 2000: /x/a /b", marked(a, m));
        m.keepIn(a.table.find(p.id(), "/"));
        Check.same("0, 0:", marked(a, m));
        StringBuilder folders = new StringBuilder();
        Marks.folders(a.table, a.duplicates().results(), 10).forEach((row, many) -> folders.append(a.table.path(row)).append(' ').append(many).append(' '));
        Check.same("/x/y 1 ", folders.toString());

        // The ones that stay are deleted by somebody else. Then one that would have gone stays.
        m.keepNewest();
        p.remove("/x/a");
        Events.changed(p.id(), "/x");
        gives("/b /x/y/c, /e /d", a);
        m.follow(a.duplicates().results());
        Check.same("2, 1200: /x/y/c /d", marked(a, m));
        p.file("/f", 1000, at(9), bytes(1));
        p.remove("/d");
        Events.changed(p.id(), "/");
        gives("/f /b /x/y/c", a);
        m.follow(a.duplicates().results());
        Check.same("1, 1000: /x/y/c", marked(a, m));
        m.clear();
        Check.same("0, 0:", marked(a, m));
        Check.same(0, m.same().size());
        a.close();
    }

    /** A copy mostly has the time of its original, and on a card up to two seconds less. */
    @Test
    public void theOriginalStays() throws Exception {
        Place p = new Place("copies");
        p.file("/a/photo (1).jpg", 1000, at(5), bytes(1)).file("/z/photo.jpg", 1000, at(5), bytes(1)).file("/b/c/Photo.jpg", 1000, at(5), bytes(1));
        p.file("/b/photo.jpg", 1000, at(5) + 1990, bytes(1)).file("/b/c/photo.jpg", 1000, at(5), bytes(1)).file("/old.jpg", 1000, at(4), bytes(1)).file("/old - copy.jpg", 1000, at(4), bytes(1));
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Check.same("/b/c/Photo.jpg /b/photo.jpg /z/photo.jpg /b/c/photo.jpg /a/photo (1).jpg /old.jpg /old - copy.jpg", groups(a));
        Marks m = marks(a);
        m.keepNewest();
        Check.that(!m.is(0) && m.count() == 6, "the first one stays");
        m.keepOldest();
        Check.that(!m.is(5) && m.count() == 6, "/old.jpg stays");
        a.close();
    }

    /** On FAT32, all times move by an hour when the clock changes. A copy on a card is no newer and no older because of that. */
    @Test
    public void theOriginalStaysAfterAClockChange() throws Exception {
        TimeZone home = TimeZone.getDefault();
        try {
            long hour = 3_600_000;
            Place p = new Place("copies"), card = CompareTest.card("copies");
            p.file("/photo.jpg", 1000, at(5), bytes(1)).file("/a.jpg", 1000, -1, bytes(1));
            card.file("/photo (1).jpg", 1000, at(5) + hour, bytes(1)).file("/photo (2).jpg", 1000, at(5) - hour, bytes(1)).file("/photo (3).jpg", 1000, at(5) + hour / 2, bytes(1));
            Analysis a = analysis(p.spot("/"), card.spot("/"));
            ends(a);
            Check.same("/photo.jpg /photo (1).jpg /photo (3).jpg /photo (2).jpg /a.jpg", groups(a));
            Marks m = marks(a);
            m.keepNewest();
            Check.that(!m.is(0) && m.count() == 4, "the one that isn't on the card stays");
            m.keepOldest();
            Check.that(!m.is(0) && m.count() == 4, "it is the oldest one, too");
            a.close();
        } finally {
            CompareTest.home(home);
        }
    }

    @Test
    public void withTheQueueOnTheDisk() throws Exception {
        File root = Check.folder();
        DeviceSource d = new DeviceSource("copies-disk", "Disk", root, null);
        Sources.put(d);
        byte[] big = new byte[300_000];
        new Random(1).nextBytes(big);
        for (int i = 0; i < 40; i++) {
            Path f = new File(root, "folder " + i % 4 + "/file " + i).toPath();
            Files.createDirectories(f.getParent());
            byte[] some = i % 2 == 0 ? big : Arrays.copyOf(big, 1000 + i / 4);
            Files.write(f, some);
            Files.setLastModifiedTime(f, FileTime.fromMillis(at(i)));
        }
        Ops ops = new Ops(null);
        // The app does the same: what the queue says goes to everybody.
        ops.listen(new Ops.Listener() {
            @Override
            public void changed(String source, String folder) {
                Events.changed(source, folder);
            }
        });
        Analysis a = new Analysis(Collections.singletonList(new Spot(d, "/")), ops, () -> { });
        a.start();
        ends(a);
        // Twenty large ones, and ten pairs of small ones.
        Check.same("11 40 29", a.duplicates().results().groups() + " " + a.duplicates().results().files() + " " + a.duplicates().results().extra);
        String before = groups(a);
        Marks m = marks(a);
        m.keepNewest();
        Check.same(29, m.count());
        // Somebody has changed one since. It stays, and nobody is told that it was a copy.
        Path changed = new File(root, "folder 0/file 0").toPath();
        big[5]++;
        Files.write(changed, big);
        Job j = ops.dropCopies(m.same());
        IndexTest.await("it is done", () -> j.state().ended());
        gives("", a);
        ends(a);
        int[] left = {0};
        for (int i = 0; i < 4; i++) left[0] += new File(root, "folder " + i).list().length;
        Check.same(12, left[0]);
        Check.that(Files.exists(changed) && Files.exists(new File(root, "folder 2/file 38").toPath()), "the changed one and the newest one");
        Check.same(28L, (long) Trash.list(d, "/", Stop.NEVER).size());
        Job back = ops.undo(j);
        IndexTest.await("it is back", () -> back.state().ended());
        gives(before.replace(" /folder 0/file 0", ""), a);
        a.close();
        Sources.drop(d.id());
    }

    /** Whatever happens, the groups are those of what is there. */
    @Test(seconds = 120)
    public void anything() throws Exception {
        long[] sizes = {0, 10, 1000, 50_000, 50_000};
        String[] folders = {"a", ".b", "c", "trash", ".thorfiles", "data", "new", Place.piece(1), Place.piece(2)};
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 25); seed++) {
            Random random = new Random(seed);
            Place p = new Place("copies");
            p.folder("/a/c").folder("/.thorfiles/trash").folder("/.b");
            Analysis a = analysis(p.spot("/"));
            boolean hidden = random.nextBoolean();
            a.duplicates().hidden(hidden);
            long clock = 1000;
            for (int step = 0; step < 120; step++) {
                List<String> all = p.folders("/");
                String in = all.get(random.nextInt(all.size())), to = FilePath.join(all.get(random.nextInt(all.size())), folders[random.nextInt(folders.length)]);
                switch (random.nextInt(7)) {
                    case 6:
                        if (in.equals("/")) break;
                        p.key(in, "Vault.KEY");
                        Events.changed(p.id(), in);
                        break;
                    case 0:
                    case 1:
                    case 2:
                        int kind = random.nextInt(sizes.length);
                        Place.Bytes b = bytes(random.nextInt(3));
                        String name = random.nextInt(4) == 0 ? "." + random.nextInt(6) : random.nextInt(6) == 0 ? Place.piece(random.nextInt(3)) : "" + random.nextInt(6);
                        p.file(FilePath.join(in, name), sizes[kind], ++clock, kind == 4 ? but(b, 20_000) : b);
                        Events.changed(p.id(), in);
                        break;
                    case 3:
                        if (all.size() > 30 || all.contains(to)) break;
                        p.folder(to);
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    case 4:
                        if (in.equals("/") || FilePath.isIn(in, to) || all.contains(to)) break;
                        p.move(in, to);
                        Events.changed(p.id(), FilePath.parent(in));
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    default:
                        Thread.sleep(random.nextInt(20));
                }
            }
            String expected = naive(p, hidden);
            try {
                IndexTest.await("the same groups", () -> sorted(a).equals(expected));
                ends(a);
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed + "\nwanted " + expected + "\nbut got " + sorted(a), e);
            }
            Check.same(expected, sorted(a));
            a.close();
        }
    }

    private static String sorted(Analysis a) {
        TreeSet<String> all = new TreeSet<>();
        for (String g : groups(a).split(", ")) if (!g.isEmpty()) all.add(new TreeSet<>(Arrays.asList(g.split(" "))).toString());
        return all.toString();
    }

    private static String naive(Place p, boolean hidden) {
        Map<String, TreeSet<String>> all = new TreeMap<>();
        for (FileItem i : p.items("/")) {
            if (i.folder || i.size <= 0 || Trash.holds(i.path) || !hidden && i.path.contains("/.")) continue;
            all.computeIfAbsent(p.read(i.path), k -> new TreeSet<>()).add(i.path);
        }
        TreeSet<String> groups = new TreeSet<>();
        for (TreeSet<String> g : all.values()) if (g.size() > 1) groups.add(g.toString());
        return groups.toString();
    }

    @Test(seconds = 240)
    public void aMillionFiles() throws Exception {
        Place p = new Place("copies");
        p.madeDeep = 4;
        p.madeFolders = 12;
        p.madeFiles = 45;
        // Of each size, there are a few thousand different ones.
        p.made = path -> bytes(Math.floorMod(path.hashCode(), 5000));
        long began = System.nanoTime();
        Analysis a = new Analysis(Collections.singletonList(p.spot("/")), null, news::incrementAndGet);
        a.start();
        IndexTest.await("the walk ends", () -> !a.results().runs);
        long end = System.nanoTime() + 200_000_000_000L;
        while (a.duplicates().results().runs) {
            Check.that(System.nanoTime() < end, "it takes too long");
            Thread.sleep(20);
        }
        long ms = (System.nanoTime() - began) / 1_000_000;
        Duplicates.Results r = a.duplicates().results();
        Check.that(r.files() > 900_000 && r.groups() > 100_000, r.files() + " files in " + r.groups() + " groups");
        for (int g = 1; g < r.groups(); g++) {
            long before = r.size(g - 1) * (r.start(g) - r.start(g - 1) - 1), now = r.size(g) * (r.start(g + 1) - r.start(g) - 1);
            Check.that(before >= now, "the best ones first");
        }
        began = System.nanoTime();
        Marks m = marks(a);
        m.keepNewest();
        m.follow(r);
        long marks = (System.nanoTime() - began) / 1_000_000;
        Check.same(r.extra, m.count());
        Check.same(r.gain, m.bytes());
        Runtime.getRuntime().gc();
        long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        System.out.println("  " + r.files() + " files in " + r.groups() + " groups: " + ms + " ms, marks " + marks + " ms, " + used / 1_000_000 + " MB in use, " + news + " news");
        a.close();
    }
}
