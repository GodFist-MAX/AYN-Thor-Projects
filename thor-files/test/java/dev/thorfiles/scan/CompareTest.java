package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.LocalTimes;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Choice;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.scan.Compare.State;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

/** What is different between two folders, and what there is to do about it. */
public class CompareTest {
    private static final Set<State> ALL = EnumSet.allOf(State.class);

    private final Place a = new Place("compare", Can.WRITE, Can.SET_TIME), b = new Place("compare", Can.WRITE, Can.SET_TIME);
    private final AtomicInteger news = new AtomicInteger();

    private Compare compare(boolean content) throws Exception {
        return compare(a.spot("/"), b.spot("/"), true, content);
    }

    private Compare compare(Spot left, Spot right, boolean deep, boolean content) throws Exception {
        Compare c = new Compare(left, right, deep, content, null, news::incrementAndGet);
        c.start();
        ends(c);
        return c;
    }

    private static void ends(Compare c) throws Exception {
        IndexTest.await("it ends", () -> !c.results().runs);
    }

    /** What the results say, such as "/a: ONLY_LEFT b 100 in 1, SAME c". */
    private static String words(Compare c) {
        Compare.Results r = c.results();
        if (r.wrong != null) return r.wrong;
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < r.size(); i++) {
            if (r.isFolder(i)) {
                s.append(i == 0 ? "" : " ").append(c.table.path(r.left(i))).append(':');
                continue;
            }
            s.append(r.isFolder(i - 1) ? " " : ", ").append(r.state(i)).append(' ').append(c.table.name(r.id(i)));
            if (r.in(r.id(i)) != null) s.append(' ').append(r.in(r.id(i)));
        }
        return s.toString();
    }

    private static void says(String expected, Callable<String> now) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!now.call().equals(expected)) {
            if (System.nanoTime() > end) Check.same(expected, now.call());
            Thread.sleep(5);
        }
    }

    private static String sums(Compare c) {
        StringBuilder s = new StringBuilder();
        for (State x : State.values()) {
            int n = c.results().count(x);
            if (n > 0) s.append(s.length() == 0 ? "" : ", ").append(x).append(' ').append(n).append(": ").append(c.results().sum(x, false)).append(" | ").append(c.results().sum(x, true));
        }
        return s.toString();
    }

    @Test
    public void whatIsWhere() throws Exception {
        a.file("/file 10.txt", 10).file("/file 2.txt", 20, 50_000).file("/same.txt", 5, 7000).file("/only.txt", 3);
        b.file("/file 10.txt", 10, 900_000).file("/file 2.txt", 21, 60_000).file("/same.txt", 5, 7000).file("/Zoo.txt", 9);
        a.file("/Saves/old/1", 100).file("/Saves/old/deep/2", 200).file("/Saves/x", 1, 5000);
        b.file("/Saves/new/3", 300).file("/Saves/x", 2, 5000).folder("/both").file("/same/s", 1);
        a.folder("/both").file("/same/s", 1);
        Compare c = compare(false);
        says("/: NEWER_RIGHT file 2.txt, NEWER_LEFT file 10.txt, ONLY_LEFT only.txt, ONLY_RIGHT Zoo.txt"
                + " /Saves: ONLY_RIGHT new 300 in 1, ONLY_LEFT old 300 in 2, DIFFERENT x", () -> words(c));
        Check.same("ONLY_LEFT 2: 303 in 3 | 0 in 0, NEWER_LEFT 1: 10 in 1 | 10 in 1, DIFFERENT 1: 1 in 1 | 2 in 1, NEWER_RIGHT 1: 20 in 1 | 21 in 1,"
                + " ONLY_RIGHT 2: 0 in 0 | 309 in 2, SAME 2: 6 in 2 | 6 in 2", sums(c));
        Check.that(c.results().complete && c.results().apart, "all is known");
        c.show(EnumSet.of(State.SAME));
        says("/: SAME same.txt /same: SAME s", () -> words(c));
        c.show(ALL);
        says("/: NEWER_RIGHT file 2.txt, NEWER_LEFT file 10.txt, ONLY_LEFT only.txt, SAME same.txt, ONLY_RIGHT Zoo.txt"
                + " /same: SAME s /Saves: ONLY_RIGHT new 300 in 1, ONLY_LEFT old 300 in 2, DIFFERENT x", () -> words(c));
        Check.same(0, a.opened.size() + b.opened.size());
        c.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0);
    }

    @Test
    public void timesThatSayLittle() throws Exception {
        // Cards have steps of two seconds.
        a.file("/a", 1, 1_001_999).file("/b", 1, 1_002_001).file("/c", 1, 3_000_000).file("/unknown", 1, -1).file("/size", 2, -1);
        b.file("/a", 1, 1_000_000).file("/b", 1, 1_000_000).file("/c", 1, 3_002_000).file("/unknown", 1, 9_000_000).file("/size", 1, 9_000_000);
        Compare c = compare(false);
        says("/: NEWER_LEFT b, DIFFERENT size", () -> words(c));
        c.close();

        // A copy has the time when it was made, so that one says nothing. But if the original is newer than its copy, somebody has changed it.
        Place dav = new Place("compare", Can.WRITE, Can.FAR), zip = new Place("compare");
        for (Place p : Arrays.asList(dav, zip)) p.file("/a", 1, 5_123_000).file("/b", 1, 500_000).file("/c", 1, 3_000_000).file("/unknown", 2, 1).file("/size", 1, 9_000_000);
        a.file("/unknown", 1, 1);
        Compare d = compare(a.spot("/"), dav.spot("/"), true, false);
        says("/: NEWER_LEFT b, DIFFERENT size, DIFFERENT unknown", () -> words(d));
        Check.that(Compare.losesTimes(dav) && !Compare.losesTimes(a) && !Compare.losesTimes(zip), "only where somebody can write and can't set a time");
        d.close();
        Compare e = compare(dav.spot("/"), a.spot("/"), true, false);
        says("/: NEWER_RIGHT b, DIFFERENT size, DIFFERENT unknown", () -> words(e));
        e.close();
        Compare both = compare(dav.spot("/"), new Place("compare", Can.WRITE).file("/a", 1, 1).file("/b", 1, 9_000_000).spot("/"), true, false);
        both.show(EnumSet.of(State.SAME));
        says("/: SAME a, SAME b", () -> words(both));
        both.close();
        // Nobody can write into an archive, so its times are those of the files.
        Compare f = compare(a.spot("/"), zip.spot("/"), true, false);
        says("/: NEWER_RIGHT a, NEWER_LEFT b, DIFFERENT size, DIFFERENT unknown", () -> words(f));
        f.close();
    }

    /** Some servers only say in which minute a file was made. */
    @Test
    public void wholeMinutes() throws Exception {
        Place ftp = new Place("compare", Can.WRITE, Can.SET_TIME, Can.FAR);
        a.file("/a", 1, 60_000 * 50 + 37_123).file("/b", 1, 60_000 * 52).file("/c", 1, 60_000 * 50 + 37_123);
        ftp.file("/a", 1, 60_000 * 50).file("/b", 1, 60_000 * 50).file("/c", 1, 60_000 * 50 + 1000);
        Compare c = compare(a.spot("/"), ftp.spot("/"), true, false);
        says("/: NEWER_LEFT b, NEWER_LEFT c", () -> words(c));
        c.close();
    }

    /** A card with FAT32, in a place where the clock changes by an hour twice a year. */
    static Place card(String prefix) {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"));
        LocalTimes.start(new File(Check.folder(), "offsets"));
        Place p = new Place(prefix, Can.WRITE, Can.SET_TIME, Can.SPACE);
        p.space = new Space(10, 5, 0xFFFFFFFFL);
        return p;
    }

    static void home(TimeZone home) {
        TimeZone.setDefault(home);
        LocalTimes.start(new File(Check.folder(), "offsets"));
    }

    /** It can also be a file that was changed exactly an hour later. So nobody says that it is the same, or which one is newer, before he has looked into it. */
    @Test
    public void afterAClockChange() throws Exception {
        TimeZone home = TimeZone.getDefault();
        try {
            Place card = card("compare");
            long then = 1_790_000_001_000L, hour = 3_600_000;
            byte[] old = bytes(20, -1), other = bytes(20, 9);
            long[] apart = {hour, -hour, hour - 1999, 2000, hour / 2, 2 * hour, -24 * hour};
            // Each has a size of its own, so that the sum says which ones are in it.
            for (int i = 0; i < apart.length; i++) {
                a.file("/" + i, 10 + i, then, at -> old[(int) at]);
                card.file("/" + i, 10 + i, then + apart[i], at -> old[(int) at]);
            }
            a.file("/played on", 20, then, at -> old[(int) at]).file("/size", 1, then).file("/unknown", 20, -1);
            card.file("/played on", 20, then + hour, at -> other[(int) at]).file("/size", 2, then + hour).file("/unknown", 20, then);
            for (boolean turned : new boolean[]{false, true}) {
                Spot left = (turned ? card : a).spot("/"), right = (turned ? a : card).spot("/");
                String later = turned ? "NEWER_LEFT " : "NEWER_RIGHT ", earlier = turned ? "NEWER_RIGHT " : "NEWER_LEFT ";
                Compare c = compare(left, right, true, false);
                c.show(ALL);
                says("/: UNKNOWN 0, UNKNOWN 1, UNKNOWN 2, SAME 3, " + later + "4, " + later + "5, " + earlier + "6, UNKNOWN played on, DIFFERENT size, SAME unknown", () -> words(c));
                Compare.Results r = c.results();
                Check.same("The times are as far apart as after a change of the clock. Compare by content to see whether it is the same.", r.why(1));
                Check.that(r.complete && r.open == 4, "nobody reads them on his own");
                // None of the ways to copy puts something over such a file.
                Check.same("2 ways, 29 in 2 and 0, 2 over others, drops [], leaves 0", plan(c.copy(r, turned, null)));
                Check.same("1 ways, 16 in 1 and 0, 1 over others, drops [], leaves 0", plan(c.copy(r, !turned, null)));
                for (boolean toRight : new boolean[]{false, true}) {
                    int size = toRight == turned ? 2 : 1;
                    Check.same("4 ways, " + (45 + size) + " in 4 and 0, 4 over others, drops [], leaves 0 and 4 to look into", plan(c.mirror(r, toRight)));
                    // Only if the user has chosen just this one. Then the queue still asks him.
                    Check.same("1 ways, 10 in 1 and 0, 1 over others, drops [], leaves 0", plan(c.copy(r, toRight, id -> c.table.name(id).equals("0"))));
                }
                c.close();
                Compare d = compare(left, right, true, true);
                says("/: DIFFERENT played on, DIFFERENT size", () -> words(d));
                Check.same(8, d.results().count(State.SAME));
                d.close();
            }
            // Without such a card, an hour is an hour.
            b.file("/0", 10, then + hour);
            Compare c = compare(false);
            c.show(EnumSet.of(State.NEWER_RIGHT, State.UNKNOWN));
            says("/: NEWER_RIGHT 0", () -> words(c));
            c.close();
            // A server that only tells the minute.
            Place ftp = new Place("compare", Can.WRITE, Can.SET_TIME, Can.FAR);
            ftp.file("/0", 10, (then + 2 * hour) / 60_000 * 60_000).file("/1", 11, (then - hour) / 60_000 * 60_000);
            Compare d = compare(card.spot("/"), ftp.spot("/"), true, false);
            d.show(EnumSet.of(State.NEWER_RIGHT, State.UNKNOWN, State.SAME));
            says("/: UNKNOWN 0, SAME 1", () -> words(d));
            d.close();
        } finally {
            home(home);
        }
    }

    private static byte[] bytes(int many, int other) {
        byte[] b = new byte[many];
        new Random(5).nextBytes(b);
        if (other >= 0) b[other]++;
        return b;
    }

    @Test
    public void byContent() throws Exception {
        byte[] middle = bytes(300_000, -1), big = bytes(5 << 20, -1);
        a.file("/same", middle).file("/start", middle).file("/end", middle).file("/size", bytes(3, -1)).file("/big", big).file("/big 2", big);
        b.file("/same", middle).file("/start", bytes(300_000, 0)).file("/end", bytes(300_000, 299_999)).file("/size", bytes(4, -1)).file("/big", big).file("/big 2", bytes(big.length, big.length - 1));
        a.file("/empty", 0, 1).file("/short", bytes(10, -1)).file("/times", bytes(10, -1)).link("/link", "/short").link("/two links", "/short").link("/bad", "/nowhere");
        b.file("/empty", 0, 90_000_000).file("/short", bytes(10, 9)).file("/link", bytes(10, -1)).link("/two links", "/short").link("/bad", "/short");
        byte[] ten = bytes(10, -1);
        b.file("/times", 10, 90_000_000, at -> ten[(int) at]);
        Compare c = compare(true);
        String rest = "DIFFERENT big 2, DIFFERENT end, DIFFERENT short, DIFFERENT size, DIFFERENT start";
        says("/: UNKNOWN bad, " + rest + ", DIFFERENT two links", () -> words(c));
        c.show(EnumSet.of(State.SAME));
        says("/: SAME big, SAME empty, SAME link, SAME same, SAME times", () -> words(c));
        c.show(EnumSet.complementOf(EnumSet.of(State.SAME)));
        // Nothing is read again unless it has changed.
        int opened = a.opened.values().stream().mapToInt(i -> i).sum();
        b.file("/start", middle.length, 2_000_000, at -> middle[(int) at]).file("/new", 1);
        says("/: UNKNOWN bad, DIFFERENT big 2, DIFFERENT end, ONLY_RIGHT new, DIFFERENT short, DIFFERENT size, DIFFERENT two links", () -> words(c));
        Check.same(1, a.opened.values().stream().mapToInt(i -> i).sum() - opened);
        c.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0 && a.channels.get() + b.channels.get() == 0);
    }

    /** A file that is written twice in the same second has the same time both times. */
    @Test
    public void filesThatWereJustWritten() throws Exception {
        long now = IndexTest.freshSecond();
        byte[] old = bytes(10, -1), other = bytes(10, 9);
        for (Place p : new Place[]{a, b}) p.file("/left", old).file("/right", old).file("/old", old);
        a.file("/left", 10, now, at -> old[(int) at]);
        b.file("/right", 10, now, at -> old[(int) at]);
        Compare c = new Compare(a.spot("/"), b.spot("/"), true, true, null, news::incrementAndGet);
        c.show(EnumSet.allOf(State.class));
        c.start();
        Thread.sleep(400);
        a.file("/left", 10, now, at -> other[(int) at]);
        b.file("/right", 10, now, at -> other[(int) at]);
        says("/: NEWER_LEFT left, SAME old, NEWER_RIGHT right", () -> words(c));
        c.close();
    }

    /** What most storage takes for the same name belongs together, since a copy of one would take the place of the other. */
    @Test
    public void namesThatAreAlike() throws Exception {
        String composed = "/\u00c9t\u00e9.txt", apart = Normalizer.normalize(composed, Normalizer.Form.NFD);
        a.file("/Foo.txt", 1).file(composed, 1, 9_000_000).file("/BOTH", 1).file("/both", 2).file("/Docs/one", 1).file("/thing", 1).file("/ete.txt", 3);
        b.file("/foo.TXT", 2, 9_000_000).file(apart, 1).file("/both", 2).file("/docs/two", 1).file("/Thing/in", 1).file("/\u00e9t\u00e8.txt", 3);
        Compare c = compare(false);
        says("/: DIFFERENT thing, ONLY_LEFT BOTH, NEWER_LEFT \u00c9t\u00e9.txt, ONLY_LEFT ete.txt, ONLY_RIGHT \u00e9t\u00e8.txt, NEWER_RIGHT Foo.txt"
                + " /Docs: ONLY_LEFT one, ONLY_RIGHT two", () -> words(c));
        Check.same("One is a file, and the other one is a folder.", c.results().why(1));
        c.close();

        // A copy takes the place of the file that is there already, and doesn't lie next to it.
        File root = Check.folder();
        write(root, "left/Foo.txt", "new");
        write(root, "right/foo.TXT", "old");
        write(root, "left/Docs/one", "1");
        write(root, "right/docs/two", "2");
        new File(root, "right/foo.TXT").setLastModified(1_000_000);
        DeviceSource d = new DeviceSource("compare-names", "Disk", root, null);
        Sources.put(d);
        Ops ops = new Ops(null);
        Compare e = new Compare(new Spot(d, "/left"), new Spot(d, "/right"), true, false, ops, () -> { });
        e.start();
        says("/left: NEWER_LEFT Foo.txt /left/Docs: ONLY_LEFT one, ONLY_RIGHT two", () -> words(e));
        Compare.go(ops, e.copy(e.results(), true, null), () -> { });
        answers(ops);
        says("/left/Docs: ONLY_RIGHT two", () -> words(e));
        Check.same("docs docs/one docs/two foo.TXT", tree(new File(root, "right"), ""));
        Check.same("new", read(root, "right/foo.TXT"));
        Compare.go(ops, e.copy(e.results(), false, null), () -> { });
        answers(ops);
        says("", () -> words(e));
        Check.same("Docs Docs/one Docs/two Foo.txt", tree(new File(root, "left"), ""));
        e.close();
    }

    private static String tree(File folder, String in) {
        StringBuilder s = new StringBuilder();
        String[] all = folder.list();
        Arrays.sort(all);
        for (String n : all) {
            s.append(s.length() == 0 ? "" : " ").append(in).append(n);
            if (new File(folder, n).isDirectory()) s.append(' ').append(tree(new File(folder, n), in + n + "/"));
        }
        return s.toString();
    }

    private static String plan(Compare.Plan p) {
        return p.ways.size() + " ways, " + p.sum + " and " + p.folders + ", " + p.replaces + " over others, drops " + p.extra + ", leaves " + p.kept + (p.open == 0 ? "" : " and " + p.open + " to look into");
    }

    @Test
    public void whatThereIsToDo() throws Exception {
        a.file("/new", 5).file("/newer", 6, 9_000_000).file("/older", 7).file("/different", 8).file("/same", 9).file("/Folder/x/1", 10).file("/Folder/2", 20).folder("/empty").link("/link", "/new");
        b.file("/extra", 1).file("/newer", 3).file("/older", 4, 9_000_000).file("/different", 5).file("/same", 9).file("/Other/x/1", 30).file("/link", 2).file("/.hidden", 1);
        Compare c = compare(false);
        says("/: ONLY_LEFT empty 0 in 0, ONLY_LEFT Folder 30 in 2, ONLY_RIGHT Other 30 in 1, ONLY_RIGHT .hidden, DIFFERENT different, ONLY_RIGHT extra,"
                + " UNKNOWN link, ONLY_LEFT new, NEWER_LEFT newer, NEWER_RIGHT older", () -> words(c));
        Compare.Results r = c.results();
        Check.same("4 ways, 41 in 4 and 0, 1 over others, drops [], leaves 0", plan(c.copy(r, true, null)));
        Check.same("4 ways, 36 in 4 and 0, 1 over others, drops [], leaves 0", plan(c.copy(r, false, null)));
        // Only what was chosen, but then also what is older, different, or can't be compared.
        Set<Integer> chosen = new TreeSet<>();
        for (int i = 0; i < r.size(); i++) if (Arrays.asList("older", "different", "link", "Folder").contains(c.table.name(r.id(i)))) chosen.add(r.id(i));
        Check.same("4 ways, 54 in 5 and 0, 3 over others, drops [], leaves 0", plan(c.copy(r, true, chosen::contains)));
        Check.same("3 ways, 11 in 3 and 0, 3 over others, drops [], leaves 0", plan(c.copy(r, false, chosen::contains)));
        Check.same("6 ways, 56 in 6 and 0, 3 over others, drops [/Other, /.hidden, /extra], leaves 0 and 1 to look into", plan(c.mirror(r, true)));
        Check.same("6 ways, 44 in 6 and 0, 3 over others, drops [/empty, /Folder, /new], leaves 0 and 1 to look into", plan(c.mirror(r, false)));

        // Only what shows is copied, but one side is only like the other with everything.
        c.show(EnumSet.of(State.NEWER_LEFT, State.SAME));
        says("/: NEWER_LEFT newer, SAME same", () -> words(c));
        Check.same("1 ways, 6 in 1 and 0, 1 over others, drops [], leaves 0", plan(c.copy(c.results(), true, null)));
        Check.same("6 ways, 56 in 6 and 0, 3 over others, drops [/Other, /.hidden, /extra], leaves 0 and 1 to look into", plan(c.mirror(c.results(), true)));
        // Without hidden files, they stay as they are.
        c.hidden(false);
        IndexTest.await("it doesn't count", () -> c.results().count(State.ONLY_RIGHT) == 2);
        Check.same("6 ways, 56 in 6 and 0, 3 over others, drops [/Other, /extra], leaves 0 and 1 to look into", plan(c.mirror(c.results(), true)));
        // What is gone meanwhile isn't copied.
        Compare.Results old = c.results();
        a.remove("/newer").remove("/Folder");
        Events.changed(a.id(), "/");
        IndexTest.await("it is gone", () -> c.results().count(State.ONLY_LEFT) == 2);
        Check.same("4 ways, 20 in 3 and 0, 2 over others, drops [/Other, /extra], leaves 0 and 1 to look into", plan(c.mirror(old, true)));
        c.close();
    }

    @Test
    public void onlyTheTopLevel() throws Exception {
        a.file("/both/only", 5).file("/mine/x", 5).file("/a", 1).file("/b", 1);
        b.file("/both/other", 5).file("/yours/vault.key", Place.KEY).file("/b", 1);
        Compare c = compare(a.spot("/"), b.spot("/"), false, false);
        says("/: ONLY_LEFT mine, ONLY_RIGHT yours, ONLY_LEFT a", () -> words(c));
        Check.same("[/]", a.looks.keySet().toString());
        Check.same("2 ways, 1 in 1 and 1, 0 over others, drops [], leaves 1", plan(c.mirror(c.results(), true)));
        Check.that(c.results().complete, "nobody wants more");
        c.close();
    }

    /** A vault only works as a whole. So nothing in it is ever mixed with another one, copied over it or deleted. */
    @Test
    public void vaultsStayWhole() throws Exception {
        for (Place p : Arrays.asList(a, b)) p.file("/Safe/vault.key", Place.KEY).file("/Safe/d/1", 10).file("/Mixed/d/1", 10).file("/Other/vault.key", Place.KEY).file("/x", 1);
        a.file("/Safe/d/2", 99, 9_000_000).file("/Mixed/vault.key", Place.KEY).file("/New/in/vault.key", Place.KEY).file("/New/in/d/1", 50);
        b.file("/Old/in/vault.key", Place.KEY).file("/Old/2", 3).file("/Gone/vault.key", Place.KEY).file("/Plain/1", 1);
        Compare c = compare(true);
        says("/: ONLY_RIGHT Gone 168 in 1, DIFFERENT Mixed 178 in 2, ONLY_LEFT New 218 in 2, ONLY_RIGHT Old 171 in 2, UNKNOWN Other 168 in 1, ONLY_RIGHT Plain 1 in 1,"
                + " DIFFERENT Safe 277 in 3", () -> words(c));
        Compare.Results r = c.results();
        Check.that(r.why(2).startsWith("This folder belongs to a vault.") && r.why(5).equals(r.why(2)) && r.why(3) == null, r.why(2));
        Check.same("[/x]", a.opened.keySet().toString());
        Check.same("[/x]", b.opened.keySet().toString());
        // A whole one that isn't there yet can be copied.
        Check.same("1 ways, 218 in 2 and 0, 0 over others, drops [], leaves 0", plan(c.copy(r, true, null)));
        Check.same("1 ways, 218 in 2 and 0, 0 over others, drops [], leaves 3", plan(c.copy(r, true, row -> true)));
        Check.same("1 ways, 218 in 2 and 0, 0 over others, drops [/Plain], leaves 5", plan(c.mirror(r, true)));
        c.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0);

        for (String part : new String[]{"/Safe", "/Safe/d"}) {
            Compare in = compare(a.spot("/x y"), b.spot(part), true, true);
            a.folder("/x y");
            in.again();
            says("The right folder belongs to a vault. Its files only work together, so they can't be compared one by one.", () -> words(in));
            Check.that(!in.results().complete && in.results().size() == 0 && !in.results().runs, "there is nothing to do");
            in.close();
        }
        Compare safes = compare(a.spot("/Safe"), b.spot("/Safe"), true, true);
        says("The left folder belongs to a vault. Its files only work together, so they can't be compared one by one.", () -> words(safes));
        // Without its key, it is a folder like others.
        for (Place p : Arrays.asList(a, b)) {
            p.key("/Safe", "vault.key");
            Events.changed(p.id(), "/Safe");
        }
        says("/Safe/d: ONLY_LEFT 2", () -> words(safes));
        safes.close();
        Check.that(!a.opened.containsKey("/Safe/vault.key") && !b.opened.containsKey("/Old/2"), "nobody has read the others: " + a.opened + b.opened);
    }

    /** While somebody copies a vault, one side has pieces without a key. They stay as they are as well. */
    @Test
    public void halfAVault() throws Exception {
        String one = "/data/" + Place.piece(1), two = "/data/" + Place.piece(2);
        a.file("/Safe/vault.key", Place.KEY).file("/Safe" + one + "/1", 10).file("/Half" + one + "/1", 10).file("/Half/x", 1).file("/Next" + one + "/1", 10);
        b.file("/Safe" + one + "/1", 10).file("/Half" + one + "/1", 10).file("/Half" + two + "/2", 20).file("/Half/y", 1).file("/Old/new/" + Place.piece(3), 5);
        for (Place p : Arrays.asList(a, b)) p.file("/Both" + one + "/1", 10).file("/Both/z", 1);
        Compare c = compare(true);
        says("/: ONLY_LEFT Next 10 in 1, ONLY_RIGHT Old 5 in 1, DIFFERENT Safe 178 in 2 /Both: UNKNOWN data 10 in 1 /Half: DIFFERENT data 10 in 1, ONLY_LEFT x, ONLY_RIGHT y", () -> words(c));
        Compare.Results r = c.results();
        Check.same("2 ways, 11 in 2 and 0, 0 over others, drops [], leaves 3", plan(c.copy(r, true, row -> true)));
        Check.same("2 ways, 6 in 2 and 0, 0 over others, drops [], leaves 3", plan(c.copy(r, false, row -> true)));
        Check.same("2 ways, 11 in 2 and 0, 0 over others, drops [/Half/y], leaves 4", plan(c.mirror(r, true)));
        Check.same("2 ways, 6 in 2 and 0, 0 over others, drops [/Half/x], leaves 4", plan(c.mirror(r, false)));
        Check.that(!(a.opened + "" + b.opened).contains(Place.piece(1)), "nobody reads the pieces");
        c.close();

        Compare in = compare(a.spot("/Half/data"), b.spot("/Half"), true, true);
        says("The left folder belongs to a vault. Its files only work together, so they can't be compared one by one.", () -> words(in));
        in.close();
    }

    @Test
    public void foldersThatNobodyCanRead() throws Exception {
        a.file("/Both/1", 1).file("/Mine/1", 1).file("/Deep/in/1", 1).file("/x", 1);
        b.file("/Both/1", 1).file("/Both/2", 1).file("/Yours/1", 1).file("/x", 2);
        a.denied.addAll(Arrays.asList("/Both", "/Mine", "/Deep/in"));
        b.denied.add("/Yours");
        Compare c = compare(false);
        says("/: UNKNOWN Both 0 in 0, ONLY_LEFT Deep 0 in 0, UNKNOWN Mine 0 in 0, UNKNOWN Yours 0 in 0, DIFFERENT x", () -> words(c));
        Check.same("The left folder can't be read.", c.results().why(1));
        Check.same("The left folder can't be read.", c.results().why(3));
        Check.same("The right folder can't be read.", c.results().why(4));
        Check.same("2 ways, 1 in 1 and 0, 1 over others, drops [], leaves 3", plan(c.mirror(c.results(), true)));
        Check.same("1 ways, 2 in 1 and 0, 1 over others, drops [], leaves 4", plan(c.mirror(c.results(), false)));
        Check.same("1 ways, 2 in 1 and 0, 1 over others, drops [], leaves 2", plan(c.copy(c.results(), false, row -> true)));
        a.denied.clear();
        Events.changed(a.id(), "/Both");
        IndexTest.await("it can be read now", () -> words(c).contains("/Both: ONLY_RIGHT 2"));
        c.close();

        // By content, there can also be files that nobody can read.
        b.file("/x", 1).file("/y", 1);
        a.file("/y", 1);
        a.denied.add("/x");
        Compare d = compare(a.spot("/"), b.spot("/"), false, true);
        says("/: ONLY_LEFT Deep, ONLY_LEFT Mine, ONLY_RIGHT Yours, UNKNOWN x", () -> words(d));
        Check.same("It can't be read.", d.results().why(4));
        a.denied.clear();
        d.again();
        IndexTest.await("it is the same now", () -> d.results().count(State.SAME) == 2);
        d.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0 && a.channels.get() + b.channels.get() == 0);
    }

    @Test
    public void foldersInEachOther() throws Exception {
        a.file("/in/1", 1).file("/in/old/1", 1).file("/in/old/2", 2).file("/in/3", 3);
        Compare c = compare(a.spot("/in"), a.spot("/in/old"), true, false);
        says("/in: ONLY_LEFT old 3 in 2, ONLY_RIGHT 2, ONLY_LEFT 3", () -> words(c));
        Check.that(!c.results().apart && c.results().complete, "nothing can be copied into itself");
        c.close();
        Compare turned = compare(a.spot("/in/old"), a.spot("/in"), true, false);
        says("/in/old: ONLY_RIGHT old 3 in 2, ONLY_LEFT 2, ONLY_RIGHT 3", () -> words(turned));
        Check.that(!turned.results().apart, "nor the other way round");
        turned.close();
        Compare same = compare(a.spot("/in"), a.spot("/in"), true, true);
        says("Both sides are the same folder.", () -> words(same));
        Check.that(!same.results().complete && !same.results().runs && a.opened.isEmpty(), "nobody reads them");
        same.close();
        Compare next = compare(a.spot("/in/old"), a.spot("/in/older"), true, false);
        says("The right folder isn't there.", () -> words(next));
        a.folder("/in/older");
        Events.changed(a.id(), "/in");
        says("/in/old: ONLY_LEFT 1, ONLY_LEFT 2", () -> words(next));
        a.remove("/in/old");
        Events.changed(a.id(), "/in");
        says("The left folder isn't there.", () -> words(next));
        Check.that(next.results().apart, "these don't lie in each other");
        next.close();

        // The same one, seen from two places.
        File root = Check.folder();
        new File(root, "a/b").mkdirs();
        DeviceSource all = new DeviceSource("compare-all", "All", root, null), part = new DeviceSource("compare-part", "Part", new File(root, "a"), null);
        Sources.put(all);
        Sources.put(part);
        Compare twice = compare(new Spot(all, "/a/b"), new Spot(part, "/b"), true, false);
        says("Both sides are the same folder.", () -> words(twice));
        twice.close();
    }

    /** What it says on the way is right as well, only not complete. Nothing is missing because nobody has looked there yet. */
    @Test
    public void growsAndEndsRight() throws Exception {
        for (Place p : Arrays.asList(a, b)) p.fill("/", 3, 4, 4, 10);
        for (int i = 0; i < 4; i++) {
            a.file("/folder " + i + "/mine", 1).remove("/folder " + i + "/folder 1/folder 2/file 0.dat");
            b.file("/folder " + i + "/folder 2/file 1.dat", 11).remove("/folder " + i + "/folder 0/folder 1");
        }
        a.delay = 10;
        b.delay = 20;
        Compare c = new Compare(a.spot("/"), b.spot("/"), true, false, null, news::incrementAndGet);
        c.start();
        Map<String, String> all = new TreeMap<>();
        int steps = 0, last = 0;
        for (boolean runs = true; runs; Thread.sleep(1)) {
            Compare.Results r = c.results();
            runs = r.runs;
            Check.that(runs || r.complete, "it only ends with everything");
            for (int i = 0; i < r.size(); i++) if (!r.isFolder(i)) all.merge(c.table.path(r.id(i)), r.state(i).name(), (x, y) -> x.equals(y) ? x : x + " and then " + y);
            if (r.size() > last) steps++;
            last = r.size();
        }
        Check.that(steps > 1, steps + " steps");
        Check.that(news.get() < 20, news + " news");
        Map<String, String> expected = new TreeMap<>();
        for (int i = 0; i < 4; i++) {
            expected.put("/folder " + i + "/mine", "ONLY_LEFT");
            expected.put("/folder " + i + "/folder 1/folder 2/file 0.dat", "ONLY_RIGHT");
            expected.put("/folder " + i + "/folder 2/file 1.dat", "DIFFERENT");
            expected.put("/folder " + i + "/folder 0/folder 1", "ONLY_LEFT");
        }
        Check.same(expected.toString(), all.toString());
        c.close();
    }

    /** A server isn't asked for anything before somebody says so. */
    @Test
    public void farPlacesWait() throws Exception {
        Place far = new Place("compare", Can.FAR, Can.WRITE, Can.SET_TIME, Can.WATCH);
        a.file("/1", bytes(10, -1)).file("/2", bytes(10, -1));
        far.file("/1", bytes(10, -1)).file("/2", bytes(10, 1));
        Compare c = new Compare(a.spot("/"), far.spot("/"), true, true, null, news::incrementAndGet);
        c.show(ALL);
        c.hidden(true);
        Events.changed(far.id(), "/");
        c.rest(true);
        c.rest(false);
        Thread.sleep(600);
        Check.that(far.looks() == 0 && a.looks() == 0 && !c.isStarted(), "nobody has asked");
        c.start();
        says("/: SAME 1, DIFFERENT 2", () -> words(c));
        Check.that(far.most.get() <= 2, far.most + " at once");
        // Nobody looks again by himself when the user comes back, or looks at the lines.
        int looks = far.looks();
        c.rest(true);
        c.rest(false);
        c.watch(c.results(), 0, 3);
        Thread.sleep(600);
        Check.same(looks, far.looks());
        Check.same(0, far.watched().size());
        c.close();
    }

    @Test
    public void placesThatGoAway() throws Exception {
        for (Place p : Arrays.asList(a, b)) p.fill("/", 2, 4, 4, 10);
        b.file("/more", 5);
        Compare c = compare(false);
        says("/: ONLY_RIGHT more", () -> words(c));
        b.closed = SourceException.Kind.OFFLINE;
        c.again();
        IndexTest.await("what isn't there may only not be seen", () -> c.lost().containsKey(b.id()) && !c.results().runs && !c.results().complete);
        says("/: ONLY_RIGHT more", () -> words(c));
        b.closed = null;
        b.file("/more 2", 5);
        c.again();
        says("/: ONLY_RIGHT more, ONLY_RIGHT more 2", () -> words(c));
        ends(c);
        IndexTest.await("it is complete", () -> c.results().complete && c.lost().isEmpty());
        // Somebody takes the card out.
        c.leave(b.id());
        IndexTest.await("nothing is left", () -> c.results().size() == 0 && !c.results().complete);
        Check.same(SourceException.Kind.OFFLINE, SourceException.kind(c.lost().get(b.id())));
        IndexTest.await("the others don't hold it", () -> b.busy.get() == 0);
        c.close();

        for (Runnable end : new Runnable[]{() -> Events.locked(b.id()), () -> Events.forget(b.id(), "/")}) {
            Compare d = compare(false);
            IndexTest.await("something", () -> d.results().size() > 0);
            end.run();
            IndexTest.await("nothing", () -> d.results().size() == 0);
            Check.that(d.table.gone() > 20, "the names are on their way out");
            d.close();
        }
    }

    /** In the middle of reading, one of the two places goes away. */
    @Test
    public void goneWhileItReads() throws Exception {
        byte[] same = bytes(500_000, -1);
        for (Place p : Arrays.asList(a, b)) for (int i = 0; i < 50; i++) p.file("/" + i, same);
        b.hangs.addAll(Arrays.asList("/3", "/4", "/5", "/6"));
        Compare c = new Compare(a.spot("/"), b.spot("/"), true, true, null, news::incrementAndGet);
        c.show(ALL);
        c.start();
        IndexTest.await("somebody reads", () -> b.channels.get() > 2);
        int asked = a.asked.get() + b.asked.get();
        b.closed = SourceException.Kind.OFFLINE;
        b.hangs.clear();
        IndexTest.await("it knows which one it was", () -> c.lost().containsKey(b.id()) && !c.lost().containsKey(a.id()));
        ends(c);
        Thread.sleep(600);
        Check.that(a.asked.get() + b.asked.get() - asked < 40, "nobody tries all the others: " + (a.asked.get() + b.asked.get() - asked));
        Check.that(!c.results().complete && c.results().count(State.OPEN) > 0, "some are left");
        b.closed = null;
        c.again();
        IndexTest.await("all are the same", () -> c.results().count(State.SAME) == 50 && c.results().complete);

        // A file that grows while somebody reads it.
        b.hangs.add("/7");
        b.file("/7", 500_000, 2_000_000, at -> same[(int) at]);
        Events.changed(b.id(), "/");
        IndexTest.await("somebody reads", () -> b.channels.get() > 0);
        b.file("/7", 500_001, 3_000_000);
        b.hangs.clear();
        IndexTest.await("the new one counts", () -> c.results().count(State.NEWER_RIGHT) == 1 && c.results().count(State.SAME) == 49 && c.results().complete);
        c.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0 && a.channels.get() + b.channels.get() == 0);
    }

    @Test
    public void stopsAtOnce() throws Exception {
        byte[] same = bytes(500_000, -1);
        for (Place p : Arrays.asList(a, b)) for (int i = 0; i < 50; i++) p.file("/" + i, same);
        b.hangs.addAll(Arrays.asList("/3", "/4", "/5", "/6"));
        Compare c = new Compare(a.spot("/"), b.spot("/"), true, true, null, news::incrementAndGet);
        c.start();
        IndexTest.await("somebody reads", () -> b.channels.get() > 2);
        // In the background it gives everything back, and goes on later.
        long began = System.nanoTime();
        c.rest(true);
        IndexTest.await("it rests", () -> a.busy.get() + b.busy.get() == 0 && a.channels.get() + b.channels.get() == 0);
        Check.that(System.nanoTime() - began < 300_000_000L, "that is quick");
        int read = b.bytesRead.get();
        Thread.sleep(300);
        Check.same(read, b.bytesRead.get());
        c.rest(false);
        IndexTest.await("somebody reads", () -> b.channels.get() > 2);
        began = System.nanoTime();
        c.close();
        IndexTest.await("all is given back", () -> a.busy.get() + b.busy.get() == 0 && a.channels.get() + b.channels.get() == 0);
        Check.that(System.nanoTime() - began < 300_000_000L, "that is quick as well");
    }

    /** Huge files take long. Until all small ones are known, they don't take all threads. */
    @Test
    public void hugeFilesComeLast() throws Exception {
        for (Place p : Arrays.asList(a, b)) {
            p.delay = 20;
            for (int i = 0; i < 5; i++) p.file("/huge " + i, 40 << 20).hangs.add("/huge " + i);
            for (int i = 0; i < 30; i++) p.file("/folder " + i + "/x", 10);
        }
        Compare c = new Compare(a.spot("/"), b.spot("/"), true, true, null, news::incrementAndGet);
        c.start();
        IndexTest.await("the small ones", () -> c.results().count(State.SAME) == 30);
        Check.that(c.results().runs && c.results().left > 150 << 20, "the huge ones are left: " + c.results().left);
        for (Place p : Arrays.asList(a, b)) p.hangs.clear();
        IndexTest.await("all", () -> c.results().count(State.SAME) == 35 && c.results().left == 0);
        Check.same(5 * (40L << 20) + 300, c.results().read);
        c.close();
    }

    /** Whatever happens on both sides, in the end it says what there is. */
    @Test(seconds = 120)
    public void anything() throws Exception {
        String[] names = {"a", "A", "b.txt", "B.txt", "c", ".h", ".thorfiles", "data", "Data", "new", Place.piece(1), Place.piece(2)};
        for (int seed = 0; seed < Integer.getInteger("test.seeds", 25); seed++) {
            Random random = new Random(seed);
            boolean content = random.nextBoolean(), hidden = random.nextBoolean();
            Place l = new Place("compare", Can.WRITE, Can.SET_TIME), r = new Place("compare", Can.WRITE, Can.SET_TIME);
            Compare c = new Compare(l.spot("/"), r.spot("/"), true, content, null, news::incrementAndGet);
            c.show(ALL);
            c.hidden(hidden);
            long clock = 1_000_000;
            for (int step = 0; step < 200; step++) {
                if (step == 60) c.start();
                if (step == 130) right(seed, c, l, r, content, hidden);
                Place p = random.nextBoolean() ? l : r;
                List<String> all = p.folders("/");
                String in = all.get(random.nextInt(all.size())), to = FilePath.join(all.get(random.nextInt(all.size())), names[random.nextInt(names.length)]);
                boolean there = p.stat(to, Stop.NEVER) != null;
                switch (random.nextInt(8)) {
                    case 0:
                        if (in.equals("/") || random.nextInt(3) > 0) break;
                        p.key(in, "vault.key");
                        Events.changed(p.id(), in);
                        break;
                    case 1:
                        if (there || all.size() > 40) break;
                        p.folder(to);
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    case 2:
                        if (in.equals("/") || there || FilePath.isIn(in, to) || p.denied.stream().anyMatch(d -> FilePath.isIn(in, d))) break;
                        p.move(in, to);
                        Events.changed(p.id(), FilePath.parent(in));
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    case 3:
                        if (!there || all.contains(to) && random.nextInt(3) > 0) break;
                        p.remove(to);
                        p.denied.removeIf(d -> FilePath.isIn(to, d));
                        Events.changed(p.id(), FilePath.parent(to));
                        break;
                    case 4:
                        if (in.equals("/") || random.nextInt(4) > 0) break;
                        if (!p.denied.remove(in)) p.denied.add(in);
                        Events.changed(p.id(), in);
                        break;
                    case 5:
                        Thread.sleep(random.nextInt(4));
                        break;
                    default:
                        if (all.contains(to)) break;
                        // With the content, each change has a time of its own, because otherwise nobody could see it.
                        long time = content ? clock += 700 : 1_000_000 + 1500 * random.nextInt(4);
                        byte fill = (byte) random.nextInt(2);
                        p.file(to, random.nextInt(3), time, at -> fill);
                        Events.changed(p.id(), FilePath.parent(to));
                }
            }
            right(seed, c, l, r, content, hidden);
            c.close();
        }
    }

    private static void right(int seed, Compare c, Place l, Place r, boolean content, boolean hidden) throws Exception {
        Set<String> expected = new TreeSet<>();
        naive(l, r, "/", "/", content, hidden, expected);
        try {
            says(expected.toString(), () -> lines(c));
            IndexTest.await("it is complete", () -> c.results().complete);
            Check.same(expected.toString(), lines(c));
        } catch (AssertionError e) {
            throw new AssertionError("seed " + seed, e);
        }
    }

    private static String lines(Compare c) {
        Compare.Results r = c.results();
        Set<String> all = new TreeSet<>();
        int[] many = new int[State.values().length];
        for (int i = 0; i < r.size(); i++) {
            if (r.isFolder(i)) continue;
            String s = r.state(i).toString();
            for (int row : new int[]{r.left(i), r.right(i)}) s += " " + (row == FileTable.NONE ? "-" : c.table.path(row) + (r.in(row) == null || c.table.is(row, FileTable.CLOSED) ? "" : " " + r.in(row)));
            Check.that(all.add(s), "once only: " + s);
            many[r.state(i).ordinal()]++;
        }
        for (State s : State.values()) Check.same(many[s.ordinal()], r.count(s));
        return all.toString();
    }

    /** The same in the simplest way. */
    private static void naive(Place l, Place r, String left, String right, boolean content, boolean hidden, Set<String> out) throws Exception {
        List<FileItem> mine = items(l, left, hidden), yours = items(r, right, hidden);
        for (int pass = 0; pass < 2; pass++) {
            for (FileItem a : new ArrayList<>(mine)) {
                for (FileItem b : new ArrayList<>(yours)) {
                    if (!mine.contains(a) || !(pass == 0 ? a.name.equals(b.name) : a.name.equalsIgnoreCase(b.name))) continue;
                    mine.remove(a);
                    yours.remove(b);
                    both(l, r, a, b, content, hidden, out);
                }
            }
        }
        for (FileItem a : mine) out.add((l.denied.contains(a.path) ? "UNKNOWN " : "ONLY_LEFT ") + words(l, a) + " -");
        for (FileItem b : yours) out.add((r.denied.contains(b.path) ? "UNKNOWN - " : "ONLY_RIGHT - ") + words(r, b));
    }

    private static List<FileItem> items(Place p, String folder, boolean hidden) throws Exception {
        List<FileItem> all = new ArrayList<>();
        p.list(folder, i -> {
            if ((hidden || !i.hidden()) && !(i.folder && i.name.equals(".thorfiles"))) all.add(i);
        }, Stop.NEVER);
        return all;
    }

    private static String words(Place p, FileItem i) {
        long[] sum = p.sum(i.path);
        return i.path + (i.folder && !p.denied.contains(i.path) ? " " + sum[0] + " in " + sum[1] : "");
    }

    private static void both(Place l, Place r, FileItem a, FileItem b, boolean content, boolean hidden, Set<String> out) throws Exception {
        State is;
        boolean deep = a.folder && b.folder;
        if (deep && (l.denied.contains(a.path) || r.denied.contains(b.path))) {
            is = State.UNKNOWN;
        } else if (deep && (l.vaults().contains(a.path) || r.vaults().contains(b.path))) {
            is = l.vaults().contains(a.path) && r.vaults().contains(b.path) && Arrays.equals(l.sum(a.path), r.sum(b.path)) ? State.UNKNOWN : State.DIFFERENT;
        } else if (deep) {
            naive(l, r, a.path, b.path, content, hidden, out);
            return;
        } else if (a.folder || b.folder) {
            is = State.DIFFERENT;
        } else if (a.size == b.size && (content ? l.read(a.path).equals(r.read(b.path)) : Math.abs(a.modified - b.modified) <= 2000)) {
            is = State.SAME;
        } else {
            is = Math.abs(a.modified - b.modified) <= 2000 ? State.DIFFERENT : a.modified > b.modified ? State.NEWER_LEFT : State.NEWER_RIGHT;
        }
        out.add(is + " " + words(l, a) + " " + words(r, b));
    }

    /** Copies what is missing, makes one side like the other, and then both are the same. */
    @Test(seconds = 300)
    public void withTheQueueOnTheDisk() throws Exception {
        File root = Check.folder();
        int many = Integer.getInteger("test.many", 5000);
        WalkerTest.fill(new File(root, "left"), many);
        DeviceSource d = new DeviceSource("compare-disk", "Disk", root, null);
        Sources.put(d);
        Ops ops = new Ops(null);
        new File(root, "right").mkdir();
        ends(ops.copy(d.id(), Arrays.asList("/left/part 0", "/left/part 1"), d.id(), "/right"));
        write(root, "right/part 0/group 0/folder 0/extra", "no");
        write(root, "right/more/and/more", "no");
        write(root, "left/part 0/group 0/folder 0/file number 0.dat", "changed");
        write(root, "right/part 1/group 0/folder 1/file number 25.dat", "changed on the right");
        for (String f : new String[]{"left/part 0/group 0/folder 0/file number 0.dat", "right/part 1/group 0/folder 1/file number 25.dat"}) new File(root, f).setLastModified(System.currentTimeMillis() + 10_000);

        long began = System.nanoTime();
        Compare c = new Compare(new Spot(d, "/left"), new Spot(d, "/right"), true, false, ops, news::incrementAndGet);
        c.start();
        ends(c);
        System.out.println("  " + many + " and " + c.results().count(State.SAME) + " files: " + (System.nanoTime() - began) / 1_000_000 + " ms");
        Check.same("1, 1", c.results().count(State.NEWER_LEFT) + ", " + c.results().count(State.NEWER_RIGHT));
        Compare.Plan missing = c.copy(c.results(), true, null);
        Check.same(1, missing.replaces);
        Compare.go(ops, missing, () -> Check.that(false, "nothing is too much"));
        answers(ops);
        IndexTest.await("only what is too much", () -> c.results().count(State.ONLY_LEFT) + c.results().count(State.NEWER_LEFT) == 0 && c.results().complete);
        Check.same("2, 1", c.results().count(State.ONLY_RIGHT) + ", " + c.results().count(State.NEWER_RIGHT));
        Check.same("changed", read(root, "right/part 0/group 0/folder 0/file number 0.dat"));

        Compare.Plan rest = c.mirror(c.results(), true);
        Check.same("1 ways, 100 in 1 and 0, 1 over others, drops [/right/more, /right/part 0/group 0/folder 0/extra], leaves 0", plan(rest));
        Compare.go(ops, rest, () -> Check.that(false, "everything was copied"));
        answers(ops);
        IndexTest.await("both are the same", () -> c.results().complete && c.results().count(State.SAME) == many && c.results().size() == 0);
        Check.that(!new File(root, "right/more").exists() && new File(root, ".thorfiles/trash").list().length > 0, "it is in the trash");
        c.close();

        began = System.nanoTime();
        Compare deep = new Compare(new Spot(d, "/left"), new Spot(d, "/right"), true, true, ops, news::incrementAndGet);
        deep.start();
        ends(deep);
        IndexTest.await("the same inside as well", () -> deep.results().complete && deep.results().count(State.SAME) == many && deep.results().size() == 0);
        System.out.println("  by content: " + (System.nanoTime() - began) / 1_000_000 + " ms");
        deep.close();
    }

    /** If anything can't be copied, what is too much stays where it is. */
    @Test
    public void nothingGoesBeforeAllIsCopied() throws Exception {
        File root = Check.folder();
        write(root, "left/a", "a");
        write(root, "left/b", "b");
        write(root, "right/c", "c");
        DeviceSource d = new DeviceSource("compare-half", "Disk", root, null);
        Sources.put(d);
        Ops ops = new Ops(null);
        Compare c = compare(new Spot(d, "/left"), new Spot(d, "/right"), true, false);
        says("/left: ONLY_LEFT a, ONLY_LEFT b, ONLY_RIGHT c", () -> words(c));
        Compare.Plan p = c.mirror(c.results(), true);
        Files.delete(new File(root, "left/b").toPath());
        AtomicInteger kept = new AtomicInteger();
        Compare.go(ops, p, kept::incrementAndGet);
        IndexTest.await("it says so", () -> {
            answer(ops, Choice.SKIP);
            return kept.get() == 1;
        });
        Check.that(new File(root, "right/c").exists() && new File(root, "right/a").exists(), "it is still there");
        // With nothing to copy, it goes at once.
        c.again();
        says("/left: ONLY_RIGHT c", () -> words(c));
        Compare.go(ops, c.mirror(c.results(), true), kept::incrementAndGet);
        IndexTest.await("it is gone", () -> !new File(root, "right/c").exists());
        Check.same(1, kept.get());
        c.close();
    }

    private static void write(File root, String path, String text) throws Exception {
        File f = new File(root, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File root, String path) throws Exception {
        return new String(Files.readAllBytes(new File(root, path).toPath()), StandardCharsets.UTF_8);
    }

    private static void ends(Job j) throws Exception {
        IndexTest.await("the job ends", 100, () -> j.state().ended());
    }

    private static void answer(Ops ops, Choice c) {
        for (Job j : ops.jobs()) if (j.question() != null) j.answer(j.question(), c, true);
    }

    /** Waits for all jobs, and lets them replace what is there. */
    private static void answers(Ops ops) throws Exception {
        IndexTest.await("the jobs end", 100, () -> {
            answer(ops, Choice.REPLACE);
            for (Job j : ops.jobs()) if (!j.state().ended()) return false;
            return true;
        });
    }

    /** Half a million files on each side. */
    @Test(seconds = 120)
    public void manyFiles() throws Exception {
        for (Place p : Arrays.asList(a, b)) {
            p.madeDeep = 4;
            p.madeFolders = 12;
            p.madeFiles = 22;
            p.made = path -> at -> (byte) 0;
        }
        for (boolean content : new boolean[]{false, true}) {
            news.set(0);
            long began = System.nanoTime();
            Compare c = new Compare(a.spot("/"), b.spot("/"), true, content, null, news::incrementAndGet);
            c.start();
            ends(c);
            long ms = (System.nanoTime() - began) / 1_000_000;
            Check.that(c.results().count(State.SAME) > 490_000 && c.results().complete, "all are the same");
            Runtime.getRuntime().gc();
            long used = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) >> 20;
            began = System.nanoTime();
            c.show(ALL);
            IndexTest.await("they all show", () -> c.results().size() > 490_000);
            System.out.println("  2 x " + c.results().count(State.SAME) + " files" + (content ? " by content: " : ": ") + ms + " ms, " + used + " MB in use, "
                    + news + " news, and all in lines in " + (System.nanoTime() - began) / 1_000_000 + " ms");
            c.close();
        }
    }
}
