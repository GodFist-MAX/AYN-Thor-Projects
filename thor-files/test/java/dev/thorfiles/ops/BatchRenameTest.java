package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

public final class BatchRenameTest {
    private static final long TIME = LocalDateTime.of(2026, 7, 4, 18, 5, 9).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();

    private static FileItem file(String path) {
        return FileItem.file(path, 10, TIME);
    }

    private static FileItem folder(String path) {
        return FileItem.folder(path, TIME);
    }

    private static List<FileItem> files(String... names) {
        List<FileItem> all = new ArrayList<>();
        for (String n : names) all.add(file("/Trip/" + n));
        return all;
    }

    private static Map<String, Set<String>> there(String... names) {
        return Collections.singletonMap("/Trip", new HashSet<>(Arrays.asList(names)));
    }

    /** The new names, with "!" in front of those that a file doesn't get. */
    private static String names(BatchRename r, List<FileItem> items, Map<String, Set<String>> there) throws IOException {
        StringJoiner s = new StringJoiner(", ");
        for (BatchRename.Line l : r.work(items, there, Stop.NEVER).lines) s.add((l.changes() && !l.works() ? "!" : "") + l.name);
        return s.toString();
    }

    private static String names(BatchRename r, String... names) throws IOException {
        return names(r, files(names), there(names));
    }

    @Test
    public void pattern() throws IOException {
        BatchRename r = new BatchRename();
        Check.same("a.jpg, b.tar.gz", names(r, "a.jpg", "b.tar.gz"));
        r.pattern = "{folder} {number} - {name}";
        Check.same("Trip 01 - a.jpg, Trip 02 - b.tar.gz", names(r, "a.jpg", "b.tar.gz"));
        r.pattern = "{date} {time} {number}";
        r.first = 98;
        r.step = 2;
        r.digits = 3;
        Check.same("2026-07-04 18-05-09 098.jpg, 2026-07-04 18-05-09 100.png", names(r, "a.jpg", "b.png"));
        r.pattern = "{name}";
        Check.same("{number}.jpg", names(r, "{number}.jpg"));
    }

    @Test
    public void findAndReplace() throws IOException {
        BatchRename r = new BatchRename();
        r.find = "IMG_";
        r.replace = "$1 ";
        Check.same("$1 1.jpg, $1 2.jpg", names(r, "IMG_1.jpg", "img_2.jpg"));
        r.exact = true;
        Check.same("$1 1.jpg, img_2.jpg", names(r, "IMG_1.jpg", "img_2.jpg"));
        r.expression = true;
        r.find = "(\\d+)-(\\d+)";
        r.replace = "$2 of $1";
        Check.same("Part 2 of 10.txt", names(r, "Part 10-2.txt"));
        r.replace = "$7";
        Check.that(r.work(files("Part 10-2.txt"), there(), Stop.NEVER).wrong != null, "a group that isn't there");
        r.find = "(";
        BatchRename.Result w = r.work(files("a.txt"), there(), Stop.NEVER);
        Check.that(w.wrong != null && w.changes == 0 && w.paths().isEmpty(), "an expression that isn't complete");
    }

    @Test
    public void endlessExpression() throws IOException {
        BatchRename r = new BatchRename();
        r.expression = true;
        r.find = "(a+)+\\1b"; // Java has learned to see through the simple ones.
        List<FileItem> items = files("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaac.txt");
        long from = System.nanoTime();
        Check.that(r.work(items, there(), Stop.NEVER).wrong != null, "has to give up");
        Check.that(System.nanoTime() - from < 20_000_000_000L, "has to give up soon");
        StopSwitch stop = new StopSwitch();
        new Thread(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                // Then it stops at once.
            }
            stop.stop();
        }).start();
        Check.fails(StoppedException.class, () -> r.work(items, there(), stop));
    }

    @Test
    public void cleaning() throws IOException {
        BatchRename r = new BatchRename();
        r.brackets = true;
        Check.same("Star Racer.zip, (1).zip, Star.zip", names(r, "Star Racer (USA) (Rev 1) [!].zip", "(1).zip", "Star (a (b) c).zip"));
        r.brackets = false;
        r.blanks = true;
        Check.same("my old song.mp3", names(r, "my_old..song_.mp3"));
    }

    @Test
    public void letters() throws IOException {
        BatchRename r = new BatchRename();
        r.letters = BatchRename.Letters.WORDS;
        Check.same("The King's Road (Part Two).TXT", names(r, "THE kinG's road (part two).TXT"));
        r.letters = BatchRename.Letters.FIRST;
        Check.same("(The king's road.TXT", names(r, "(THE kinG's road.TXT"));
        r.letters = BatchRename.Letters.SMALL;
        r.smallEndings = true;
        Check.same("the road.txt", names(r, "The Road.TXT"));
        r.letters = BatchRename.Letters.CAPITAL;
        r.smallEndings = false;
        r.ending = "md";
        Check.same("THE ROAD.md", names(r, "The Road.TXT"));
        Check.same("TOOLS.D", names(r, Collections.singletonList(folder("/Trip/tools.d")), there("tools.d")));
    }

    @Test
    public void takenNames() throws IOException {
        BatchRename r = new BatchRename();
        r.pattern = "x";
        Check.same("x (2).txt, x (3).txt, x (4).txt", names(r, files("a.txt", "b.txt", "c.txt"), there("a.txt", "b.txt", "c.txt", "X.txt")));
        r.numbered = false;
        Check.same("x.txt, !x.txt, !x.txt", names(r, "a.txt", "b.txt", "c.txt"));
        Check.same("!x.txt, !x.txt", names(r, files("a.txt", "b.txt"), there("a.txt", "b.txt", "x.txt")));
    }

    /** The name of a file that gets another one is free, and the name of a file that can't is not. */
    @Test
    public void changingPlaces() throws IOException {
        BatchRename r = new BatchRename();
        r.numbered = false;
        r.pattern = "{number}";
        r.digits = 1;
        Check.same("1, 2, 3", names(r, "2", "3", "1"));
        r.first = 2;
        Check.same("2, 3, 4", names(r, "1", "2", "3"));
        Check.same("!2, !3, !4", names(r, files("1", "2", "3"), there("1", "2", "3", "4")));
        r.pattern = "{name}";
        r.letters = BatchRename.Letters.CAPITAL;
        Check.same("A", names(r, "a"));
    }

    @Test
    public void wrongNames() throws IOException {
        BatchRename r = new BatchRename();
        r.pattern = "a/b";
        BatchRename.Result w = r.work(files("x.txt"), there("x.txt"), Stop.NEVER);
        Check.same(Names.Fault.SLASH, w.lines.get(0).fault);
        Check.same(1, w.troubles);
        r.pattern = "";
        Check.same("!", names(r, "x"));
        r.pattern = "a?";
        Check.same("a?.txt", names(r, "x.txt"));
        r.pattern = String.join("", Collections.nCopies(300, "a"));
        Check.same(Names.Fault.TOO_LONG, r.work(files("x.txt"), there("x.txt"), Stop.NEVER).lines.get(0).fault);
    }

    @Test
    public void manyFolders() throws IOException {
        BatchRename r = new BatchRename();
        r.pattern = "x";
        Map<String, Set<String>> there = new HashMap<>();
        there.put("/A", new HashSet<>(Arrays.asList("1", "x")));
        there.put("/B", new HashSet<>(Collections.singletonList("2")));
        BatchRename.Result w = r.work(Arrays.asList(file("/A/1"), file("/B/2")), there, Stop.NEVER);
        Map<String, String> paths = new HashMap<>();
        paths.put("/A/1", "/A/x (2)");
        paths.put("/B/2", "/B/x");
        Check.same(paths, w.paths());
    }

    @Test
    public void tenThousand() throws IOException {
        String[] names = new String[10_000];
        for (int i = 0; i < names.length; i++) names[i] = "file " + i + ".txt";
        BatchRename r = new BatchRename();
        r.pattern = "x";
        long from = System.nanoTime();
        BatchRename.Result w = r.work(files(names), there(names), Stop.NEVER);
        Check.same(10_000, w.changes);
        Check.same("x (10000).txt", w.lines.get(9999).name);
        Check.same(10_000, new HashSet<>(w.paths().values()).size());
        Check.that(System.nanoTime() - from < 10_000_000_000L, "takes too long");
    }
}
