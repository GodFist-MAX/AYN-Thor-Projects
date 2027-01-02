package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;

/**
 * Other apps, computers and the app's own queue do something to the folder of a vault that is open. Nothing of the vault
 * gets lost by that, nothing of it is written to a place where nobody finds it, and what lies there now stays as it is.
 */
public class MovedVaultTest {
    private static final char[] PASSWORD = "nine green boats".toCharArray(), OTHER = "one old lamp".toCharArray();

    private interface Way {
        /** Returns where the vault is after that. */
        File goes(File folder) throws IOException;
    }

    private interface Change {
        void on(VaultSource s) throws IOException;
    }

    private final File place = Check.folder();
    private final Map<String, Way> ways = new LinkedHashMap<>();
    private final Map<String, Change> changes = new LinkedHashMap<>();

    public MovedVaultTest() {
        ways.put("renamed", f -> renamed(f, "Yours"));
        ways.put("the folder above it renamed", f -> new File(renamed(f.getParentFile(), "other " + n), f.getName()));
        ways.put("another vault in its place", f -> {
            File to = renamed(f, "Yours");
            fill(made(f, OTHER)).lock();
            return to;
        });
        ways.put("another vault with the same password in its place", f -> {
            File to = renamed(f, "Yours");
            fill(made(f, PASSWORD)).lock();
            return to;
        });
        ways.put("an empty folder in its place", f -> {
            File to = renamed(f, "Yours");
            Check.that(f.mkdir(), "folder");
            return to;
        });
        ways.put("somebody else's files in its place", f -> {
            File to = renamed(f, "Yours");
            for (String d : new String[] {"data", "new"}) Check.that(new File(f, d).mkdirs(), d);
            Files.write(new File(f, "vault.key").toPath(), new byte[168]);
            Files.write(new File(f, "data/x").toPath(), new byte[9000]);
            return to;
        });
        ways.put("its key files went first", f -> {
            File to = new File(f.getParentFile(), "Yours");
            Check.that(to.mkdir(), "folder");
            for (File k : f.listFiles()) if (Vault.isKey(k.getName())) Check.that(k.renameTo(new File(to, k.getName())), k.getName());
            return to;
        });

        changes.put("a new file", s -> SourceContract.write(s, "/new", new byte[3], false));
        changes.put("a new file in a folder", s -> SourceContract.write(s, "/Papers/new", new byte[3], false));
        changes.put("a new version", s -> SourceContract.write(s, "/Papers/a", new byte[3], true));
        changes.put("a new folder", s -> s.makeFolder("/Papers/new", Stop.NEVER));
        changes.put("another name", s -> s.move("/Papers/a", "/Papers/b", Stop.NEVER));
        changes.put("another name for a folder", s -> s.move("/Papers", "/Taxes", Stop.NEVER));
        changes.put("a deletion", s -> s.delete("/Papers/a", Stop.NEVER));
        changes.put("another date", s -> s.setTime("/Papers/a", 5, Stop.NEVER));
        changes.put("another password", s -> s.changePassword("a third one".toCharArray()));
        changes.put("a check", s -> s.check((p, n, of) -> { }, Stop.NEVER));
        changes.put("a deletion of what nobody can read", s -> s.deleteUnreadable(Arrays.asList("data/x")));
        changes.put("a look around", s -> s.list("/Papers", i -> { }, Stop.NEVER));
        changes.put("a question for something that isn't there", s -> s.stat("/Papers/nothing", Stop.NEVER));
    }

    private static File renamed(File f, String name) {
        File to = new File(f.getParentFile(), name);
        Check.that(f.renameTo(to), name);
        return to;
    }

    private static VaultSource made(File folder, char[] password) throws IOException {
        Check.that(folder.mkdirs(), folder.getPath());
        Vault.create(new FolderDisk(folder), password, SlowKeyTest.QUICK, "").close();
        VaultSource s = new VaultSource("vault-moved", folder);
        Check.that(s.unlock(password, null), "the password");
        return s;
    }

    private static VaultSource fill(VaultSource s) throws IOException {
        s.makeFolder("/Papers", Stop.NEVER);
        SourceContract.write(s, "/Papers/a", SourceContract.bytes(300, 1), false);
        SourceContract.write(s, "/b", SourceContract.bytes(70_000, 2), false);
        return s;
    }

    private static Map<String, String> content(File folder, char[] password) throws IOException {
        Vault v = Vault.open(new FolderDisk(folder), password, null);
        Check.that(v != null, "the password still opens it");
        Map<String, String> all = CrashTest.content(v);
        v.close();
        return all;
    }

    /** Every file and folder in here, with its bytes. */
    private static Map<String, String> bytes(File folder) throws IOException {
        Map<String, String> all = new TreeMap<>();
        bytes(folder, "", all);
        // A file that is still being written goes along with the folder. It has no place in the vault yet.
        all.keySet().removeIf(p -> p.matches(".*/new/[a-z2-7]{26}"));
        return all;
    }

    private static void bytes(File f, String path, Map<String, String> all) throws IOException {
        all.put(path, f.isDirectory() ? "folder" : Arrays.hashCode(Files.readAllBytes(f.toPath())) + ", " + f.length());
        File[] in = f.listFiles();
        if (in != null) for (File i : in) bytes(i, path + "/" + i.getName(), all);
    }

    private int n;

    /** Returns what the vault told the user. */
    private String locksItself(String what, Way way, Change before, Change after) throws IOException {
        File folder = new File(place, n++ + "/Mine");
        VaultSource s = fill(made(folder, PASSWORD));
        List<String> told = new ArrayList<>();
        s.onLost(told::add);
        before.on(s);
        File above = folder.getParentFile().getParentFile();
        way.goes(folder);
        Map<String, String> then = bytes(above);
        Check.fails(Kind.LOCKED, () -> after.on(s));
        Check.same(then, bytes(above), what + ": nothing was written");
        Check.that(!s.isUnlocked(), what + ": it has locked itself");
        Check.same(1, told.size(), what + ": sentences for the user");
        return told.get(0);
    }

    @Test(seconds = 300)
    public void everyChangeLooksFirst() throws IOException {
        for (Map.Entry<String, Way> w : ways.entrySet()) {
            for (Map.Entry<String, Change> c : changes.entrySet()) {
                String what = w.getKey() + ", then " + c.getKey();
                String said = locksItself(what, w.getValue(), s -> { }, c.getValue());
                Check.that(said.endsWith("So the vault has locked itself."), what + ": " + said);
            }
        }
    }

    /** The work began when the folder was still there. */
    @Test(seconds = 300)
    public void alsoAtTheEndOfAFile() throws IOException {
        for (Map.Entry<String, Way> w : ways.entrySet()) {
            FileSink[] out = {null};
            locksItself(w.getKey() + " while a file is written", f -> {
                File to = w.getValue().goes(f);
                out[0].write(new byte[3]);
                return to;
            }, s -> out[0] = s.write("/Papers/new", 3, false, Stop.NEVER), s -> out[0].commit());
            out[0].close();
        }
    }

    /** Programs that move the key files last leave no other sign than this. */
    @Test
    public void itsFilesWentFirst() throws IOException {
        Way way = f -> {
            File to = new File(f.getParentFile(), "Yours");
            Check.that(to.mkdir() && new File(f, "data").renameTo(new File(to, "data")) && new File(f, "data").mkdir(), "moved");
            return to;
        };
        for (Change c : Arrays.<Change>asList(s -> SourceContract.write(s, "/new", new byte[3], false), s -> s.makeFolder("/new", Stop.NEVER))) {
            String said = locksItself("its files went first", way, s -> { }, c);
            Check.that(said.contains("a part of this vault"), said);
        }
    }

    /** The vault itself has everything, wherever it is now. */
    @Test
    public void everythingIsAtTheNewPlace() throws IOException {
        for (Map.Entry<String, Way> w : ways.entrySet()) {
            if (w.getKey().equals("its key files went first")) continue;
            File folder = new File(place, n++ + "/Mine");
            VaultSource s = fill(made(folder, PASSWORD));
            Map<String, String> before = CrashTest.content(Vault.open(new FolderDisk(folder), PASSWORD, null));
            File now = w.getValue().goes(folder);
            Check.fails(Kind.LOCKED, () -> SourceContract.write(s, "/new", new byte[3], false));
            Check.same(before, content(now, PASSWORD), w.getKey());
            s.folder(now);
            Check.that(s.unlock(PASSWORD, null), "opens at the new place");
            SourceContract.write(s, "/new", new byte[3], false);
            s.lock();
            Check.that(content(now, PASSWORD).containsKey("/new"), "and works there");
        }
    }

    /** Somebody puts a backup back while the vault is open. It is the same vault, so it stays open, and what is saved from then on is in it. */
    @Test
    public void itsOwnBackupInItsPlace() throws IOException {
        for (Copies.There there : Copies.There.values()) {
            File folder = new File(place, n++ + "/Mine"), backup = new File(place, n + "/Backup");
            VaultSource s = fill(made(folder, PASSWORD));
            s.makeFolder("/Photos", Stop.NEVER);
            Check.that(backup.getParentFile().mkdir(), "folder");
            Copies.copy(folder, backup);
            // Since then, one folder is another one with the same name, and one is new.
            s.delete("/Photos", Stop.NEVER);
            s.makeFolder("/Photos", Stop.NEVER);
            SourceContract.write(s, "/Photos/one", new byte[1], false);
            s.makeFolder("/Films", Stop.NEVER);
            s.list("/Films", i -> { }, Stop.NEVER);
            if (there == Copies.There.REPLACE) {
                renamed(folder, "Away");
                Copies.copy(backup, folder);
            } else {
                Copies.merge(backup, folder, there);
            }
            SourceContract.write(s, "/Photos/two", new byte[2], false);
            if (there == Copies.There.REPLACE) Check.fails(Kind.NOT_FOUND, () -> SourceContract.write(s, "/Films/three", new byte[3], false));
            else SourceContract.write(s, "/Films/three", new byte[3], false);
            Check.that(s.isUnlocked(), "still open");
            s.lock();
            Map<String, String> now = content(folder, PASSWORD);
            Check.that(now.containsKey("/Photos/two"), there + ": " + now.keySet());
            Check.that(now.containsKey("/b") && now.containsKey("/Papers/a"), "and everything else");
        }
    }

    /** The same path in other letters is the same folder on a card. */
    @Test
    public void onlyTheListHasAnotherPath() throws IOException {
        File folder = new File(place, "Mine");
        VaultSource s = made(folder, PASSWORD);
        s.folder(new File(place, "mine"));
        Check.that(s.isUnlocked(), "still open");
        s.folder(new File(place, "./Mine"));
        Check.that(s.isUnlocked(), "still open");
        s.folder(new File(place, "Yours"));
        Check.that(!s.isUnlocked(), "another folder");
        Check.same(new File(place, "Yours"), s.keptIn());
    }

    // The queue locks it before it moves the folder

    @Test
    public void staysLockedWhileItsFolderMoves() throws IOException {
        File folder = new File(place, "Mine");
        VaultSource s = fill(made(folder, PASSWORD));
        Check.same(folder, s.keptIn());
        List<Boolean> free = new ArrayList<>();
        s.onFree(() -> free.add(!s.isHeld()));
        Closeable one = s.lock(Stop.NEVER), two = s.lock(Stop.NEVER);
        Check.that(!s.isUnlocked() && s.isHeld(), "locked");
        Check.same(folder, s.keptIn());
        Check.fails(Kind.DENIED, () -> s.unlock(PASSWORD, null));
        one.close();
        one.close();
        Check.fails(Kind.DENIED, () -> s.unlock(PASSWORD, null));
        File now = renamed(folder, "Yours");
        s.folder(now);
        Check.same(0, free.size());
        two.close();
        two.close();
        Check.same(Arrays.asList(true), free);
        Check.that(!s.isUnlocked(), "only the user unlocks it");
        Check.that(s.unlock(PASSWORD, null), "opens at the new place");
        Check.same(70_000L, s.stat("/b", Stop.NEVER).size);
        s.lock();
    }

    @Test
    public void waitsForLongWorkInIt() throws Exception {
        VaultSource s = made(new File(place, "Mine"), PASSWORD);
        Closeable work = s.busy();
        StopSwitch stop = new StopSwitch();
        List<String> order = new ArrayList<>();
        CountDownLatch waits = new CountDownLatch(1), done = new CountDownLatch(2);
        Thread queue = new Thread(() -> {
            waits.countDown();
            try (Closeable held = s.lock(Stop.NEVER)) {
                synchronized (order) {
                    order.add("locked " + !s.isUnlocked());
                }
            } catch (IOException e) {
                order.add(e.toString());
            }
            done.countDown();
        });
        Thread stopped = new Thread(() -> {
            try {
                s.lock(stop).close();
            } catch (StoppedException e) {
                synchronized (order) {
                    order.add("stopped");
                }
            } catch (IOException e) {
                order.add(e.toString());
            }
            done.countDown();
        });
        queue.start();
        stopped.start();
        waits.await();
        Thread.sleep(300);
        stop.stop();
        stopped.join();
        SourceContract.write(s, "/a", new byte[3], false);
        synchronized (order) {
            order.add("written");
        }
        work.close();
        done.await();
        Check.same(Arrays.asList("stopped", "written", "locked true"), order);
        Check.that(s.unlock(PASSWORD, null), "nothing keeps it locked");
        s.lock();
    }
}
