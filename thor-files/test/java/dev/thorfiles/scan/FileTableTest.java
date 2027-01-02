package dev.thorfiles.scan;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.Kind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

public final class FileTableTest {
    private final Place place = new Place("table");

    private static FileItem file(String path, long size) {
        return FileItem.file(path, size, 1_000_000);
    }

    private static FileItem folder(String path) {
        return FileItem.folder(path, 1_000_000);
    }

    private static String folded(FileTable t, int row) {
        char[] c = new char[t.longest()];
        return new String(c, 0, t.folded(row, c));
    }

    /** All paths that are there, in order, with a slash behind folders. */
    private static String all(FileTable t, int top) {
        TreeSet<String> all = new TreeSet<>();
        t.all(top, r -> all.add(t.path(r) + (t.is(r, FileTable.FOLDER) && r != top ? "/" : "")));
        return String.join(" ", all);
    }

    @Test
    public void folds() {
        String[][] same = {
                {"IMG_20210304.JPG", "img_20210304.jpg"}, {"Café Ñandú", "cafe nandu"}, {"Cafe\u0301", "cafe"},
                {"Straße", "strasse"}, {"ŁÓDŹ", "lodz"}, {"Ærøskøbing", "aeroskobing"}, {"İstanbul ışık", "istanbul isik"},
                {"ΟΔΟΣ", "οδοσ"}, {"Ёлка", "елка"}, {"Ａｂｃ１", "abc1"}, {"ﬁle", "file"}, {"Don\u2019t – “stop”", "don't - \"stop\""},
                {"日本語 ガ", "日本語 カ\u3099"}, {"カ\u3099", "カ\u3099"}, {"한", "\u1112\u1161\u11ab"}, {"a\u00a0b", "a b"}, {"😀 Ok", "😀 ok"}, {"", ""}
        };
        for (String[] s : same) {
            Check.same(s[1], Fold.of(s[0]), s[0]);
            Check.same(s[1], Fold.of(s[1]), "a folded name stays as it is");
            int[] from = Fold.from(s[0]);
            Check.same(s[1].length() + 1, from.length);
            Check.same(s[0].length(), from[s[1].length()]);
            for (int i = 1; i < from.length; i++) Check.that(from[i] >= from[i - 1], Arrays.toString(from));
        }
        Check.same("[0, 1, 2, 3, 4, 4, 5, 6, 7, 8]", Arrays.toString(Fold.from("Straße é")));
    }

    @Test
    public void names() {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/a/b"));
        char[] big = new char[70_000], wide = new char[40_000];
        Arrays.fill(big, 'X');
        Arrays.fill(wide, 'Ж');
        List<String> names = new ArrayList<>(Arrays.asList("plain.txt", "Café.txt", "Straße", "日本語.png", "ガ", "😀", "\ud83d broken", new String(big), "after",
                new String(wide), "last", "½", "a b", "trailing. ", "\\", "\"'", "\n"));
        List<FileItem> items = new ArrayList<>();
        for (String n : names) items.add(file("/a/b/" + n, 5));
        t.fill(top, items);
        Check.same(names.size() + 1, t.rows());
        for (int i = 0; i < names.size(); i++) {
            Check.same(names.get(i), t.name(i + 1));
            Check.same("/a/b/" + names.get(i), t.path(i + 1));
            Check.same(Fold.of(names.get(i)), folded(t, i + 1));
            Check.same(i + 1, t.child(top, names.get(i)));
            Check.same(i + 1, t.find(place.id(), "/a/b/" + names.get(i)));
        }
        Check.same(top, t.find(place.id(), "/a/b"));
        Check.same(FileTable.NONE, t.find(place.id(), "/a"));
        Check.same(FileTable.NONE, t.find("other", "/a/b/plain.txt"));
        Check.same(FileTable.NONE, t.find(place.id(), "/a/b/plain.txt/more"));
    }

    @Test
    public void whatItKnowsOfAFile() {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        t.fill(top, Arrays.asList(new FileItem("/link.txt", false, true, 9, 7), FileItem.file("/a.TS", 5_000_000, 8), FileItem.file("/b.ts", 50, -1),
                FileItem.file("/.1.thorfiles-part", 50, -1), folder("/.thorfiles"), folder("/ROMs"), folder("/music"), FileItem.file("/.gitignore", 1, 1),
                FileItem.file("/x.zip.001", -1, 1)));
        for (FileItem i : Arrays.asList(new FileItem("/link.txt", false, true, 9, 7), FileItem.file("/a.TS", 5_000_000, 8), folder("/music"), FileItem.file("/x.zip.001", -1, 1))) {
            Check.same(i, t.item(t.find(place.id(), i.path)));
        }
        Check.same(Kind.VIDEO, t.kind(t.child(top, "a.TS")));
        Check.same(Kind.CODE, t.kind(t.child(top, "b.ts")));
        Check.same(Kind.ARCHIVE, t.kind(t.child(top, "x.zip.001")));
        Check.same(Kind.OTHER, t.kind(t.child(top, ".gitignore")));
        Check.that(t.is(t.child(top, ".1.thorfiles-part"), FileTable.PART) && !t.is(t.child(top, "b.ts"), FileTable.PART), "unfinished");
        int app = t.child(top, ".thorfiles"), roms = t.child(top, "ROMs");
        t.fill(app, Arrays.asList(folder("/.thorfiles/trash"), folder("/.thorfiles/other")));
        int trash = t.child(app, "trash");
        t.fill(trash, Collections.singletonList(file("/.thorfiles/trash/x.txt", 1)));
        t.fill(roms, Arrays.asList(folder("/ROMs/misc"), file("/ROMs/a.zip", 1)));
        t.fill(t.child(roms, "misc"), Collections.singletonList(file("/ROMs/misc/b.zip", 1)));
        t.fill(t.child(top, "music"), Collections.singletonList(file("/music/c.zip", 1)));
        int x = t.child(trash, "x.txt"), b = t.child(t.child(roms, "misc"), "b.zip"), c = t.child(t.child(top, "music"), "c.zip");
        Check.that(t.is(x, FileTable.TRASH) && t.is(x, FileTable.HIDDEN) && !t.is(t.child(app, "other"), FileTable.TRASH), "the trash");
        Check.that(t.is(b, FileTable.GAMES) && !t.is(c, FileTable.GAMES) && !t.is(c, FileTable.HIDDEN), "games");
        Check.same(Group.GAMES, Group.of(t.kind(b), true));
        Check.same(Group.ARCHIVES, Group.of(t.kind(c), false));
        for (Kind k : Kind.values()) Check.that(Group.of(k, false) != null, k + " belongs to a group");
    }

    /** Folders are read again and moved at random. What the table says always has to be what is there. */
    @Test
    public void changes() {
        for (int seed = 0; seed < 200; seed++) {
            Random random = new Random(seed);
            FileTable t = new FileTable(2_000_000);
            Map<String, FileItem> real = new TreeMap<>();
            int top = t.top(place.spot("/"));
            List<String> folders = new ArrayList<>(Collections.singletonList("/"));
            Map<Integer, String> known = new HashMap<>();
            for (int step = 0; step < 120; step++) {
                String at = folders.get(random.nextInt(folders.size()));
                String name = (random.nextInt(4) == 0 ? "." : "") + "n" + random.nextInt(12), path = FilePath.join(at, name);
                switch (random.nextInt(5)) {
                    case 0:
                    case 1:
                        if (real.containsKey(path)) break;
                        boolean isFolder = random.nextBoolean();
                        real.put(path, isFolder ? folder(path) : FileItem.file(path, random.nextInt(9), random.nextInt(9)));
                        if (isFolder) folders.add(path);
                        break;
                    case 2:
                        String gone = folders.get(random.nextInt(folders.size()));
                        if (gone.equals("/") || random.nextInt(3) > 0) break;
                        real.keySet().removeIf(p -> FilePath.isIn(gone, p));
                        folders.removeIf(p -> FilePath.isIn(gone, p));
                        if (random.nextBoolean() && t.find(place.id(), gone) > 0) t.drop(t.find(place.id(), gone));
                        break;
                    case 3:
                        String from = folders.get(random.nextInt(folders.size()));
                        int row = t.find(place.id(), from), into = t.find(place.id(), at);
                        if (from.equals("/") || FilePath.isIn(from, at) || real.containsKey(path) || row < 0 || into < 0) break;
                        int before = t.first(row);
                        int now = t.move(row, into, name);
                        Check.that(now >= 0 && t.is(row, FileTable.GONE) && t.first(now) == before, "it goes along with what is in it");
                        Map<String, FileItem> moved = new TreeMap<>();
                        for (String p : new ArrayList<>(real.keySet())) {
                            if (!FilePath.isIn(from, p)) continue;
                            FileItem i = real.remove(p);
                            String to = path + p.substring(from.length());
                            moved.put(to, new FileItem(to, i.folder, i.link, i.size, i.modified));
                        }
                        real.putAll(moved);
                        folders.replaceAll(p -> FilePath.isIn(from, p) ? path + p.substring(from.length()) : p);
                        break;
                    default:
                        read(t, top, real);
                        Check.same(real.values().stream().map(FileItem::toString).collect(Collectors.toCollection(TreeSet::new)).toString(), items(t, top).toString(), "seed " + seed);
                        t.all(top, r -> {
                            String p = t.path(r);
                            Check.same(p.contains("/."), t.is(r, FileTable.HIDDEN), p);
                            Check.that(known.getOrDefault(r, p).equals(p) || !real.containsKey(known.get(r)), "a file that stays keeps its row");
                        });
                        known.clear();
                        t.all(top, r -> known.put(r, t.path(r)));
                }
            }
        }
    }

    private static TreeSet<String> items(FileTable t, int top) {
        TreeSet<String> all = new TreeSet<>();
        t.all(top, r -> {
            if (r != top) all.add(t.item(r).toString());
        });
        return all;
    }

    private static void read(FileTable t, int folder, Map<String, FileItem> real) {
        String at = t.path(folder);
        List<FileItem> in = new ArrayList<>();
        for (FileItem i : real.values()) if (at.equals(FilePath.parent(i.path))) in.add(i);
        t.fill(folder, in);
        t.each(folder, r -> {
            if (t.is(r, FileTable.FOLDER)) read(t, r, real);
        });
    }

    @Test
    public void movesAndDrops() {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        t.fill(top, Arrays.asList(folder("/a"), folder("/b"), file("/c", 1)));
        int a = t.child(top, "a"), b = t.child(top, "b");
        t.fill(a, Arrays.asList(folder("/a/x"), file("/a/y", 1)));
        t.fill(t.child(a, "x"), Collections.singletonList(file("/a/x/z", 1)));
        int z = t.find(place.id(), "/a/x/z"), changes = t.changes();
        int moved = t.move(a, b, ".hidden");
        Check.that(t.changes() > changes, "others hear of it");
        Check.same("/b/.hidden/x/z", t.path(z));
        Check.that(t.is(z, FileTable.HIDDEN) && t.is(moved, FileTable.READ), "what is known stays, and what comes down is new");
        Check.same("/ /b/ /b/.hidden/ /b/.hidden/x/ /b/.hidden/x/z /b/.hidden/y /c", all(t, top));
        moved = t.move(moved, top, "roms");
        Check.that(!t.is(z, FileTable.HIDDEN) && t.is(z, FileTable.GAMES), "and back");
        Check.same(FileTable.NONE, t.move(moved, t.child(moved, "x"), "no"), "not into itself");
        Check.same(FileTable.NONE, t.move(top, b, "no"), "not the top");
        Check.same(FileTable.NONE, t.move(t.child(top, "c"), b, "c"), "a file is only read again");
        Check.same(moved, t.move(moved, top, "roms"));
        t.move(moved, top, "b");
        Check.same("/ /b/ /b/x/ /b/x/z /b/y /c", all(t, top), "what was there under that name is gone");
        int gone = t.gone();
        t.drop(t.child(top, "b"));
        Check.same(4, t.gone() - gone);
        Check.same("/ /c", all(t, top));
        Check.that(t.is(z, FileTable.GONE), "everything in it is gone as well");
        t.close(top);
        Check.that(t.is(top, FileTable.CLOSED), "closed");
        t.fill(top, Collections.emptyList());
        Check.that(!t.is(top, FileTable.CLOSED) && t.is(top, FileTable.READ), "open");
        Check.same("/", all(t, top));
        t.drop(top);
        Check.same(0, t.fill(top, Collections.singletonList(folder("/new"))).size());
    }

    @Test
    public void notMoreThanItTakes() {
        FileTable t = new FileTable(10);
        int top = t.top(place.spot("/"));
        List<FileItem> items = new ArrayList<>();
        for (int i = 0; i < 20; i++) items.add(folder("/f" + i));
        Check.same(9, t.fill(top, items).size());
        Check.that(t.isFull() && t.rows() == 10, "it is full");
        Check.same(0, t.fill(t.child(top, "f1"), Collections.singletonList(file("/f1/x", 1))).size());
        Check.same(FileTable.NONE, t.move(1, 2, "x"));
    }

    /** Tables that are open at the same time don't use up the memory together. */
    @Test
    public void allTakeFromTheSame() {
        AtomicInteger free = new AtomicInteger(3);
        FileTable a = new FileTable(Integer.MAX_VALUE, free), b = new FileTable(Integer.MAX_VALUE, free);
        List<FileItem> items = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) items.add(file("/f" + i, 1));
        int inA = a.top(place.spot("/")), inB = b.top(place.spot("/"));
        a.fill(inA, items);
        Check.that(!a.isFull() && a.rows() == 10_001 && free.get() == 0, free + " left");
        b.fill(inB, items);
        Check.that(b.isFull() && b.rows() == 8192, b.rows() + " rows");
        a.end();
        a.end();
        Check.same(2, free.get());
        b.fill(inB, items);
        Check.same(10_001, b.rows());
        Check.same("f9999", a.name(a.find(inA, "/f9999")));
        b.end();
        Check.same(3, free.get());
    }

    /** One thread writes, and others read at the same time, without ever seeing half a row. */
    @Test
    public void readsWhileItGrows() throws Exception {
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        boolean[] over = {false};
        List<Thread> readers = new ArrayList<>();
        for (int n = 0; n < 3; n++) {
            Thread r = new Thread(() -> {
                try {
                    Random random = new Random();
                    for (boolean last = false; !last; ) {
                        synchronized (over) {
                            last = over[0];
                        }
                        int rows = t.rows();
                        char[] c = new char[t.longest()];
                        for (int i = 0; i < 2000; i++) {
                            int row = 1 + random.nextInt(rows);
                            if (row >= rows) continue;
                            String name = t.name(row), path = t.path(row);
                            Check.that(path.endsWith("/" + name), path + " and " + name);
                            Check.same(name.toLowerCase(), new String(c, 0, t.folded(row, c)));
                            if (!t.is(row, FileTable.FOLDER)) Check.same((long) name.length(), t.size(row));
                            else for (int k = t.first(row); k != FileTable.NONE; k = t.next(k)) Check.same(name + "." , t.name(k).substring(0, name.length() + 1));
                        }
                    }
                } catch (Throwable e) {
                    wrong.set(e);
                }
            });
            r.start();
            readers.add(r);
        }
        List<Integer> left = new ArrayList<>(Collections.singletonList(top));
        Random random = new Random(1);
        for (int step = 0; step < 3000; step++) {
            int at = left.remove(random.nextInt(left.size()));
            String path = t.path(at), name = at == top ? "N" : t.name(at);
            List<FileItem> items = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                String p = FilePath.join(path, name + "." + i);
                items.add(i < 2 ? folder(p) : file(p, name.length() + 1 + String.valueOf(i).length()));
            }
            left.addAll(t.fill(at, items));
        }
        synchronized (over) {
            over[0] = true;
        }
        for (Thread r : readers) r.join();
        if (wrong.get() != null) throw new AssertionError(wrong.get());
        Check.same(60_001, t.rows());
    }

    @Test(seconds = 120)
    public void aMillionFiles() {
        int many = 1_000_000;
        Runtime r = Runtime.getRuntime();
        r.gc();
        long before = r.totalMemory() - r.freeMemory(), began = System.nanoTime();
        FileTable t = new FileTable(2_000_000);
        int top = t.top(place.spot("/"));
        for (int i = 0; i < many / 100; i++) {
            List<FileItem> items = new ArrayList<>();
            for (int j = 0; j < 100; j++) items.add(file("/x/IMG_2026-" + i + "-" + j + ".jpg", j));
            List<FileItem> folder = new ArrayList<>();
            t.fill(top, Collections.emptyList());
            folder.add(folder("/folder " + i));
            t.fill(t.fill(top, folder).get(0), items);
        }
        long ms = (System.nanoTime() - began) / 1_000_000;
        r.gc();
        long each = (r.totalMemory() - r.freeMemory() - before) / t.rows();
        began = System.nanoTime();
        char[] c = new char[t.longest()];
        long letters = 0;
        for (int i = 0; i < t.rows(); i++) letters += t.folded(i, c);
        System.out.println("  " + t.rows() + " rows in " + ms + " ms, " + each + " bytes each, all names folded in " + (System.nanoTime() - began) / 1_000_000 + " ms");
        Check.that(letters > 15L * many, letters + " letters");
        Check.that(each < 70, "a row takes " + each + " bytes");
    }
}
