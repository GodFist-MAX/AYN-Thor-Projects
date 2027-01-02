package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Trash;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

/** What takes up the room. */
public class AnalysisTest {
    private final AtomicInteger news = new AtomicInteger();

    private Analysis analysis(Spot... places) {
        Analysis a = new Analysis(Arrays.asList(places), null, news::incrementAndGet);
        a.start();
        return a;
    }

    /** All numbers in words, without those that are 0. */
    private static String words(Analysis.Results r) {
        StringBuilder s = new StringBuilder("all " + r.all);
        for (Group g : Group.values()) if (r.group(g).files > 0) s.append(", ").append(g).append(' ').append(r.group(g));
        if (r.trash.files > 0) s.append(", trash ").append(r.trash);
        if (r.unfinished.files > 0) s.append(", unfinished ").append(r.unfinished);
        if (r.whole.files > 0) s.append(", whole ").append(r.whole);
        return s.append(", folders ").append(r.folders).toString();
    }

    private static String folder(Analysis a, Analysis.Folder f) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < f.size(); i++) s.append(i == 0 ? "" : ", ").append(a.table.path(f.row(i))).append(' ').append(f.bytes(i)).append(" in ").append(f.files(i));
        return s.toString();
    }

    private static String paths(Analysis a, int[] rows) {
        StringBuilder s = new StringBuilder();
        for (int r : rows) s.append(s.length() == 0 ? "" : ", ").append(a.table.path(r));
        return s.toString();
    }

    private static void gives(String expected, Callable<String> now) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!now.call().equals(expected)) {
            if (System.nanoTime() > end) Check.same(expected, now.call());
            Thread.sleep(2);
        }
    }

    private static void ends(Analysis a) throws Exception {
        IndexTest.await("it ends", () -> !a.results().runs);
    }

    @Test
    public void whatItIs() throws Exception {
        Place p = new Place("analysis", Can.SPACE);
        p.space = new Space(100_000, 30_000);
        p.file("/ROMs/psx/game.zip", 5000).file("/ROMs/psx/odd.xyz", 30).file("/ROMs/readme.txt", 7).file("/Download/stuff.zip", 400).file("/Download/setup.apk", 900);
        p.file("/DCIM/Camera/a.jpg", 300).file("/DCIM/Camera/b.mp4", 8000).file("/DCIM/Camera/.hidden.jpg", 20).file("/Music/a.mp3", 600).file("/x", 1);
        p.link("/DCIM/Camera/link.jpg", "/DCIM/Camera/a.jpg");
        p.file("/.thorfiles/trash/1/1/old.mp4", 7000).file("/.thorfiles/trash/1/1.from", 2).file("/Download/" + FileSink.partName(), 50).folder("/empty/very");
        p.denied.add("/Android/data");
        p.file("/Android/data/secret", 99).file("/Android/obb/x.obb", 9);
        Analysis a = analysis(p.spot("/"));
        ends(a);
        gives("all 22319 in 15, GAMES 5039 in 3, VIDEOS 8000 in 1, PICTURES 320 in 3, MUSIC 600 in 1, DOCUMENTS 7 in 1, ARCHIVES 400 in 1, APPS 900 in 1, "
                + "OTHER 1 in 1, trash 7002 in 2, unfinished 50 in 1, folders 15", () -> words(a.results()));
        gives("47681", () -> "" + a.results().unseen());
        Check.same("/Android/data", paths(a, a.results().closed()));
        Check.same("/DCIM/Camera/b.mp4, /ROMs/psx/game.zip, /Download/setup.apk, /Music/a.mp3, /Download/stuff.zip, /DCIM/Camera/a.jpg, /ROMs/psx/odd.xyz, "
                + "/DCIM/Camera/.hidden.jpg, /Android/obb/x.obb, /ROMs/readme.txt, /x", paths(a, a.results().largest()));
        Check.same("/DCIM/Camera 8320 in 4, /ROMs/psx 5030 in 2, /Download 1350 in 3, /Music 600 in 1, /Android/obb 9 in 1", folder(a, a.results().heaviest));
        Check.same("/ 22319 in 15", folder(a, a.results().open));

        a.open(a.results().open.row(0));
        gives("/DCIM 8320 in 4, /.thorfiles 7002 in 2, /ROMs 5037 in 3, /Download 1350 in 3, /Music 600 in 1, /Android 9 in 1, /x 1 in 1, /empty 0 in 0",
                () -> folder(a, a.results().open));
        a.open(a.table.find(p.id(), "/Download"));
        gives("/Download/setup.apk 900 in 1, /Download/stuff.zip 400 in 1", () -> folder(a, a.results().open).replaceAll(", [^ ]*thorfiles-part 50 in 1", ""));
        // Somebody deletes the folder that the user looks at.
        p.remove("/Download");
        Events.changed(p.id(), "/");
        gives("/DCIM 8320 in 4, /.thorfiles 7002 in 2, /ROMs 5037 in 3, /Music 600 in 1, /Android 9 in 1, /x 1 in 1, /empty 0 in 0",
                () -> folder(a, a.results().open));
        a.close();
        IndexTest.await("all is given back", () -> p.busy.get() == 0);
    }

    /** Each list has what its number in the overview says. */
    @Test
    public void lists() throws Exception {
        Place p = new Place("analysis");
        String part = FileSink.partName();
        p.file("/a.mp4", 10).file("/b/.c.mkv", 30).file("/b/d.avi", 20).file("/.thorfiles/trash/1/1/e.mp4", 40).file("/f.txt", 9).file("/b/" + part, 5);
        Analysis a = analysis(p.spot("/"));
        ends(a);
        Query videos = Query.ALL.groups(Collections.singleton(Group.VIDEOS)).hidden(true).by(Query.By.SIZE, false);
        Search s = a.list(videos, () -> { });
        gives("/b/.c.mkv, /b/d.avi, /a.mp4", () -> paths(a, rows(s)));
        IndexTest.await("the sum", () -> s.results().bytes == a.results().group(Group.VIDEOS).bytes);
        p.file("/b/g.mov", 25);
        Events.changed(p.id(), "/b");
        gives("/b/.c.mkv, /b/g.mov, /b/d.avi, /a.mp4", () -> paths(a, rows(s)));
        s.ask(Query.ALL.unfinished(true).hidden(true));
        gives("/b/" + part, () -> paths(a, rows(s)));
        s.ask(Query.ALL.what(Query.What.FILES).hidden(true).by(Query.By.SIZE, false));
        gives("/b/.c.mkv, /b/g.mov, /b/d.avi, /a.mp4, /f.txt", () -> paths(a, rows(s)));
        gives(paths(a, rows(s)), () -> paths(a, a.results().largest()));
        s.close();
        // The others go on.
        p.file("/b/h.mov", 1);
        Events.changed(p.id(), "/b");
        IndexTest.await("the overview goes on", () -> a.results().group(Group.VIDEOS).files == 5);
        a.close();
    }

    @Test
    public void saysWhyThereIsNothing() throws Exception {
        Place p = new Place("analysis");
        p.file("/a/1", 1).folder("/empty");
        Analysis a = new Analysis(Arrays.asList(p.spot("/a")), null, () -> { }), none = new Analysis(Arrays.asList(p.spot("/none")), null, () -> { });
        a.start();
        none.start();
        ends(none);
        Check.same("This folder isn't there any more.", none.results().wrong);
        ends(a);
        Check.same(null, a.results().wrong);
        Events.forget(p.id(), "/a");
        gives("This folder isn't there any more.", () -> "" + a.results().wrong);
        a.close();
        none.close();
    }

    private static int[] rows(Search s) {
        Search.Results r = s.results();
        int[] rows = new int[r.size()];
        for (int i = 0; i < rows.length; i++) rows[i] = r.row(i);
        return rows;
    }

    /** Whoever deletes a piece of a vault can never open it again. So it is one entry, and nothing leads to what is in it. */
    @Test
    public void aVaultIsOneThing() throws Exception {
        Place p = new Place("analysis");
        p.file("/Safe/vault.key", Place.KEY).file("/Safe/d/ab/cd/1.mp4", 90_000).file("/Safe/d/ab/ef/2", 500).file("/Safe/d/xy/3", 500);
        p.file("/films/a.mp4", 7000).file("/films/b", 500, 20_000).file("/old/c", 500, 10_000).file("/.thorfiles/trash/1/1/Old safe/vault.key", Place.KEY);
        Analysis a = analysis(p.spot("/"));
        IndexTest.await("the copies as well", () -> !a.results().runs && !a.duplicates().results().runs);
        gives("all 99336 in 8, VIDEOS 7000 in 1, OTHER 1000 in 2, trash 168 in 1, whole 91168 in 4, folders 8", () -> words(a.results()));
        Check.same("/Safe 91168 in 4", folder(a, a.results().wholes));
        Check.same("/Safe 91168 in 4, /films 7500 in 2, /old 500 in 1", folder(a, a.results().heaviest));
        Check.same("/films/a.mp4, /films/b, /old/c", paths(a, a.results().largest()));
        Duplicates.Results copies = a.duplicates().results();
        Check.same("1 group, 2 files: /films/b, /old/c", copies.groups() + " group, " + copies.files() + " files: " + paths(a, new int[]{copies.row(0), copies.row(1)}));
        for (Query.By by : Query.By.values()) {
            for (boolean turned : new boolean[]{false, true}) {
                Search s = a.list(Query.ALL.hidden(true).what(Query.What.FILES).by(by, turned), () -> { });
                IndexTest.await("the list", () -> s.results().size() == 3);
                Check.that(!paths(a, rows(s)).contains("Safe"), paths(a, rows(s)));
                s.close();
            }
        }
        Check.that(p.opened.keySet().stream().noneMatch(f -> f.startsWith("/Safe")), "nobody reads it: " + p.opened);
        a.open(a.results().wholes.row(0));
        IndexTest.await("it is open", () -> a.results().open.row == a.results().wholes.row(0));
        Check.same(0, a.results().open.size());

        // Its size follows what happens in it.
        p.file("/Safe/d/zz/4", 1000);
        Events.changed(p.id(), "/Safe/d/zz");
        gives("/Safe 92168 in 5", () -> folder(a, a.results().wholes));
        p.key("/Safe", "vault.key");
        Events.changed(p.id(), "/Safe");
        gives("/Safe/d/ab/cd/1.mp4, /films/a.mp4, /Safe/d/zz/4, /Safe/d/ab/ef/2, /Safe/d/xy/3, /films/b, /old/c", () -> paths(a, a.results().largest()));
        IndexTest.await("the pieces are copies now", () -> a.duplicates().results().files() == 4);
        p.key("/Safe", "vault.key");
        Events.changed(p.id(), "/Safe");
        gives("/films/a.mp4, /films/b, /old/c", () -> paths(a, a.results().largest()));
        IndexTest.await("and no longer", () -> a.duplicates().results().files() == 2);
        a.close();

        // Somebody asks from inside.
        Analysis in = analysis(p.spot("/Safe/d/ab"));
        ends(in);
        gives("all 90500 in 2, whole 90500 in 2, folders 0", () -> words(in.results()));
        Check.same("/Safe/d/ab 90500 in 2", folder(in, in.results().wholes));
        Check.same(0, in.results().largest().length + in.results().heaviest.size());
        in.close();
        IndexTest.await("all is given back", () -> p.busy.get() == 0);
    }

    /** The copy of a vault has no key yet, or somebody has taken it away. */
    @Test
    public void halfAVault() throws Exception {
        Place p = new Place("analysis");
        String one = Place.piece(1), two = Place.piece(2);
        p.file("/Safe/data/" + one + "/ab/1", 90_000).file("/Safe/data/" + two + "/2", 500).file("/Safe/new/" + one, 500).file("/Safe/new/" + two, 500);
        p.file("/Safe/vault.key", Place.KEY + 1).file("/films/a.mp4", 7000).file("/films/b", 500).file("/data/c", 500);
        Analysis a = analysis(p.spot("/"));
        IndexTest.await("the copies as well", () -> !a.results().runs && !a.duplicates().results().runs);
        gives("/Safe/data 90500 in 2, /Safe/new 1000 in 2", () -> folder(a, a.results().wholes));
        Check.same("/films/a.mp4, /films/b, /data/c, /Safe/vault.key", paths(a, a.results().largest()));
        Duplicates.Results copies = a.duplicates().results();
        Check.same("1 group, 2 files: /films/b, /data/c", copies.groups() + " group, " + copies.files() + " files: " + paths(a, new int[]{copies.row(0), copies.row(1)}));
        Check.that(p.opened.keySet().stream().noneMatch(f -> f.contains(one) || f.contains(two)), "nobody reads the pieces: " + p.opened);

        p.key("/Safe", "vault (2).key");
        Events.changed(p.id(), "/Safe");
        gives("/Safe 91837 in 6", () -> folder(a, a.results().wholes));
        Check.same("/films/a.mp4, /films/b, /data/c", paths(a, a.results().largest()));
        a.close();

        for (String from : new String[]{"/Half/data", "/Half/data/" + one, "/Half/data/" + one + "/ab"}) {
            p.file("/Half/data/" + one + "/ab/1", 90_000).file("/Half/data/" + one + "/ab/2", 90_000);
            Analysis in = analysis(p.spot(from));
            ends(in);
            gives("all 180000 in 2, whole 180000 in 2, folders 0", () -> words(in.results()));
            Check.same(0, in.results().largest().length + in.duplicates().results().files());
            in.close();
        }
    }

    @Test
    public void growsAndEndsRight() throws Exception {
        Place p = new Place("analysis");
        p.fill("/", 4, 4, 5, 10);
        p.delay = 2;
        Analysis a = analysis(p.spot("/"));
        long last = 0;
        int steps = 0;
        for (boolean runs = true; runs; Thread.sleep(1)) {
            Analysis.Results r = a.results();
            runs = r.runs;
            Check.that(r.all.bytes >= last && r.all.bytes == r.group(Group.OTHER).bytes, "it only grows, and the parts fit");
            if (r.all.bytes > last) steps++;
            last = r.all.bytes;
        }
        Check.same(p.sum("/")[0], last);
        Check.that(steps > 1, steps + " steps");
        Check.that(news.get() < 20, news + " news");
        a.close();
    }

    /** The room is only known for whole volumes, and asked for again when something has changed. */
    @Test
    public void theRoomOfVolumes() throws Exception {
        Place p = new Place("analysis", Can.SPACE), q = new Place("analysis", Can.SPACE), none = new Place("analysis");
        p.space = new Space(1000, 400);
        q.space = new Space(500, 100);
        p.file("/a/b", 100);
        q.file("/c", 50);
        Analysis both = analysis(p.spot("/"), q.spot("/")), part = analysis(p.spot("/a")), odd = analysis(p.spot("/"), none.spot("/"));
        gives("850", () -> "" + both.results().unseen());
        ends(part);
        ends(odd);
        p.space = new Space(1000, 300);
        p.file("/a/c", 100);
        Events.changed(p.id(), "/a");
        IndexTest.await("the new number", () -> both.results().all.files == 3 && both.results().space.free == 400);
        Check.same(850L, both.results().unseen());
        Check.that(part.results().space == null && part.results().unseen() == -1, "nobody knows that of a folder");
        Check.that(odd.results().space == null, "or if one of them doesn't say it");
        for (Analysis a : new Analysis[]{both, part, odd}) a.close();
    }

    @Test
    public void aPlaceGoesAway() throws Exception {
        Place p = new Place("analysis"), card = new Place("analysis");
        p.fill("/", 2, 3, 2, 10);
        card.fill("/", 2, 3, 2, 10);
        Analysis a = analysis(p.spot("/"), card.spot("/"));
        IndexTest.await("both", () -> a.results().all.files == 2 * p.sum("/")[1]);
        a.leave(card.id());
        IndexTest.await("one", () -> a.results().all.files == p.sum("/")[1]);
        Check.same(SourceException.Kind.OFFLINE, SourceException.kind(a.lost().get(card.id())));
        Events.locked(p.id());
        IndexTest.await("nothing", () -> a.results().all.files == 0 && a.results().largest().length == 0);
        a.close();
    }

    /** Whatever happens, the numbers are those of what is there. */
    @Test(seconds = 120)
    public void anything() throws Exception {
        String[] names = {"a.jpg", "b.mp4", "c.zip", "d.txt", "e.iso", ".f.mp3", "g.xyz", "." + "h", Place.piece(1), Place.piece(2)};
        String[] folders = {"roms", "b", ".thorfiles", "trash", "c", "data", "new", Place.piece(1), Place.piece(2)};
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 25); seed++) {
            Random random = new Random(seed);
            Place p = new Place("analysis");
            p.folder("/roms/b").folder("/.thorfiles/trash/c").folder("/c");
            Analysis a = analysis(p.spot("/"));
            for (int step = 0; step < 150; step++) {
                List<String> all = p.folders("/");
                String in = all.get(random.nextInt(all.size())), to = FilePath.join(all.get(random.nextInt(all.size())), folders[random.nextInt(folders.length)]);
                switch (random.nextInt(6)) {
                    case 5:
                        if (in.equals("/")) break;
                        p.key(in, "vault.key");
                        Events.changed(p.id(), in);
                        break;
                    case 0:
                    case 1:
                        p.file(FilePath.join(in, names[random.nextInt(names.length)]), random.nextInt(1000));
                        Events.changed(p.id(), in);
                        break;
                    case 2:
                        if (all.size() > 60 || all.contains(to)) break;
                        p.folder(to);
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    case 3:
                        if (in.equals("/") || FilePath.isIn(in, to) || all.contains(to)) break;
                        p.move(in, to);
                        Events.changed(p.id(), FilePath.parent(in));
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    default:
                        Thread.sleep(random.nextInt(5));
                }
            }
            try {
                right(a, p);
            } catch (AssertionError e) {
                throw new AssertionError("seed " + seed, e);
            }
            a.close();
        }
    }

    /** Counts everything in the simplest way. */
    private static void right(Analysis a, Place p) throws Exception {
        long[] bytes = new long[Group.values().length], files = new long[bytes.length];
        long all = 0, many = 0, trash = 0, folders = 0;
        Map<String, Long> tops = new TreeMap<>();
        for (FileItem i : p.items("/")) {
            if (i.folder) {
                folders++;
                continue;
            }
            String top = "/" + i.path.split("/")[1];
            tops.merge(top, i.size, Long::sum);
            all += i.size;
            many++;
            if (Trash.holds(i.path)) {
                trash += i.size;
                continue;
            }
            boolean games = false;
            for (String f = FilePath.parent(i.path); f != null; f = FilePath.parent(f)) games |= FilePath.name(f).equals("roms");
            int g = Group.of(Kind.of(i), games).ordinal();
            bytes[g] += i.size;
            files[g]++;
        }
        long whole = 0, wholeFiles = 0;
        List<String> vaults = p.vaults();
        for (String v : vaults) {
            boolean deeper = false;
            for (String w : vaults) deeper |= !v.equals(w) && FilePath.isIn(w, v);
            if (deeper) continue;
            long[] in = p.sum(v);
            tops.merge("/" + v.split("/")[1], in[0], Long::sum);
            all += in[0];
            many += in[1];
            if (Trash.holds(v + "/")) {
                trash += in[0];
                continue;
            }
            whole += in[0];
            wholeFiles += in[1];
        }
        StringBuilder s = new StringBuilder("all " + all + " in " + many);
        for (Group g : Group.values()) if (files[g.ordinal()] > 0) s.append(", ").append(g).append(' ').append(bytes[g.ordinal()]).append(" in ").append(files[g.ordinal()]);
        if (whole + wholeFiles > 0) s.append(", whole ").append(whole).append(" in ").append(wholeFiles);
        String expected = s.toString(), count = ", folders " + folders;
        gives(expected + count, () -> words(a.results()).replaceAll(", trash \\d+ in \\d+", ""));
        Check.same(trash, a.results().trash.bytes);
        a.open(a.results().open.row < 0 ? a.results().open.row(0) : a.results().open.row);
        IndexTest.await("the top folder", () -> a.results().open.row >= 0);
        Map<String, Long> now = new TreeMap<>();
        Analysis.Folder f = a.results().open;
        for (int i = 0; i < f.size(); i++) {
            if (f.bytes(i) > 0) now.put(a.table.path(f.row(i)), f.bytes(i));
            Check.that(i == 0 || f.bytes(i - 1) >= f.bytes(i), "the largest first");
        }
        tops.values().removeIf(x -> x == 0);
        Check.same(tops.toString(), now.toString());
    }

    @Test
    public void withTheQueueOnTheDisk() throws Exception {
        File root = Check.folder();
        int many = Integer.getInteger("test.many", 5000);
        WalkerTest.fill(root, many);
        DeviceSource d = new DeviceSource("analysis-disk", "Disk", root, null);
        Sources.put(d);
        Ops ops = new Ops(null);
        long began = System.nanoTime();
        Analysis a = new Analysis(Collections.singletonList(new Spot(d, "/")), ops, () -> { });
        a.start();
        ends(a);
        long ms = (System.nanoTime() - began) / 1_000_000;
        IndexTest.await("the room", () -> a.results().space != null && a.results().space.total > 0);
        System.out.println("  " + many + " files: " + ms + " ms");
        Check.same(many * 100L, a.results().all.bytes);
        Job j = ops.trash(d.id(), Arrays.asList("/part 0/group 0/folder 0", "/part 1/group 0/folder 1", "/part 2/group 0/folder 2/file number 50.dat"));
        IndexTest.await("it is in the trash", () -> j.state().ended());
        // With a note for each folder that something comes from.
        gives((many - 51) * 100 + ", 54", () -> a.results().group(Group.OTHER).bytes + ", " + a.results().trash.files);
        Job back = ops.undo(j);
        IndexTest.await("it is back", () -> back.state().ended());
        gives(many * 100 + ", 0", () -> a.results().group(Group.OTHER).bytes + ", " + a.results().trash.files);
        a.close();
    }

    @Test(seconds = 120)
    public void aMillionFiles() throws Exception {
        Place p = new Place("analysis");
        p.madeDeep = 4;
        p.madeFolders = 12;
        p.madeFiles = 45;
        long began = System.nanoTime();
        Analysis a = new Analysis(Collections.singletonList(p.spot("/")), null, news::incrementAndGet);
        // The copies have tests of their own, and here all files would be copies.
        a.duplicates().close();
        a.start();
        ends(a);
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.that(a.results().all.files > 1_000_000, "a million files");
        began = System.nanoTime();
        a.open(a.results().open.row(0));
        IndexTest.await("the folder", () -> a.results().open.row >= 0);
        System.out.println("  " + a.results().all.files + " files: " + ms + " ms, and a folder in " + (System.nanoTime() - began) / 1_000_000 + " ms, " + news + " news");
        a.close();
    }
}
