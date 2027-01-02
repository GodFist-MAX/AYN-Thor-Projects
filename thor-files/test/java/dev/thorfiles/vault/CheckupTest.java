package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/** What the app puts right after a crash, a bad card or somebody who tidied up in the vault's folder. */
public class CheckupTest {
    private final FakeDisk disk = new FakeDisk();
    private Vault vault = TamperTest.create(disk);

    private void again() throws IOException {
        vault = Vault.open(disk, vault.master(), vault.keyFile());
    }

    private Checkup.Result check() throws IOException {
        Checkup.Result r = Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER);
        Checkup.Result second = Checkup.run(vault, (p, n, of) -> { }, Stop.NEVER);
        Check.same(Collections.emptyList(), second.repaired, "what is left to repair");
        Check.same(Collections.emptyList(), second.gone, "folders that are still gone");
        return r;
    }

    private String place(Check.Body makes) throws Exception {
        Set<String> before = disk.files();
        makes.run();
        Set<String> after = new TreeSet<>(disk.files());
        after.removeAll(before);
        Check.same(1, after.size());
        return after.iterator().next();
    }

    private byte[] take(String place) {
        byte[] b = disk.get(place);
        disk.remove(place);
        return b;
    }

    private static String newName() {
        return Vault.newName();
    }

    private void nothingUnfinished() {
        Check.that(disk.files().stream().noneMatch(f -> f.startsWith("new/")), "“new” is empty");
        for (int i = 0; i < 20; i++) {
            Check.that(disk.afterPowerCut(new Random(i)).files().stream().noneMatch(f -> f.startsWith("new/")), "and stays empty");
        }
    }

    // What a crash left in "new"

    @Test
    public void aFileThatOnlyMissedItsLastStep() throws Exception {
        byte[] data = SourceContract.bytes(100_000, 1);
        vault.makeFolder("/f", Stop.NEVER);
        disk.set(newName(), take(place(() -> TamperTest.write(vault, "/f/film.mp4", data))));
        again();
        Check.same(0, TamperTest.names(vault, "/f").size());
        Check.same(1, Checkup.tidy(vault, Stop.NEVER));
        Check.same(data, TamperTest.read(vault, "/f/film.mp4"));
        nothingUnfinished();
        Check.same(0, Checkup.tidy(vault, Stop.NEVER), "only once");
    }

    @Test
    public void itsPlaceIsTaken() throws Exception {
        for (int i = 1; i <= 3; i++) {
            disk.set(newName(), take(place(() -> TamperTest.write(vault, "/list.tar.gz", new byte[] {1}))));
        }
        TamperTest.write(vault, "/list.tar.gz", new byte[] {2});
        again();
        Check.same(3, Checkup.tidy(vault, Stop.NEVER));
        Check.same(new byte[] {2}, TamperTest.read(vault, "/list.tar.gz"), "what is there stays");
        List<String> names = TamperTest.names(vault, "/");
        Check.same(4, names.size());
        for (String n : names) {
            Check.that(n.equals("list.tar.gz") || n.startsWith("list") && n.contains(" (recovered)") && n.endsWith(".gz"), n);
            Check.same(new byte[] {(byte) (n.equals("list.tar.gz") ? 2 : 1)}, TamperTest.read(vault, "/" + n));
        }
        nothingUnfinished();
    }

    @Test
    public void aLongNameStillGetsItsAddition() throws Exception {
        String name = "ü".repeat(510) + ".txt";
        disk.set(newName(), take(place(() -> TamperTest.write(vault, "/" + name, new byte[] {1}))));
        TamperTest.write(vault, "/" + name, new byte[] {2});
        again();
        Check.same(1, Checkup.tidy(vault, Stop.NEVER));
        List<String> names = TamperTest.names(vault, "/");
        names.remove(name);
        Check.same(Arrays.asList("ü".repeat(504) + " (recovered).txt"), names);
    }

    @Test
    public void itsFolderIsGone() throws Exception {
        vault.makeFolder("/f", Stop.NEVER);
        byte[] file = take(place(() -> TamperTest.write(vault, "/f/a.txt", new byte[] {1})));
        vault.delete("/f", Stop.NEVER);
        disk.set(newName(), file);
        again();
        Check.same(1, Checkup.tidy(vault, Stop.NEVER));
        Check.same(Arrays.asList("a (recovered).txt"), TamperTest.names(vault, "/"));
        nothingUnfinished();
    }

    @Test
    public void theSameFileIsThereAlready() throws Exception {
        byte[] data = SourceContract.bytes(1000, 1);
        String place = place(() -> TamperTest.write(vault, "/a", data));
        disk.set(newName(), disk.get(place));
        again();
        Check.same(0, Checkup.tidy(vault, Stop.NEVER));
        Check.same(Arrays.asList("a"), TamperTest.names(vault, "/"));
        Check.same(data, TamperTest.read(vault, "/a"));
        nothingUnfinished();

        // The one in its place isn't whole, so the other one is needed.
        byte[] broken = disk.get(place);
        disk.set(newName(), broken.clone());
        broken[4500] ^= 1;
        disk.set(place, broken);
        again();
        Check.same(1, Checkup.tidy(vault, Stop.NEVER));
        Check.same(Arrays.asList("a"), TamperTest.names(vault, "/"));
        Check.same(data, TamperTest.read(vault, "/a"));
        nothingUnfinished();
    }

    @Test
    public void whatIsNotWholeGoes() throws Exception {
        byte[] good = take(place(() -> TamperTest.write(vault, "/a", SourceContract.bytes(100_000, 1))));
        for (int n : new int[] {0, 1, 4095, 4096, 4097, 65536, (int) Contents.end(100_000) - 1}) disk.set(newName(), Arrays.copyOf(good, n));
        byte[] noLabels = good.clone();
        Arrays.fill(noLabels, 0, 4096, (byte) 0);
        Arrays.fill(noLabels, noLabels.length - 4096, noLabels.length, (byte) 0);
        disk.set(newName(), noLabels);
        byte[] changed = good.clone();
        changed[20_000] ^= 1;
        disk.set(newName(), changed);
        disk.set("new/somebody else's", new byte[100]);
        again();
        Check.same(0, Checkup.tidy(vault, Stop.NEVER));
        Check.same(0, TamperTest.names(vault, "/").size());
        nothingUnfinished();
    }

    /** The app was ended after the first of the two labels. Everything that was in the file is there. */
    @Test
    public void whatOnlyMissesItsSecondLabelIsWhole() throws Exception {
        byte[] data = SourceContract.bytes(100_000, 1);
        String place = place(() -> TamperTest.write(vault, "/a", data));
        byte[] good = take(place);
        for (int cut : new int[] {1, 4000, 4096, 5000, good.length - (int) Contents.end(data.length)}) disk.set(newName(), Arrays.copyOf(good, good.length - cut));
        again();
        Check.same(1, Checkup.tidy(vault, Stop.NEVER), "the others are the same file");
        Check.same(data, TamperTest.read(vault, "/a"));
        Check.same(Arrays.asList("a"), TamperTest.names(vault, "/"));
        nothingUnfinished();
        Check.same(1, check().repaired.size());
        Check.same(good.length, disk.get(place).length, "a check puts it back");
    }

    /** Files that are written while the app puts things right aren't leftovers. */
    @Test
    public void aFileThatIsBeingWritten() throws Exception {
        again();
        try (FileSink out = vault.write("/a", 3, false, Stop.NEVER)) {
            out.write(new byte[3]);
            Check.same(0, Checkup.tidy(vault, Stop.NEVER));
            Check.that(check().whole(), "a check doesn't mind it either");
            out.commit();
        }
        Check.same(new byte[3], TamperTest.read(vault, "/a"));
    }

    // A folder in two places, as a card can leave it

    private String twice() throws Exception {
        vault.makeFolder("/a", Stop.NEVER);
        vault.makeFolder("/b", Stop.NEVER);
        String old = place(() -> vault.makeFolder("/a/x", Stop.NEVER));
        TamperTest.write(vault, "/a/x/file", new byte[] {1});
        byte[] before = disk.get(old);
        String now = place(() -> vault.move("/a/x", "/b/x", Stop.NEVER));
        // The second label only gets the new name when the card has taken the old one away.
        byte[] half = disk.get(now);
        System.arraycopy(before, 4096, half, 4096, 4096);
        disk.set(old, half);
        disk.set(now, half);
        again();
        return old;
    }

    @Test
    public void theOldPlaceOfAFolderCountsAsEmpty() throws Exception {
        String old = twice();
        Check.same(0, TamperTest.names(vault, "/a").size());
        Check.same(null, vault.stat("/a/x", Stop.NEVER));
        Check.fails(Kind.NOT_FOUND, () -> vault.list("/a/x", i -> { }, Stop.NEVER));
        Check.fails(Kind.NOT_FOUND, () -> vault.delete("/a/x", Stop.NEVER));
        Check.same(new byte[] {1}, TamperTest.read(vault, "/b/x/file"));
        FakeDisk before = disk.afterKill();
        vault.makeFolder("/a/x", Stop.NEVER);
        Check.same(0, TamperTest.names(vault, "/a/x").size());
        Check.same(new byte[] {1}, TamperTest.read(vault, "/b/x/file"));
        vault = Vault.open(before, vault.master(), vault.keyFile());
        TamperTest.write(vault, "/a/x", new byte[] {2});
        Check.same(new byte[] {2}, TamperTest.read(vault, "/a/x"));
        Check.same(new byte[] {1}, TamperTest.read(vault, "/b/x/file"));
        Check.that(before.files().contains(old), "the test is what it says");
    }

    @Test
    public void theOldPlaceOfAFolderNeverComesBack() throws Exception {
        for (Check.Body b : Arrays.<Check.Body>asList(
                () -> vault.move("/b/x", "/c", Stop.NEVER),
                () -> vault.setTime("/b/x", 5, Stop.NEVER),
                () -> {
                    vault.delete("/b/x/file", Stop.NEVER);
                    vault.delete("/b/x", Stop.NEVER);
                },
                () -> {
                    Checkup.Result r = check();
                    Check.same(Arrays.asList("The folder /a/x was in two places. Now it is where it was last.",
                            "One of the two labels of /b/x was written again."), r.repaired);
                    Check.that(r.whole(), "nothing is lost");
                    Check.same(new byte[] {1}, TamperTest.read(vault, "/b/x/file"));
                })) {
            for (String f : TamperTest.names(vault, "/")) Check.same("none", f);
            String old = twice();
            b.run();
            Check.that(!disk.files().contains(old), "it is gone");
            for (int i = 0; i < 40; i++) Check.that(!disk.afterPowerCut(new Random(i)).files().contains(old), "and stays gone");
            for (String n : new String[] {"/c/file", "/c", "/b/x/file", "/b/x", "/a", "/b"}) {
                if (vault.stat(n, Stop.NEVER) != null) vault.delete(n, Stop.NEVER);
            }
        }
    }

    // A check of the whole vault

    @Test
    public void aWholeVault() throws Exception {
        vault.makeFolder("/a", Stop.NEVER);
        TamperTest.write(vault, "/a/1", new byte[70_000]);
        TamperTest.write(vault, "/2", new byte[0]);
        long[] last = new long[2];
        StringBuilder paths = new StringBuilder();
        Checkup.Result r = Checkup.run(vault, (p, n, of) -> {
            Check.that(n >= last[0], "it goes forward");
            last[0] = n;
            last[1] = of;
            if (paths.indexOf(p) < 0) paths.append(p).append(' ');
        }, Stop.NEVER);
        Check.that(r.whole() && r.repaired.isEmpty(), "whole");
        Check.same("2 files, 1 folders, 70000 bytes", r.files + " files, " + r.folders + " folders, " + r.bytes + " bytes");
        Check.same(70_000L, last[1]);
        Check.that(paths.toString().contains("/a/1 ") && paths.toString().contains("/2 "), "it says where it is: " + paths);
        StopSwitch stop = new StopSwitch();
        Check.fails(StoppedException.class, () -> Checkup.run(vault, (p, n, of) -> stop.stop(), stop));
    }

    @Test
    public void damagedLabelsAreWrittenAgain() throws Exception {
        String a = place(() -> TamperTest.write(vault, "/a", new byte[] {1})), f = place(() -> vault.makeFolder("/f", Stop.NEVER));
        for (String p : new String[] {a, f}) {
            int second = disk.get(p).length - 4096;
            for (int at : new int[] {0, second}) {
                byte[] b = disk.get(p);
                b[at + 100] ^= 1;
                disk.set(p, b);
                Checkup.Result r = check();
                Check.same(1, r.repaired.size());
                Check.that(r.whole(), "nothing is lost");
                b = disk.get(p);
                b[second - at + 100] ^= 1;
                disk.set(p, b);
                Check.same(1, check().repaired.size(), "so the other one can break now");
            }
        }
        Check.same(Arrays.asList("a", "f"), TamperTest.names(vault, "/"));
    }

    /** The app was ended after something had got its new name, and before its second label said so too. */
    @Test
    public void aNewNameThatOnlyOneLabelHas() throws Exception {
        vault.makeFolder("/b", Stop.NEVER);
        for (boolean folder : new boolean[] {true, false}) {
            for (int old : new int[] {0, 1}) {
                String from = place(() -> {
                    if (folder) vault.makeFolder("/a", Stop.NEVER);
                    else TamperTest.write(vault, "/a", SourceContract.bytes(5000, 1));
                });
                byte[] before = disk.get(from);
                String to = place(() -> vault.move("/a", "/b/c", Stop.NEVER));
                byte[] half = disk.get(to);
                int at = old * (half.length - 4096);
                System.arraycopy(before, at, half, at, 4096);
                disk.set(to, half);
                again();
                Checkup.tidy(vault, Stop.NEVER);
                Check.same(Arrays.asList("b"), TamperTest.names(vault, "/"));
                Check.same(Arrays.asList("One of the two labels of /b/c was written again."), check().repaired);
                byte[] now = disk.get(to);
                Check.same(half.length, now.length);
                Arrays.fill(now, half.length - 4096 - at, half.length - at, (byte) 0);
                disk.set(to, now);
                Check.that(vault.stat("/b/c", Stop.NEVER) != null, "so the other one can break now");
                vault.delete("/b/c", Stop.NEVER);
            }
        }
    }

    @Test
    public void damagedContentsAreNamed() throws Exception {
        vault.makeFolder("/f", Stop.NEVER);
        TamperTest.write(vault, "/f/good", SourceContract.bytes(200_000, 1));
        String p = place(() -> TamperTest.write(vault, "/f/bad", SourceContract.bytes(200_000, 2)));
        String q = place(() -> TamperTest.write(vault, "/cut", SourceContract.bytes(10, 2)));
        byte[] b = disk.get(p), c = disk.get(q);
        b[150_000] ^= 1;
        disk.set(p, b);
        disk.set(q, Arrays.copyOf(c, c.length - 1));
        again();
        Checkup.Result r = check();
        Check.same(Arrays.asList("/f/bad"), r.damaged, "only the second label of the other one was cut");
        Check.same(c.length, disk.get(q).length);
        Check.same(SourceContract.bytes(10, 2), TamperTest.read(vault, "/cut"));
        disk.set(q, Arrays.copyOf(c, 4096 + 25));
        r = check();
        r.damaged.sort(null);
        Check.same(Arrays.asList("/cut", "/f/bad"), r.damaged);
        Check.that(!r.whole(), "not whole");
        Check.same(b, disk.get(p), "the file is left as it is, somebody may still want the rest of it");
    }

    @Test
    public void unreadableItems() throws Exception {
        String p = place(() -> TamperTest.write(vault, "/a", new byte[5])), q = place(() -> TamperTest.write(vault, "/b", new byte[5]));
        byte[] good = disk.get(p), bad = good.clone();
        Arrays.fill(bad, (byte) 9);
        disk.set(p, bad);
        Checkup.Result r = check();
        Check.same(Arrays.asList(p), r.unreadable);
        // It can be read again, so it must not be deleted.
        disk.set(p, good);
        Checkup.deleteUnreadable(vault, r.unreadable);
        Check.same(Arrays.asList("a", "b"), TamperTest.names(vault, "/"));
        disk.set(p, bad);
        Checkup.deleteUnreadable(vault, Arrays.asList(p, q));
        Check.same(Arrays.asList("b"), TamperTest.names(vault, "/"));
        Check.that(!disk.files().contains(p) && check().whole(), "whole again");
    }

    @Test
    public void thingsInAWrongPlaceGoBack() throws Exception {
        vault.makeFolder("/a", Stop.NEVER);
        vault.makeFolder("/b", Stop.NEVER);
        String x = place(() -> TamperTest.write(vault, "/a/x", new byte[] {1})), y = place(() -> TamperTest.write(vault, "/b/y", new byte[] {2}));
        String f = place(() -> vault.makeFolder("/b/f", Stop.NEVER));
        TamperTest.write(vault, "/b/f/z", new byte[] {3});
        // Somebody mixed up the names of two files and put a folder's file into another one.
        byte[] bx = take(x), by = take(y), bf = take(f);
        disk.set(x, by);
        disk.set(y, bx);
        disk.set(x.substring(0, x.lastIndexOf('/')) + f.substring(f.lastIndexOf('/')), bf);
        again();
        Checkup.Result r = check();
        Check.that(r.whole(), "nothing is lost");
        Check.same(3, r.repaired.size());
        Check.same(new byte[] {3}, TamperTest.read(vault, "/b/f/z"));
        // Each of the two was in the other's way, so the first one that moved has an addition to its name.
        List<String> inA = TamperTest.names(vault, "/a"), inB = TamperTest.names(vault, "/b");
        Check.same("1 2", inA.size() + " " + inB.size());
        Check.same("f", inB.remove(0));
        Check.that(inA.get(0).equals("x") != inB.get(0).equals("y"), inA + " " + inB);
        Check.same(new byte[] {1}, TamperTest.read(vault, "/a/" + inA.get(0)));
        Check.same(new byte[] {2}, TamperTest.read(vault, "/b/" + inB.get(0)));
    }

    @Test
    public void foldersThatNobodyLeadsTo() throws Exception {
        String a = place(() -> vault.makeFolder("/a", Stop.NEVER));
        vault.makeFolder("/a/b", Stop.NEVER);
        TamperTest.write(vault, "/a/b/x", new byte[] {1});
        TamperTest.write(vault, "/a/y", new byte[] {2});
        disk.remove(a);
        again();
        Check.same(0, TamperTest.names(vault, "/").size());
        Checkup.Result r = check();
        Check.that(r.whole() && r.repaired.size() == 1, "nothing is lost: " + r.repaired);
        Check.same(Arrays.asList("Recovered folder"), TamperTest.names(vault, "/"));
        Check.same(new byte[] {1}, TamperTest.read(vault, "/Recovered folder/b/x"));
        Check.same(new byte[] {2}, TamperTest.read(vault, "/Recovered folder/y"));
    }

    @Test
    public void foldersOnlyInsideEachOther() throws Exception {
        String x = place(() -> vault.makeFolder("/x", Stop.NEVER)), y = place(() -> vault.makeFolder("/y", Stop.NEVER));
        TamperTest.write(vault, "/x/1", new byte[] {1});
        TamperTest.write(vault, "/y/2", new byte[] {2});
        String yInX = place(() -> vault.move("/y", "/x/y", Stop.NEVER));
        byte[] old = disk.get(yInX);
        vault.move("/x/y", "/y", Stop.NEVER);
        String xInY = place(() -> vault.move("/x", "/y/x", Stop.NEVER));
        disk.set(yInX, old);
        disk.remove(y);
        again();
        Check.same(0, TamperTest.names(vault, "/").size());
        Check.that(!disk.files().contains(x) && disk.files().contains(xInY), "the test is what it says");
        Checkup.Result r = check();
        Check.that(r.whole() && !r.repaired.isEmpty(), "nothing is lost: " + r.repaired);
        StringBuilder all = new StringBuilder();
        CrashTest.content(vault).forEach((path, what) -> {
            if (!what.equals("folder")) all.append(path.substring(path.lastIndexOf('/') + 1)).append(' ');
        });
        Check.same(3, all.length() - 1, "both files are back: " + all);
    }

    @Test
    public void aFolderWhoseContentsAreGone() throws Exception {
        vault.makeFolder("/a", Stop.NEVER);
        vault.makeFolder("/a/b", Stop.NEVER);
        TamperTest.write(vault, "/a/b/x", new byte[] {1});
        Set<String> before = disk.folders();
        vault.makeFolder("/c", Stop.NEVER);
        Set<String> c = new TreeSet<>(disk.folders());
        c.removeAll(before);
        disk.remove(c.iterator().next());
        again();
        Check.fails(Kind.DAMAGED, () -> TamperTest.names(vault, "/c"));
        TamperTest.write(vault, "/c/new", new byte[] {1});
        Check.same(Arrays.asList("new"), TamperTest.names(vault, "/c"), "something can go in at once");
        vault.delete("/c/new", Stop.NEVER);
        disk.remove(c.iterator().next());
        Checkup.Result r = check();
        Check.same(Arrays.asList("/c"), r.gone);
        Check.same(0, TamperTest.names(vault, "/c").size());
    }

    @Test
    public void keyFilesAreWrittenAgain() throws Exception {
        String own = Vault.ownKey(vault.keyFile().vault);
        for (String n : new String[] {Vault.KEY, own}) {
            byte[] good = disk.get(n), bad = good.clone();
            bad[100] ^= 1;
            disk.set(n, bad);
            Checkup.Result r = check();
            Check.that(r.whole() && r.repaired.size() == 1, n);
            Check.same(good, disk.get(n));
            disk.remove(n);
            Check.fails(Kind.LOCKED, this::check);
            again();
            Check.same(good, disk.get(n), "the next opening puts it back");
        }
        disk.set(Vault.KEY, new byte[KeyFile.SIZE]);
        disk.set(own, new byte[0]);
        Check.same(1, check().repaired.size());
        Check.same(vault.keyFile().bytes(), disk.get(Vault.KEY));
        Check.same(vault.keyFile().bytes(), disk.get(own));
    }
}
