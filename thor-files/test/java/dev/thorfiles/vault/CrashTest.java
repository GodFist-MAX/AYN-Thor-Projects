package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Each change to a vault, ended after every single access to the storage: because the app was ended, or because the
 * battery fell out. Afterwards the vault has to open, and nothing that was saved may be missing.
 */
public class CrashTest {
    private static final char[] OLD = "the old one".toCharArray(), NEW = "the new one".toCharArray();
    private static final int CUTS = 25;

    private interface Act {
        void on(Vault v) throws IOException;
    }

    private final byte[] master;
    private final KeyFile known;
    private final FakeDisk base;

    public CrashTest() throws IOException {
        FakeDisk d = new FakeDisk();
        Vault v = Vault.create(d, OLD, SlowKeyTest.QUICK, "");
        v.makeFolder("/a", Stop.NEVER);
        v.makeFolder("/a/sub", Stop.NEVER);
        v.makeFolder("/b", Stop.NEVER);
        file(v, "/a/one", 300, 1);
        file(v, "/a/two", 150_000, 2);
        file(v, "/a/sub/deep", 50, 3);
        file(v, "/top", 0, 4);
        master = v.master();
        known = v.keyFile();
        base = d.afterKill();
    }

    /** With a date of its own, so that a lost one is noticed. */
    private static void file(Vault v, String path, int size, int seed) throws IOException {
        TamperTest.write(v, path, SourceContract.bytes(size, seed));
        v.setTime(path, seed, Stop.NEVER);
    }

    private static void move(Vault v, String from, String to) throws IOException {
        v.move(from, to, Stop.NEVER);
    }

    /** All paths, with what each of them is. */
    static Map<String, String> content(Vault v) throws IOException {
        Map<String, String> all = new TreeMap<>();
        collect(v, "/", all);
        return all;
    }

    private static void collect(Vault v, String folder, Map<String, String> all) throws IOException {
        List<FileItem> items = new ArrayList<>();
        int bad = v.list(folder, items::add, Stop.NEVER);
        Check.same(0, bad, "unreadable items in " + folder);
        for (FileItem i : items) {
            if (i.folder) {
                all.put(i.path, "folder");
                collect(v, i.path, all);
            } else {
                byte[] b = TamperTest.read(v, i.path);
                Check.same(i.size, (long) b.length);
                all.put(i.path, Arrays.hashCode(b) + ", " + b.length + " bytes, " + (i.modified < 1_000_000 ? i.modified : "today"));
            }
        }
    }

    /** Opens what is left, puts it right, and says what is in it. */
    private Map<String, String> after(FakeDisk d) throws IOException {
        Vault v = Vault.open(d, master, known);
        Checkup.tidy(v, Stop.NEVER);
        Map<String, String> found = content(v);
        Checkup.Result r = Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
        Check.that(r.whole(), "a check finds damage: " + r.damaged + r.gone + r.unreadable + r.stuck);
        Map<String, String> checked = content(v);
        for (String p : checked.keySet()) {
            if (!found.containsKey(p)) Check.that(p.startsWith("/Recovered folder"), "the check added " + p);
        }
        Check.that(checked.entrySet().containsAll(found.entrySet()), "the check took something away: " + found + " -> " + checked);
        r = Checkup.run(v, (p, n, of) -> { }, Stop.NEVER);
        Check.that(r.whole() && r.repaired.isEmpty(), "a second check still has something to do: " + r.repaired);
        Check.same(checked, content(v));
        Check.that(d.files().stream().noneMatch(f -> f.startsWith("new/")), "something is left in “new”");
        long folders = checked.values().stream().filter("folder"::equals).count();
        Check.same(folders + 1, d.folders().stream().filter(f -> f.startsWith("data/")).count(), "folders in “data”");
        return checked;
    }

    /** What was in the vault before and after is there. Of what changed, there is the old state or the new one, or both. */
    private static void check(Map<String, String> before, Map<String, String> after, Map<String, String> found, String when) {
        Set<String> was = lines(before), is = lines(after), there = lines(found);
        for (String l : was) {
            if (is.contains(l)) Check.that(there.contains(l), when + ": missing " + l + " in " + there);
        }
        for (String l : lines(found)) {
            String named = l.replaceFirst(" \\(recovered\\)( \\(\\d+\\))?", "");
            Check.that(was.contains(l) || is.contains(l) || was.contains(named) || is.contains(named), when + ": nobody put this there: " + l);
            there.add(named);
        }
        Check.that(there.containsAll(was) || there.containsAll(is), when + ": neither the old nor the new state is there: " + there);
    }

    private static Set<String> lines(Map<String, String> content) {
        Set<String> all = new TreeSet<>();
        content.forEach((path, what) -> all.add(path + " = " + what));
        return all;
    }

    private void survives(String what, boolean staysDone, Act act) throws IOException {
        survives(what, staysDone, v -> { }, act);
    }

    private void survives(String what, boolean staysDone, Act first, Act act) throws IOException {
        survives(base.afterKill(false), what, staysDone, first, act);
        survives(base.afterKill(true), what + " on a card", staysDone, first, act);
    }

    private void survives(FakeDisk base, String what, boolean staysDone, Act first, Act act) throws IOException {
        first.on(Vault.open(base, master, known));
        base = base.afterKill();
        Map<String, String> before = content(Vault.open(base, master, known));
        FakeDisk whole = base.afterKill();
        Vault v = Vault.open(whole, master, known);
        int start = whole.steps();
        act.on(v);
        int steps = whole.steps() - start;
        Map<String, String> after = content(v);
        Check.that(!before.equals(after), what + " changes something");

        for (int n = 1; n <= steps + 1; n++) {
            FakeDisk d = base.afterKill();
            v = Vault.open(d, master, known);
            d.dieAfter(n);
            boolean died = false;
            try {
                act.on(v);
            } catch (FakeDisk.Dead e) {
                died = true;
            }
            Check.same(n <= steps, died, what + " at step " + n);
            String when = what + ", ended at step " + n + " of " + steps;
            check(died ? before : after, after, after(d.afterKill()), when);
            for (int i = 0; i < CUTS; i++) {
                check(died || !staysDone ? before : after, after, after(d.afterPowerCut(new Random(n * 1000L + i))), when + ", power cut " + i);
            }
            // And then once more, while the app puts things right.
            for (int i = 0; i < CUTS; i++) {
                Random r = new Random(n * 1000L + 500 + i);
                FakeDisk again = i % 2 == 0 ? d.afterKill() : d.afterPowerCut(r);
                again.dieAfter(1 + r.nextInt(60));
                try {
                    after(again);
                } catch (FakeDisk.Dead e) {
                    again = i % 4 < 2 ? again.afterKill() : again.afterPowerCut(r);
                    check(died || !staysDone ? before : after, after, after(again), when + ", and again while it was put right, " + i);
                }
            }
        }
    }

    @Test(seconds = 300)
    public void newFiles() throws IOException {
        survives("a new file", true, v -> TamperTest.write(v, "/b/new", SourceContract.bytes(300, 9)));
        survives("an empty file", true, v -> TamperTest.write(v, "/new", new byte[0]));
        survives("a large file", true, v -> TamperTest.write(v, "/a/sub/new", SourceContract.bytes(200_000, 9)));
    }

    @Test(seconds = 300)
    public void newVersions() throws IOException {
        survives("a new version", true, v -> TamperTest.write(v, "/a/one", SourceContract.bytes(400, 9)));
        survives("a shorter version", true, v -> TamperTest.write(v, "/a/two", SourceContract.bytes(4, 9)));
    }

    @Test(seconds = 300)
    public void newPlaces() throws IOException {
        survives("another name", true, v -> move(v, "/a/one", "/a/uno"));
        survives("another folder", true, v -> move(v, "/a/two", "/b/two"));
        survives("another name for a folder", true, v -> move(v, "/a", "/c"));
        survives("another folder for a folder", true, v -> move(v, "/a", "/b/a"));
        survives("one folder up", true, v -> move(v, "/a/sub", "/sub"));
        // The label that isn't in use fits the new place already, with an older count.
        survives("back to an earlier place", true, v -> {
            move(v, "/a/one", "/b/uno");
            v.setTime("/b/uno", 70, Stop.NEVER);
            move(v, "/b/uno", "/a/one");
            move(v, "/a/one", "/b/uno");
        }, v -> move(v, "/b/uno", "/a/one"));
    }

    @Test(seconds = 300)
    public void foldersAndDates() throws IOException {
        survives("a new folder", true, v -> v.makeFolder("/b/new", Stop.NEVER));
        survives("another date", true, v -> v.setTime("/a/two", 77, Stop.NEVER));
        survives("another date after another name", true, v -> move(v, "/a/two", "/b/two"), v -> v.setTime("/b/two", 77, Stop.NEVER));
    }

    /** Nobody waits until a deleted file is gone for good, so a power cut can bring it back. */
    @Test(seconds = 300)
    public void deleting() throws IOException {
        survives("a deleted file", false, v -> v.delete("/a/one", Stop.NEVER));
        survives("a deleted folder", true, v -> v.delete("/b", Stop.NEVER));
    }

    /** A card can lose a while later that a finished file's first name was taken away. The file must not come back by it. */
    @Test(seconds = 300)
    public void theFirstNameOfAFileStaysGone() throws IOException {
        Act[] acts = {v -> move(v, "/b/x", "/y"), v -> v.delete("/b/x", Stop.NEVER), v -> TamperTest.write(v, "/b/x", new byte[2])};
        for (Act act : acts) {
            FakeDisk d = base.afterKill(true);
            Vault v = Vault.open(d, master, known);
            TamperTest.write(v, "/b/x", new byte[1]);
            act.on(v);
            for (int i = 0; i < 300; i++) {
                Vault again = Vault.open(d.afterPowerCut(new Random(i)), master, known);
                Check.same(0, Checkup.tidy(again, Stop.NEVER), "files that came back");
            }
        }
    }

    /** The same for a folder, which would be in two places at once if it had moved on in the meantime. */
    @Test(seconds = 300)
    public void theFirstNameOfAFolderStaysGone() throws IOException {
        for (int n = 1; ; n++) {
            FakeDisk d = base.afterKill(true);
            Vault v = Vault.open(d, master, known);
            v.makeFolder("/b/x", Stop.NEVER);
            TamperTest.write(v, "/b/x/file", new byte[1]);
            d.dieAfter(n);
            boolean died = false;
            try {
                move(v, "/b/x", "/y");
            } catch (FakeDisk.Dead e) {
                died = true;
            }
            for (int i = 0; i < 200; i++) {
                Map<String, String> found = after(d.afterPowerCut(new Random(n * 1000L + i)));
                Check.that(found.containsKey("/b/x/file") != found.containsKey("/y/file"), "once and no more: " + found);
                Check.that(died || found.containsKey("/y/file"), "a finished move stays: " + found);
            }
            if (!died) return;
        }
    }

    @Test(seconds = 300)
    public void anotherPassword() throws IOException {
        Map<String, String> content = content(Vault.open(base, master, known));
        for (int n = 1; ; n++) {
            FakeDisk d = base.afterKill();
            Vault v = Vault.open(d, OLD, null);
            d.dieAfter(n);
            boolean died = false;
            try {
                v.changePassword(NEW, SlowKeyTest.QUICK);
            } catch (FakeDisk.Dead e) {
                died = true;
            }
            for (int i = 0; i < 12; i++) {
                FakeDisk left = i == 0 ? d.afterKill() : d.afterPowerCut(new Random(n * 100L + i));
                Vault old = Vault.open(left.afterKill(), OLD, null), fresh = Vault.open(left, NEW, null);
                Check.that(died ? old != null || fresh != null : old == null && fresh != null, "after step " + n + ": " + old + ", " + fresh);
                if (fresh == null) continue;
                // Opening it makes the two key files the same again, so the old password is out.
                Check.same(null, Vault.open(left, OLD, null));
                Check.same(content, content(fresh));
                Check.same(left.get(Vault.KEY), left.get(Vault.ownKey(known.vault)));
            }
            if (!died) break;
        }
    }

    /** A vault that was being made is either a whole one or none. */
    @Test(seconds = 300)
    public void making() throws IOException {
        int vaults = 0;
        for (int n = 1; ; n++) {
            FakeDisk d = new FakeDisk();
            d.dieAfter(n);
            boolean died = false;
            try {
                Vault.create(d, NEW, SlowKeyTest.QUICK, "what this is");
            } catch (FakeDisk.Dead e) {
                died = true;
            }
            for (int i = 0; i < 12; i++) {
                FakeDisk left = i == 0 ? d.afterKill() : d.afterPowerCut(new Random(n * 100L + i));
                Vault v;
                try {
                    v = Vault.open(left, NEW, null);
                } catch (SourceException e) {
                    Check.that(died && e.kind == Kind.NOT_FOUND, "after step " + n + ": " + e);
                    continue;
                }
                vaults++;
                Check.that(v != null, "the password fits");
                Check.same(0, content(v).size());
                TamperTest.write(v, "/x", new byte[] {1});
                Checkup.Result r = Checkup.run(v, (p, x, of) -> { }, Stop.NEVER);
                Check.that(r.whole() && r.repaired.isEmpty(), "whole");
                Check.same("what this is", new String(left.get(Vault.README)));
            }
            if (!died) break;
        }
        Check.that(vaults >= 12, vaults + " vaults");
    }

    /** Anything in any order, for as long as it takes until something ends it, several times in a row. */
    @Test(seconds = 300)
    public void anythingInAnyOrder() throws IOException {
        anything(false);
    }

    /** The app lives on then, and tries to tidy up behind a job that failed. */
    @Test(seconds = 300)
    public void aCardThatIsPulledOut() throws IOException {
        anything(true);
    }

    private void anything(boolean pulled) throws IOException {
        int runs = Integer.getInteger("vault.runs", 400), firstRun = Integer.getInteger("vault.first", 0);
        int[] done = new int[7];
        for (int run = firstRun; run < firstRun + runs; run++) {
            Random r = new Random(run);
            FakeDisk d = base.afterKill(pulled || run % 2 == 1);
            Set<String> deleted = new HashSet<>();
            log.clear();
            int[] next = {100};
            for (int life = 0; life < 3; life++) {
                Vault v = Vault.open(d, master, known);
                Checkup.tidy(v, Stop.NEVER);
                Map<String, String> before = content(v), after = before;
                if (pulled) d.outAfter(1 + r.nextInt(400));
                else d.dieAfter(1 + r.nextInt(400));
                try {
                    while (true) {
                        before = after;
                        after = anything(v, before, r, next, deleted, done);
                        // Something that only tidies up doesn't say when it failed.
                        if (d.isOut()) break;
                    }
                } catch (Next e) {
                    after = e.after;
                }
                if (pulled) {
                    Check.fails(Kind.LOCKED, () -> v.makeFolder("/more", Stop.NEVER));
                    Check.fails(Kind.LOCKED, () -> v.list("/", i -> { }, Stop.NEVER));
                    v.close();
                }
                boolean cut = pulled || r.nextBoolean();
                d = cut ? d.afterPowerCut(r) : d.afterKill();
                String when = "run " + run + ", life " + life + (cut ? ", power cut" : "");
                Map<String, String> found, old = before, fresh = after;
                log.add("--- " + when);
                try {
                    found = after(d);
                } catch (IOException | AssertionError e) {
                    throw new AssertionError(when + ": " + before + " -> " + after + "\n" + String.join("\n", log), e);
                }
                found.entrySet().removeIf(e -> !old.entrySet().contains(e) && !fresh.entrySet().contains(e)
                        && (deleted.contains(e.getValue()) || e.getKey().startsWith("/Recovered folder")));
                try {
                    check(before, after, found, when);
                } catch (AssertionError e) {
                    throw new AssertionError(String.join("\n", log), e);
                }
            }
        }
        for (int i = 0; i < done.length; i++) Check.that(done[i] > runs / 4, "each kind of change was used: " + Arrays.toString(done));
    }

    private final List<String> log = new ArrayList<>();

    /** It died, and this would have been next. */
    private static final class Next extends RuntimeException {
        final Map<String, String> after;

        Next(Map<String, String> after) {
            this.after = after;
        }
    }

    private static String some(List<String> of, Random r) {
        return of.get(r.nextInt(of.size()));
    }

    /** Does one thing that is allowed, and returns what should be in the vault then. */
    private Map<String, String> anything(Vault v, Map<String, String> now, Random r, int[] next, Set<String> deleted, int[] done) throws IOException {
        List<String> files = new ArrayList<>(), folders = new ArrayList<>(Arrays.asList("/"));
        now.forEach((path, what) -> (what.equals("folder") ? folders : files).add(path));
        String in = some(folders, r), to = (in.equals("/") ? "" : in) + "/" + r.nextInt(6);
        Map<String, String> then = new TreeMap<>(now);
        int what = r.nextInt(7);
        Act act;
        if (what == 0 || files.isEmpty()) {
            if ("folder".equals(now.get(to))) return now;
            int seed = next[0]++, size = r.nextInt(8) == 0 ? 70_000 : r.nextInt(300);
            byte[] data = SourceContract.bytes(size + 4, seed);
            then.put(to, Arrays.hashCode(data) + ", " + data.length + " bytes, today");
            log.add("write " + to + " = " + then.get(to));
            act = x -> TamperTest.write(x, to, data);
        } else if (what == 1) {
            if (now.containsKey(to)) return now;
            then.put(to, "folder");
            log.add("new folder " + to);
            act = x -> x.makeFolder(to, Stop.NEVER);
        } else if (what == 2) {
            String from = some(files, r);
            if (now.containsKey(to)) return now;
            then.put(to, then.remove(from));
            log.add("move " + from + " " + to);
            act = x -> x.move(from, to, Stop.NEVER);
        } else if (what == 3) {
            String from = some(folders, r);
            if (from.equals("/") || now.containsKey(to) || (to + "/").startsWith(from + "/")) return now;
            now.forEach((path, is) -> {
                if (!(path + "/").startsWith(from + "/")) return;
                then.remove(path);
                then.put(to + path.substring(from.length()), is);
            });
            log.add("move " + from + " " + to);
            act = x -> x.move(from, to, Stop.NEVER);
        } else if (what == 4) {
            String path = some(files, r);
            // Until somebody waits for the folder, a power cut brings it back.
            deleted.add(then.remove(path));
            log.add("delete " + path + " = " + now.get(path));
            act = x -> x.delete(path, Stop.NEVER);
        } else if (what == 5) {
            String path = some(folders, r);
            if (path.equals("/") || now.keySet().stream().anyMatch(p -> p.startsWith(path + "/"))) return now;
            then.remove(path);
            log.add("delete " + path + " = " + now.get(path));
            act = x -> x.delete(path, Stop.NEVER);
        } else {
            String path = some(files, r), is = now.get(path);
            int date = next[0]++;
            then.put(path, is.substring(0, is.lastIndexOf(' ') + 1) + date);
            log.add("date " + path + " = " + date);
            act = x -> x.setTime(path, date, Stop.NEVER);
        }
        try {
            act.on(v);
        } catch (FakeDisk.Dead e) {
            throw new Next(then);
        } catch (SourceException e) {
            if (e.kind != Kind.OFFLINE && e.kind != Kind.LOCKED) throw e;
            throw new Next(then);
        }
        done[what]++;
        return then;
    }
}
