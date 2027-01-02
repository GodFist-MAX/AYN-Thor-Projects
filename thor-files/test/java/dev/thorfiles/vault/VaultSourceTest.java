package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** The vault as the rest of the app sees it, in real folders. */
public class VaultSourceTest {
    private static final char[] PASSWORD = "three blue otters".toCharArray();

    private final File folder = new File(Check.folder(), "My vault");
    private final VaultSource s = vault(folder);

    private static VaultSource vault(File folder) {
        try {
            Check.that(folder.mkdir(), "folder");
            Vault.create(new FolderDisk(folder), PASSWORD, PasswordTest.QUICK, "What this is").close();
            VaultSource s = new VaultSource("vault-1", folder);
            Check.that(s.unlock(PASSWORD, null), "the password");
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    public void keepsTheContract() throws IOException {
        SourceContract.writing(s, "/");
        s.makeFolder("/Photos");
        s.makeFolder("/Photos/2026");
        SourceContract.writing(s, "/Photos/2026");
        Check.same("My vault", s.name());
        Check.that(s.can().contains(Can.PRIVATE), "private");
    }

    @Test
    public void everythingIsThereAfterLockingAndOpening() throws IOException {
        byte[] data = SourceContract.bytes(200_000, 5);
        s.makeFolder("/Papers");
        SourceContract.write(s, "/Papers/contract.pdf", data, false);
        s.setTime("/Papers/contract.pdf", 1_234_567_890_123L);
        s.lock();
        for (Check.Body b : Arrays.<Check.Body>asList(() -> s.stat("/", Stop.NEVER), () -> s.list("/", i -> { }, Stop.NEVER),
                () -> s.open("/Papers/contract.pdf", Stop.NEVER), () -> s.write("/x", 1, false, Stop.NEVER), () -> s.makeFolder("/x"),
                () -> s.move("/Papers", "/x"), () -> s.delete("/Papers"), () -> s.setTime("/Papers", 1), () -> s.space("/"))) {
            Check.fails(Kind.LOCKED, b);
        }
        Check.that(!s.unlock("three blue otter".toCharArray(), null), "a wrong password");
        Check.that(!s.isUnlocked(), "still locked");
        Check.that(s.unlock(PASSWORD, null), "the right password");
        Check.same(data, SourceContract.read(s, "/Papers/contract.pdf"));
        Check.same(FileItem.file("/Papers/contract.pdf", data.length, 1_234_567_890_123L), s.stat("/Papers/contract.pdf", Stop.NEVER));
        Check.same(1, SourceContract.list(s, "/Papers").size());
    }

    /** Copying the folder is all that is needed. The id and the folder's name are only this device's. */
    @Test
    public void opensSomewhereElse() throws IOException {
        byte[] data = SourceContract.bytes(70_000, 6);
        s.makeFolder("/a");
        s.makeFolder("/a/empty");
        SourceContract.write(s, "/a/b.bin", data, false);
        s.lock();
        File other = new File(Check.folder(), "Copied");
        copy(folder, other);
        VaultSource t = new VaultSource("vault-2", other);
        Check.that(t.unlock(PASSWORD, null), "the password");
        Check.same(data, SourceContract.read(t, "/a/b.bin"));
        Check.same(new HashSet<>(Arrays.asList("b.bin", "empty")), SourceContract.list(t, "/a").keySet());
        t.lock();
    }

    static void copy(File from, File to) throws IOException {
        if (!from.isDirectory()) {
            Files.copy(from.toPath(), to.toPath());
            return;
        }
        Check.that(to.mkdir(), "folder");
        for (File f : from.listFiles()) copy(f, new File(to, f.getName()));
    }

    /** Nothing of what was put in can be found in the folder: no contents, no name, no kind of file. */
    @Test
    public void nothingCanBeReadFromOutside() throws IOException {
        String text = "The treasure is under the third palm tree.";
        byte[] line = text.getBytes(StandardCharsets.UTF_8);
        byte[] data = new byte[line.length * 3000];
        for (int i = 0; i < data.length; i++) data[i] = line[i % line.length];
        s.makeFolder("/Secret island");
        SourceContract.write(s, "/Secret island/treasure map.txt", data, false);
        s.move("/Secret island/treasure map.txt", "/Secret island/old map.txt");
        s.lock();
        List<File> all = new ArrayList<>();
        collect(folder, all);
        Check.that(all.size() >= 6, all.size() + " files");
        for (File f : all) {
            String bytes = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1).toLowerCase();
            for (String word : new String[] {"treasure", "palm", "island", "map", ".txt", "otter"}) {
                if (word.length() > 3) Check.that(!bytes.contains(word), "“" + word + "” in " + f);
                Check.that(!f.getPath().substring(folder.getPath().length()).contains(word) || f.getName().equals(Vault.README), f.getPath());
            }
        }
    }

    static void collect(File in, List<File> out) {
        for (File f : in.listFiles()) {
            if (f.isDirectory()) collect(f, out);
            else out.add(f);
        }
    }

    @Test
    public void namesThatOtherStorageDoesNotHave() throws IOException {
        String[] names = {"12:30?.txt", "a\\b", "line\nbreak", " ", "con", "A.txt", "a.txt", "é", "e\u0301", "🦦", ".hidden", "trailing dot.",
            "x".repeat(1024), "ü".repeat(512), "name.thorfiles-part"};
        byte[] data = {1, 2, 3};
        for (String n : names) SourceContract.write(s, "/" + n, data, false);
        Check.same(new HashSet<>(Arrays.asList(names)), SourceContract.list(s, "/").keySet());
        s.makeFolder("/f");
        for (String n : names) {
            s.move("/" + n, "/f/" + n);
            Check.same(data, SourceContract.read(s, "/f/" + n));
        }
        Check.fails(Kind.BAD_NAME, () -> s.makeFolder("/" + "x".repeat(1025)));
        Check.fails(Kind.BAD_NAME, () -> s.write("/" + "ü".repeat(513), 1, false, Stop.NEVER));
        Check.fails(Kind.BAD_NAME, () -> s.move("/f", "/half \ud83e"));
        Check.fails(IllegalArgumentException.class, () -> s.stat("/../x", Stop.NEVER));
        Check.same(1, SourceContract.list(s, "/").size());
    }

    @Test
    public void foldersMoveWithWhatIsInThem() throws IOException {
        s.makeFolder("/a");
        s.makeFolder("/a/b");
        s.makeFolder("/c");
        SourceContract.write(s, "/a/b/f", new byte[] {7}, false);
        Check.fails(Kind.UNSUPPORTED, () -> s.move("/a", "/a/b/a"));
        Check.fails(Kind.UNSUPPORTED, () -> s.move("/a", "/a/x"));
        s.move("/a", "/c/a");
        Check.same(null, s.stat("/a/b/f", Stop.NEVER));
        Check.same(new byte[] {7}, SourceContract.read(s, "/c/a/b/f"));
        s.move("/c/a/b", "/b");
        Check.same(new byte[] {7}, SourceContract.read(s, "/b/f"));
        Check.same(0, SourceContract.list(s, "/c/a").size());
        s.makeFolder("/a");
        Check.same(0, SourceContract.list(s, "/a").size(), "a new folder with an old name");
        Check.fails(Kind.DENIED, () -> s.move("/", "/x"));
        Check.fails(Kind.DENIED, () -> s.delete("/"));
        Check.fails(Kind.UNSUPPORTED, () -> s.open("/a", Stop.NEVER));
        Check.fails(Kind.UNSUPPORTED, () -> s.open("/", Stop.NEVER));
        Check.fails(Kind.NOT_FOUND, () -> s.list("/b/f", i -> { }, Stop.NEVER));
        Check.fails(Kind.NOT_FOUND, () -> s.list("/nowhere", i -> { }, Stop.NEVER));
        Check.fails(Kind.EXISTS, () -> s.write("/a", 1, true, Stop.NEVER));
    }

    @Test
    public void aFileThatArrivesInPiecesOfAnySize() throws IOException {
        byte[] data = SourceContract.bytes(400_000, 8);
        try (FileSink out = s.write("/x", -1, false, Stop.NEVER)) {
            for (int at = 0, n = 0; at < data.length; at += n) {
                n = Math.min(data.length - at, 1 + at % 9973 * 7);
                out.write(data, at, n);
            }
            out.commit();
            out.commit();
        }
        Check.same(data, SourceContract.read(s, "/x"));
    }

    @Test(seconds = 300)
    public void tenThousandFiles() throws IOException {
        int n = 10_000;
        s.makeFolder("/many");
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) SourceContract.write(s, "/many/" + i, new byte[0], false);
        long t1 = System.nanoTime();
        Set<String> names = new HashSet<>();
        s.list("/many", i -> names.add(i.name), Stop.NEVER);
        long t2 = System.nanoTime();
        Check.same(n, names.size());
        System.out.println("      " + n + " empty files: written in " + (t1 - t0) / 1_000_000 + " ms, listed in " + (t2 - t1) / 1_000_000 + " ms");
        StopSwitch stop = new StopSwitch();
        AtomicInteger seen = new AtomicInteger();
        Check.fails(StoppedException.class, () -> s.list("/many", i -> {
            if (seen.incrementAndGet() == 100) stop.stop();
        }, stop));
        Check.that(seen.get() < n, "stopped after " + seen);
    }

    @Test
    public void onlyOneOfManyWritersGetsTheName() throws Exception {
        int n = 12;
        CountDownLatch go = new CountDownLatch(1), done = new CountDownLatch(n);
        AtomicInteger won = new AtomicInteger(), lost = new AtomicInteger();
        for (int i = 0; i < n; i++) {
            byte[] data = SourceContract.bytes(100_000, i);
            new Thread(() -> {
                try (FileSink out = s.write("/same", data.length, false, Stop.NEVER)) {
                    out.write(data);
                    go.await();
                    out.commit();
                    won.incrementAndGet();
                } catch (SourceException e) {
                    if (e.kind == Kind.EXISTS) lost.incrementAndGet();
                } catch (IOException | InterruptedException ignored) {
                    // Counts as neither, which the check below finds.
                }
                done.countDown();
            }).start();
        }
        Thread.sleep(100);
        go.countDown();
        done.await();
        Check.same(1, won.get(), "writers that got the name");
        Check.same(n - 1, lost.get(), "writers that were told");
        Check.same(0, new File(folder, "new").list().length, "unfinished files");
    }

    /** Reading, writing, renaming and listing at the same time, and then the lock comes. */
    @Test
    public void manyThingsAtOnceAndThenTheLock() throws Exception {
        byte[] data = SourceContract.bytes(300_000, 9);
        for (int i = 0; i < 6; i++) {
            s.makeFolder("/" + i);
            SourceContract.write(s, "/" + i + "/f", data, false);
        }
        AtomicReference<Throwable> wrong = new AtomicReference<>();
        AtomicInteger rounds = new AtomicInteger();
        List<Thread> all = new ArrayList<>();
        for (int t = 0; t < 6; t++) {
            String at = "/" + t;
            Thread w = new Thread(() -> {
                try {
                    for (int i = 0; ; i++) {
                        s.move(at + "/f", at + "/g" + i);
                        Check.same(data, SourceContract.read(s, at + "/g" + i));
                        SourceContract.write(s, at + "/h", data, true);
                        s.setTime(at + "/h", i);
                        Check.same(new HashSet<>(Arrays.asList("g" + i, "h")), SourceContract.list(s, at).keySet());
                        s.move(at + "/g" + i, at + "/f");
                        s.delete(at + "/h");
                        rounds.incrementAndGet();
                    }
                } catch (SourceException e) {
                    if (e.kind != Kind.LOCKED) wrong.compareAndSet(null, e);
                } catch (Throwable e) {
                    wrong.compareAndSet(null, e);
                }
            });
            all.add(w);
            w.start();
        }
        Thread.sleep(700);
        s.lock();
        for (Thread w : all) w.join(20_000);
        if (wrong.get() != null) throw new AssertionError("something else than the lock ended the work", wrong.get());
        Check.that(rounds.get() > 6, rounds + " rounds");
        Check.that(s.unlock(PASSWORD, null), "opens again");
        s.tidy(Stop.NEVER);
        Checkup.Result r = s.check((p, n, of) -> { }, Stop.NEVER);
        Check.that(r.whole(), "damaged " + r.damaged + ", gone " + r.gone + ", unreadable " + r.unreadable + ", " + r.stuck);
        Check.same(Collections.emptyList(), r.repaired);
        for (int i = 0; i < 6; i++) {
            Map<String, FileItem> in = SourceContract.list(s, "/" + i);
            in.remove("h");
            Check.same(1, in.size(), "the file that was only moved about");
            Check.same(data, SourceContract.read(s, in.values().iterator().next().path));
        }
    }

    @Test
    public void theLockEndsWhatIsOpen() throws IOException {
        byte[] data = SourceContract.bytes(100, 1);
        SourceContract.write(s, "/a", data, false);
        SeekableByteChannel in = s.open("/a", Stop.NEVER);
        ByteBuffer one = ByteBuffer.allocate(1);
        Check.same(1, in.read(one));
        FileSink out = s.write("/b", 3, false, Stop.NEVER);
        out.write(1);
        s.lock();
        Check.fails(Kind.LOCKED, () -> in.read(ByteBuffer.allocate(1)));
        Check.fails(Kind.LOCKED, () -> out.write(1));
        Check.fails(Kind.LOCKED, out::commit);
        out.close();
        in.close();
        Check.same(0, new File(folder, "new").list().length, "unfinished files");
    }

    @Test
    public void stopEndsReadingAndWriting() throws IOException {
        SourceContract.write(s, "/a", SourceContract.bytes(100, 1), false);
        StopSwitch stop = new StopSwitch();
        SeekableByteChannel in = s.open("/a", stop);
        FileSink out = s.write("/b", 10, false, stop);
        stop.stop();
        Check.fails(StoppedException.class, () -> in.read(ByteBuffer.allocate(1)));
        Check.fails(StoppedException.class, () -> out.write(1));
        Check.fails(StoppedException.class, out::commit);
        out.close();
        Check.same(1, SourceContract.list(s, "/").size(), "files after the stop");
        Check.same(0, new File(folder, "new").list().length, "unfinished files");
    }

    @Test
    public void tellsAboutChanges() throws IOException {
        s.makeFolder("/a");
        AtomicInteger top = new AtomicInteger(), a = new AtomicInteger();
        Closeable w = s.watch("/", top::incrementAndGet);
        s.watch("/a", a::incrementAndGet);
        SourceContract.write(s, "/a/x", new byte[3], false);
        Check.same("0 1", top + " " + a);
        s.move("/a/x", "/x");
        Check.same("1 2", top + " " + a);
        s.move("/x", "/y");
        s.setTime("/y", 5);
        s.delete("/y");
        Check.same("4 2", top + " " + a);
        w.close();
        s.makeFolder("/b");
        Check.same("4 2", top + " " + a);
        s.lock();
        Check.same("4 3", top + " " + a);
    }

    @Test
    public void aPulledCardIsOffline() throws IOException {
        SourceContract.write(s, "/a", new byte[3], false);
        File away = new File(folder.getParentFile(), "away");
        Check.that(folder.renameTo(away), "pulled");
        Check.fails(Kind.OFFLINE, () -> s.stat("/a", Stop.NEVER));
        Check.fails(Kind.OFFLINE, () -> s.list("/", i -> { }, Stop.NEVER));
        Check.fails(Kind.OFFLINE, () -> s.open("/a", Stop.NEVER));
        Check.fails(Kind.OFFLINE, () -> s.write("/b", 1, false, Stop.NEVER));
        Check.fails(Kind.OFFLINE, () -> s.delete("/a"));
        s.lock();
        Check.fails(Kind.OFFLINE, () -> s.unlock(PASSWORD, null));
        Check.that(away.renameTo(folder), "back");
        Check.that(s.unlock(PASSWORD, null), "opens again");
        Check.same(3L, s.stat("/a", Stop.NEVER).size);
    }

    @Test
    public void whatIsNoVault() throws IOException {
        File empty = Check.folder();
        Check.fails(Kind.NOT_FOUND, () -> VaultSource.look(empty));
        Check.fails(Kind.NOT_FOUND, () -> new VaultSource("v", empty).unlock(PASSWORD, null));
        Files.write(new File(empty, "vault.key").toPath(), "something else".getBytes(StandardCharsets.US_ASCII));
        Check.fails(Kind.NOT_FOUND, () -> VaultSource.look(empty));
        // A folder with something in it never becomes a vault.
        Check.fails(IllegalStateException.class, () -> Vault.create(new FolderDisk(empty), PASSWORD, PasswordTest.QUICK, ""));
        Check.same(1, empty.list().length);
    }

    @Test
    public void itsFolderExplainsItself() throws IOException {
        Set<String> names = new HashSet<>(Arrays.asList(folder.list()));
        Check.same(new HashSet<>(Arrays.asList("READ ME.txt", ".nomedia", "vault.key", "vault-copy.key", "data", "new")), names);
        Check.same("What this is", new String(Files.readAllBytes(new File(folder, "READ ME.txt").toPath()), StandardCharsets.UTF_8));
    }
}
