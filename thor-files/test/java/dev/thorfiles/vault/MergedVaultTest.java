package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/**
 * Somebody copies the folder of a vault over another one and lets the computer merge the two. That knows nothing about
 * vaults: of two files with the same name it keeps either one, or both with a number behind the name of one.
 */
public class MergedVaultTest {
    private static final char[] MINE = "two small bears".toCharArray(), THEIRS = "six high towers".toCharArray();

    private static void merge(FakeDisk from, FakeDisk to, Copies.There there) throws IOException {
        for (String f : from.folders()) if (!to.folders().contains(f)) to.makeFolder(f);
        for (String f : from.files()) {
            if (!to.files().contains(f) || there == Copies.There.REPLACE) to.set(f, from.get(f));
            else if (there == Copies.There.KEEP_BOTH) to.set(numbered(f), from.get(f));
        }
    }

    private static String numbered(String path) {
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf('/') + 1 ? path.substring(0, dot) + " (2)" + path.substring(dot) : path + " (2)";
    }

    private static Checkup.Result check(Vault v) throws IOException {
        return Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
    }

    /** Another vault. Both are in one folder after that, and each opens with its own password and has all of its files. */
    @Test
    public void anotherVault() throws IOException {
        FakeDisk mine = new FakeDisk(), theirs = new FakeDisk();
        Map<String, String> inMine = filled(mine, MINE, 1), inTheirs = filled(theirs, THEIRS, 2);
        for (Copies.There there : Copies.There.values()) {
            FakeDisk both = mine.afterKill();
            merge(theirs, both, there);
            for (int round = 0; round < 2; round++) {
                for (char[] password : new char[][] {MINE, THEIRS}) {
                    String what = there + " " + new String(password);
                    Map<String, String> wanted = password == MINE ? inMine : inTheirs;
                    Vault v = Vault.open(both, password, null);
                    Check.that(v != null, what + " opens it");
                    Check.same(0, Checkup.tidy(v, Stop.NEVER), what);
                    Check.same(wanted, CrashTest.content(v), what);
                    Checkup.Result r = check(v);
                    Check.that(r.whole(), what + ": " + r.unreadable + r.gone + r.damaged + r.stuck);
                    Check.same(Collections.emptyList(), r.repaired, what);
                    Check.that(r.foreign > 0, what + ": it says that there is something else, too");
                    List<String> items = new ArrayList<>(both.files());
                    items.removeIf(f -> !f.startsWith("data/"));
                    Checkup.deleteUnreadable(v, items);
                    Check.same(wanted, CrashTest.content(v), what);
                    TamperTest.write(v, "/round", new byte[round]);
                    v.delete("/round", Stop.NEVER);
                    v.close();
                }
            }
        }
    }

    private static Map<String, String> filled(FakeDisk d, char[] password, int seed) throws IOException {
        Vault v = Vault.create(d, password, SlowKeyTest.QUICK, "");
        v.makeFolder("/Papers", Stop.NEVER);
        v.makeFolder("/Papers/empty", Stop.NEVER);
        TamperTest.write(v, "/Papers/a", SourceContract.bytes(300, seed));
        TamperTest.write(v, "/b", SourceContract.bytes(70_000, seed));
        Map<String, String> all = CrashTest.content(v);
        v.close();
        return all;
    }

    /** What the review found: a folder that was renamed since the backup is there twice, and both lead to the same files. */
    @Test
    public void aFolderWithTwoNames() throws IOException {
        FakeDisk card = new FakeDisk(), device = new FakeDisk();
        filled(device, MINE, 1);
        merge(device, card, Copies.There.REPLACE);
        Vault v = Vault.open(device, MINE, null);
        v.move("/Papers", "/Taxes", Stop.NEVER);
        v.makeFolder("/Papers", Stop.NEVER);
        v.move("/Papers", "/Taxes/Papers", Stop.NEVER);
        v.close();
        for (boolean tidied : new boolean[] {true, false}) {
            FakeDisk d = card.afterKill();
            merge(device, d, Copies.There.REPLACE);
            Vault w = Vault.open(d, MINE, null);
            if (tidied) Checkup.tidy(w, Stop.NEVER);
            // Somebody deletes the one that looks left over, at once or after the app had time to look.
            try {
                delete(w, "/Papers");
            } catch (SourceException e) {
                Check.same(Kind.NOT_FOUND, e.kind);
            }
            Checkup.tidy(w, Stop.NEVER);
            Check.same(Arrays.asList("Taxes", "b"), TamperTest.names(w, "/"));
            Check.same(SourceContract.bytes(300, 1), TamperTest.read(w, "/Taxes/a"));
            Check.same(Arrays.asList("Papers", "a", "empty"), TamperTest.names(w, "/Taxes"));
            Check.that(check(w).whole(), "whole");
        }
    }

    /** With "keep both", everything is there twice. What the user takes away must not come back by its second copy. */
    @Test
    public void whatIsDeletedStaysGone() throws IOException {
        FakeDisk mine = new FakeDisk();
        filled(mine, MINE, 1);
        for (boolean tidied : new boolean[] {true, false}) {
            FakeDisk both = mine.afterKill();
            merge(mine, both, Copies.There.KEEP_BOTH);
            merge(mine, both, Copies.There.KEEP_BOTH);
            for (String f : mine.files()) if (f.startsWith("data/")) both.set(f + " (3)", mine.get(f));
            Vault v = Vault.open(both, MINE, null);
            if (tidied) Check.same(0, Checkup.tidy(v, Stop.NEVER));
            v.delete("/b", Stop.NEVER);
            v.delete("/Papers/empty", Stop.NEVER);
            TamperTest.write(v, "/Papers/a", new byte[] {7});
            v.close();
            v = Vault.open(both, MINE, null);
            Check.same(0, Checkup.tidy(v, Stop.NEVER));
            Check.same(Arrays.asList("Papers"), TamperTest.names(v, "/"));
            Check.same(Arrays.asList("a"), TamperTest.names(v, "/Papers"));
            Check.same(new byte[] {7}, TamperTest.read(v, "/Papers/a"));
            Checkup.Result r = check(v);
            Check.that(r.whole() && r.repaired.isEmpty(), "nothing else to do: " + r.repaired);
            Check.that(both.files().stream().noneMatch(f -> f.startsWith("data/") && f.contains(" (")), "no copies are left");
        }
    }

    /** The one in the place of the file has a damaged piece, and the other one hasn't. */
    @Test
    public void theWholeOneOfTwoStays() throws IOException {
        FakeDisk mine = new FakeDisk();
        Map<String, String> content = filled(mine, MINE, 1);
        String b = mine.files().stream().filter(f -> mine.get(f).length > 70_000).findFirst().get(), copy = b + " (2)";
        for (int damaged = 0; damaged < 4; damaged++) {
            FakeDisk both = mine.afterKill();
            both.set(copy, mine.get(b));
            for (String f : damaged == 0 ? new String[] {b} : damaged == 1 ? new String[] {copy} : new String[] {b, copy}) {
                byte[] bytes = both.get(f);
                bytes[f.equals(b) ? 5000 : 69_000] ^= 1;
                both.set(f, bytes);
            }
            for (boolean all : new boolean[] {false, true}) {
                Vault v = Vault.open(both, MINE, null);
                int back = Checkup.tidy(v, Stop.NEVER);
                Check.same(damaged == 0 && !all ? 1 : 0, back);
                if (damaged < 2) {
                    Check.same(content, CrashTest.content(v));
                    Check.that(!both.files().contains(copy), "the other one is gone");
                } else {
                    Check.fails(Kind.DAMAGED, () -> TamperTest.read(v, "/b"));
                    Check.that(both.files().contains(b) && both.files().contains(copy), "what is left of both stays");
                }
                Checkup.Result r = check(v);
                Check.same(damaged < 2 ? Collections.emptyList() : Arrays.asList("/b"), r.damaged);
                Check.same(null, r.stuck);
            }
        }
    }

    /** Like the queue: what is in the folder first, and the folder itself last. */
    private static void delete(Vault v, String folder) throws IOException {
        List<String> files = new ArrayList<>(), folders = new ArrayList<>();
        v.list(folder, i -> (i.folder ? folders : files).add(i.path), Stop.NEVER);
        for (String f : files) v.delete(f, Stop.NEVER);
        for (String f : folders) delete(v, f);
        v.delete(folder, Stop.NEVER);
    }

    /** Anything can have happened between the backup and the next one. */
    @Test(seconds = 300)
    public void anOlderStateOfItself() throws IOException {
        int runs = Integer.getInteger("vault.runs", 300), first = Integer.getInteger("vault.first", 0), two = 0;
        for (int run = first; run < first + runs; run++) {
            Random r = new Random(run);
            FakeDisk now = new FakeDisk();
            Vault v = Vault.create(now, MINE, SlowKeyTest.QUICK, "");
            byte[] master = v.master();
            Map<String, String> content = new TreeMap<>();
            for (int i = 0; i < 25; i++) change(v, content, r);
            FakeDisk old = now.afterKill();
            Map<String, String> before = new TreeMap<>(content);
            for (int i = 0; i < 1 + r.nextInt(20); i++) change(v, content, r);
            Check.same(content, CrashTest.content(v), "the test knows what is in it");

            for (Copies.There there : Copies.There.values()) {
                FakeDisk both = old.afterKill();
                merge(now, both, there);
                try {
                    // The app's own copy stands for a password that takes a moment each time.
                    if (comesTogether(both, master, v.keyFile(), before, content, there, r)) two++;
                } catch (IOException | AssertionError e) {
                    throw new AssertionError("run " + run + ", " + there + ": " + before + " -> " + content, e);
                }
            }
        }
        Check.that(two > runs / 3, "folders were there twice in " + two + " merges");
    }

    /** Returns whether a folder was there twice. */
    private static boolean comesTogether(FakeDisk both, byte[] master, KeyFile key, Map<String, String> old, Map<String, String> now, Copies.There there, Random r) throws IOException {
        Vault v = Vault.open(both, master, key);
        boolean two = all(v).size() != both.folders().stream().filter(f -> f.startsWith("data/")).count() - 1;
        if (r.nextBoolean()) Checkup.tidy(v, Stop.NEVER);
        else v.setTime(ALWAYS, 1, Stop.NEVER);
        boolean deleted = deleteSomething(v, r);
        Checkup.tidy(v, Stop.NEVER);

        Map<String, String> found = CrashTest.content(v);
        long folders = found.values().stream().filter("folder"::equals).count(), places = both.folders().stream().filter(f -> f.startsWith("data/")).count();
        long used = both.folders().stream().filter(f -> f.startsWith("data/") && both.files().stream().anyMatch(i -> i.startsWith(f + "/"))).count();
        // Where an item was replaced or skipped, nothing may lead to its folder any more. The app says so, and the check brings it back.
        boolean lost = v.hasLost;
        Check.that(lost || used <= folders + 1, "each folder with something in it has a way to it: " + found);
        Check.that(folders + 1 <= places, "no folder is there twice: " + found);
        Checkup.Result c = check(v);
        // A folder that nobody saw can hold a second way to the empty folder that was deleted just now.
        if (lost && deleted && c.gone.size() == 1) c.gone.clear();
        Check.that(c.whole() && c.foreign == 0, "whole: " + c.unreadable + c.gone + c.damaged + c.stuck);
        if (lost) found = CrashTest.content(v);
        else Check.same(found, CrashTest.content(v), "nothing was left for the check");
        Check.same(both.folders().stream().filter(f -> f.startsWith("data/")).count(), found.values().stream().filter("folder"::equals).count() + 1, "one way each: " + found);
        List<String> missing = new ArrayList<>();
        // Of what was replaced, the newer one is there. Otherwise the older one is, or both are.
        if (there != Copies.There.SKIP) missing(now, found, missing);
        if (there != Copies.There.REPLACE) missing(old, found, missing);
        Check.same(Collections.emptyList(), missing, "missing in " + found);
        return two;
    }

    /** Somebody skipped all files that were there already. So the item of a folder that was made since then is missing. */
    @Test
    public void aFolderThatNothingLeadsTo() throws IOException {
        FakeDisk old = new FakeDisk();
        filled(old, MINE, 1);
        FakeDisk now = old.afterKill();
        Vault v = Vault.open(now, MINE, null);
        v.move("/Papers", "/Taxes", Stop.NEVER);
        v.makeFolder("/Papers", Stop.NEVER);
        TamperTest.write(v, "/Papers/new", new byte[] {9});
        v.close();
        merge(now, old, Copies.There.SKIP);
        v = Vault.open(old, MINE, null);
        Check.that(!v.hasLost, "not known yet");
        Checkup.tidy(v, Stop.NEVER);
        Check.same(Arrays.asList("Taxes", "b"), TamperTest.names(v, "/"));
        Check.that(v.hasLost, "the app knows it");
        Checkup.Result r = check(v);
        Check.that(r.whole() && !v.hasLost, "the check puts it right");
        Check.same(new byte[] {9}, TamperTest.read(v, "/Recovered folder/new"));
    }

    private static void missing(Map<String, String> wanted, Map<String, String> found, List<String> missing) {
        wanted.forEach((path, what) -> {
            if (!what.equals("folder") && !found.containsValue(what)) missing.add(path + " = " + what);
        });
    }

    /** All folders as the list shows them, also those that are there twice. */
    private static List<String> all(Vault v) throws IOException {
        List<String> all = new ArrayList<>(), next = new ArrayList<>(Collections.singleton("/"));
        while (!next.isEmpty()) {
            String f = next.remove(0);
            v.list(f, i -> {
                if (i.folder) next.add(i.path);
            }, Stop.NEVER);
            all.add(f);
        }
        all.remove("/");
        return all;
    }

    /** Deletes an empty folder, which takes its place in "data" away. If that was another folder's place too, files are lost. */
    private static boolean deleteSomething(Vault v, Random r) throws IOException {
        List<String> all = all(v);
        if (all.isEmpty()) return false;
        String path = all.get(r.nextInt(all.size()));
        try {
            v.delete(path, Stop.NEVER);
            return true;
        } catch (SourceException e) {
            Check.that(e.kind == Kind.EXISTS || e.kind == Kind.NOT_FOUND || e.kind == Kind.DAMAGED, e.toString());
            return false;
        }
    }

    private static final String ALWAYS = "/always", ITS_LINE = Arrays.hashCode(new byte[1]) + ", 1 bytes, 1";

    private int next = 1;

    private void change(Vault v, Map<String, String> now, Random r) throws IOException {
        if (now.isEmpty()) {
            TamperTest.write(v, ALWAYS, new byte[1]);
            v.setTime(ALWAYS, 1, Stop.NEVER);
        }
        now.remove(ALWAYS);
        List<String> files = new ArrayList<>(), folders = new ArrayList<>(Arrays.asList("/"));
        now.forEach((path, what) -> (what.equals("folder") ? folders : files).add(path));
        String in = folders.get(r.nextInt(folders.size())), to = FilePath.join(in, String.valueOf(r.nextInt(4)));
        boolean taken = now.containsKey(to);
        int what = r.nextInt(6);
        if (what == 0 && !"folder".equals(now.get(to))) {
            byte[] data = SourceContract.bytes(20 + r.nextInt(50), next++);
            TamperTest.write(v, to, data);
            v.setTime(to, next, Stop.NEVER);
            now.put(to, Arrays.hashCode(data) + ", " + data.length + " bytes, " + next);
        } else if (what == 1 && !taken) {
            v.makeFolder(to, Stop.NEVER);
            now.put(to, "folder");
        } else if (what == 2 && !files.isEmpty() && !taken) {
            String from = files.get(r.nextInt(files.size()));
            v.move(from, to, Stop.NEVER);
            now.put(to, now.remove(from));
        } else if (what <= 4 && folders.size() > 1) {
            String from = folders.get(1 + r.nextInt(folders.size() - 1));
            if (!taken && !(to + "/").startsWith(from + "/")) {
                v.move(from, to, Stop.NEVER);
                Map<String, String> moved = new TreeMap<>();
                now.forEach((p, w) -> moved.put((p + "/").startsWith(from + "/") ? to + p.substring(from.length()) : p, w));
                now.clear();
                now.putAll(moved);
            }
        } else if (what == 5) {
            String gone = now.isEmpty() ? null : new ArrayList<>(now.keySet()).get(r.nextInt(now.size()));
            if (gone != null && now.keySet().stream().noneMatch(p -> p.startsWith(gone + "/"))) {
                v.delete(gone, Stop.NEVER);
                now.remove(gone);
            }
        }
        now.put(ALWAYS, ITS_LINE);
    }
}
