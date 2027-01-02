package dev.thorfiles.vault;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.Notes;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/** A vault as a place for files. It keeps its id, but only answers while the vault is unlocked: LOCKED otherwise. */
public final class VaultSource implements FileSource, Notes {
    /** What the ids of all vaults start with. */
    public static final String PREFIX = "vault";
    private static final Set<Can> CAN = Collections.unmodifiableSet(
            EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.SPACE, Can.WATCH, Can.PRIVATE));
    private static final Set<Can> CAN_READ = Collections.unmodifiableSet(EnumSet.of(Can.SPACE, Can.WATCH, Can.PRIVATE));

    private interface Use<T> {
        T of(Vault v) throws IOException;
    }

    private interface Act {
        void on(Vault v) throws IOException;
    }

    private interface Opening {
        Vault of(Disk disk) throws IOException;
    }

    /** Looks at the key file that a password has opened. If it throws, the vault stays locked, and nobody hears of it. */
    interface Fits {
        void check(KeyFile opened) throws IOException;
    }

    private static final class Watch {
        final String folder;
        final Runnable changed;

        Watch(String folder, Runnable changed) {
            this.folder = folder;
            this.changed = changed;
        }
    }

    private final String id;
    private final Consumer<VaultSource> check;
    private final List<Watch> watches = new CopyOnWriteArrayList<>();
    private final List<Runnable> noted = new CopyOnWriteArrayList<>();
    /** How many items of a folder nobody can read any more. Only for folders that have some. */
    private final Map<String, Integer> unreadable = new ConcurrentHashMap<>();
    private volatile File folder;
    private volatile Vault vault;
    /** The folder and the key file of the vault that is open, or was open last. */
    private volatile File opened;
    private volatile KeyFile key;
    private volatile Consumer<String> lost;
    private volatile Runnable free;
    private int busy;
    /** How many are just moving its folder. Whoever reads this may not have to wait for an unlock, so it is volatile. */
    private volatile int held;
    private boolean lockSoon;

    /** A locked vault that lies in this folder. Nothing is read before {@link #unlock}. */
    public VaultSource(String id, File folder) {
        this(id, folder, null);
    }

    /** Check is what the button above a folder with damaged items does, on the main thread. */
    public VaultSource(String id, File folder, Consumer<VaultSource> check) {
        this.id = id;
        this.folder = folder;
        this.check = check;
    }

    // The lock

    /** What is known about the vault in this folder without its password. Throws NOT_FOUND if there is none. */
    public static KeyFile look(File folder) throws IOException {
        return lookAll(folder).get(0);
    }

    /** The same for all of them. Two vaults share a folder after somebody has copied the one over the other. */
    static List<KeyFile> lookAll(File folder) throws IOException {
        return Vault.look(new FolderDisk(folder));
    }

    /** The ids of all vaults in a folder, also of those that only a later version of the app can open. */
    static List<byte[]> ids(File folder) throws IOException {
        return Vault.ids(new FolderDisk(folder));
    }

    /** Why a password didn't open the vault with this key file, in words for the user. */
    static String wrong(File folder, KeyFile key) {
        boolean newer = false;
        try {
            newer = Vault.isNewer(new FolderDisk(folder), key.vault);
        } catch (IOException e) {
            // Then the plain answer has to do.
        }
        return "This is not the password of this vault." + (newer ? " But a newer version of this app was used with it. If the password was changed there, only that version knows the new one." : "");
    }

    /** False if it is the wrong password. Takes about a second. The spare is the app's own copy of the key file, or null. */
    public boolean unlock(char[] password, KeyFile spare) throws IOException {
        return open(disk -> Vault.open(disk, password, spare), k -> { });
    }

    /** The same with several copies, and anyway is for a vault that is {@link Vault.Unsure}. */
    boolean unlock(char[] password, List<KeyFile> spares, boolean anyway, Fits fits) throws IOException {
        return open(disk -> Vault.open(disk, password, spares, anyway), fits);
    }

    /**
     * Unlocks it with the key that {@link #master} gave out. False if it takes the password this time, because the
     * key file in the folder isn't the one that the app knows.
     */
    public boolean unlock(byte[] master, KeyFile known) throws IOException {
        return open(disk -> Vault.open(disk, master, known), k -> { });
    }

    private boolean open(Opening how, Fits fits) throws IOException {
        synchronized (this) {
            if (vault != null) return true;
            if (held > 0) throw new SourceException(SourceException.Kind.DENIED, "The folder of this vault is just being moved, renamed or deleted. Open it when that is done.");
            Vault v = how.of(new FolderDisk(folder));
            if (v == null) return false;
            try {
                fits.check(v.keyFile());
            } catch (IOException | RuntimeException e) {
                v.close();
                throw e;
            }
            key = v.keyFile();
            opened = folder;
            vault = v;
        }
        changedAnywhere();
        // Whoever was told that it is locked doesn't watch any more, and is at the top since then.
        Events.changed(id, "/");
        return true;
    }

    /** Call this once after {@link #unlock}, on a thread of its own. Returns how many files it gave back after a crash. */
    public int tidy(Stop stop) throws IOException {
        Vault v = vault();
        int back = in(v, x -> Checkup.tidy(x, stop));
        if (back > 0) changedAnywhere();
        if (v.hasLost) noted.forEach(Runnable::run);
        return back;
    }

    /** Ends everything that still reads or writes in here. */
    public void lock() {
        Vault v;
        synchronized (this) {
            lockSoon = false;
            v = vault;
        }
        lock(v);
    }

    /** Returns false if another one is open now, or none. */
    private boolean lock(Vault v) {
        synchronized (this) {
            if (v == null || v != vault) return false;
            vault = null;
        }
        end(v);
        return true;
    }

    private void end(Vault v) {
        v.close();
        unreadable.clear();
        Events.locked(id);
    }

    /** Locks it once no long work uses it any more, so at once if none does. */
    public void lockSoon() {
        synchronized (this) {
            lockSoon = busy > 0 && vault != null;
            if (lockSoon) return;
        }
        lock();
    }

    public boolean isUnlocked() {
        return vault != null;
    }

    /** Why nothing in the open vault can be changed, in words for the user. Null if it can, or while it is locked. */
    String onlyReading() {
        Vault v = vault;
        return v == null ? null : v.onlyReading();
    }

    /** Whether long work, such as a copy, holds {@link #busy}. */
    public synchronized boolean isUsed() {
        return busy > 0;
    }

    @Override
    public Closeable busy() {
        synchronized (this) {
            busy++;
        }
        AtomicBoolean ended = new AtomicBoolean();
        return () -> {
            if (!ended.compareAndSet(false, true)) return;
            boolean now;
            synchronized (this) {
                busy--;
                now = busy == 0 && lockSoon;
                notifyAll();
            }
            if (now) lock();
        };
    }

    /** The folder with the encrypted files, also while the vault is locked. */
    @Override
    public File keptIn() {
        return folder();
    }

    @Override
    public Closeable lock(Stop stop) throws IOException {
        AtomicBoolean ended = new AtomicBoolean();
        Closeable hold = () -> {
            boolean now;
            synchronized (this) {
                if (!ended.compareAndSet(false, true)) return;
                held--;
                now = held == 0;
            }
            Runnable told = free;
            if (now && told != null) told.run();
        };
        boolean good = false;
        synchronized (this) {
            held++;
        }
        try {
            Vault v;
            synchronized (this) {
                while (busy > 0) {
                    stop.check();
                    wait(200);
                }
                v = vault;
                vault = null;
                lockSoon = false;
            }
            if (v != null) end(v);
            good = true;
            return hold;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            if (!good) hold.close();
        }
    }

    /** Whether somebody is just moving, renaming or deleting its folder. */
    boolean isHeld() {
        return held > 0;
    }

    /** Runs when that is over. On any thread. */
    void onFree(Runnable told) {
        free = told;
    }

    /** Hears why, in one sentence, when the vault has locked itself because its folder is gone. On any thread. */
    void onLost(Consumer<String> told) {
        lost = told;
    }

    public KeyFile keyFile() throws IOException {
        return vault().keyFile();
    }

    /**
     * Whether the vault would lose something if a piece of a vault went away in this folder. A vault that is neither open
     * nor in use can go wherever the user wants. Home is null if these aren't plain files. The ids are those of the vaults
     * whose key files lie there.
     */
    boolean needs(File home, Collection<byte[]> ids) {
        KeyFile k = key;
        if (k == null || !isUnlocked() && !isUsed()) return false;
        return ids.stream().anyMatch(i -> Arrays.equals(i, k.vault)) || home != null && isSame(home, opened);
    }

    /** Whether both are the same folder. A card gives one folder several names if it doesn't tell "A" from "a". */
    static boolean isSame(File a, File b) {
        if (a.getPath().equalsIgnoreCase(b.getPath())) return true;
        try {
            return Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException e) {
            return false; // One of them isn't there.
        }
    }

    /** Whether this is the password. Takes about a second. */
    public boolean knows(char[] password) throws IOException {
        return use(v -> v.knows(password));
    }

    public void changePassword(char[] password) throws IOException {
        act(v -> v.changePassword(password, SlowKey.measure()));
    }

    /** The key to everything, for the fingerprint to keep. Overwrite it after use. */
    public byte[] master() throws IOException {
        return use(Vault::master);
    }

    public Checkup.Result check(Checkup.Progress progress, Stop stop) throws IOException {
        try (Closeable ignored = busy()) {
            return use(v -> Checkup.run(v, progress, stop));
        } finally {
            changedAnywhere();
        }
    }

    /** Copies what can still be read of a damaged file. Returns how many bytes of it are lost. They are zeros in the copy. */
    public long rescue(String path, OutputStream out, LongConsumer done, Stop stop) throws IOException {
        try (Closeable ignored = busy()) {
            return use(v -> v.rescue(clean(path), out, done, stop));
        }
    }

    public void deleteUnreadable(List<String> places) throws IOException {
        act(v -> Checkup.deleteUnreadable(v, places));
        changedAnywhere();
    }

    private Vault vault() throws IOException {
        Vault v = vault;
        if (v == null) throw Vault.locked();
        return v;
    }

    private <T> T use(Use<T> work) throws IOException {
        return in(vault(), work);
    }

    private void act(Act work) throws IOException {
        in(vault(), v -> {
            work.on(v);
            return null;
        });
    }

    /** A vault that has lost its folder is of no use to anybody, so it is locked after that. */
    private <T> T in(Vault v, Use<T> work) throws IOException {
        try {
            return work.of(v);
        } catch (Vault.Lost e) {
            Consumer<String> told = lost;
            if (lock(v) && told != null) told.accept(e.getMessage());
            throw e;
        }
    }

    // The files

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return folder.getName();
    }

    /** The folder on the device that everything lies in, encrypted. */
    public File folder() {
        return isUnlocked() ? opened : folder;
    }

    /** The folder has another name or place now. A vault that is open would go on in the old one, so it is locked. */
    public void folder(File now) {
        boolean old;
        synchronized (this) {
            folder = now;
            old = vault != null && !isSame(now, opened);
        }
        if (old) lock();
    }

    @Override
    public Set<Can> can() {
        return onlyReading() == null ? CAN : CAN_READ;
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        return use(v -> v.stat(clean(path), stop));
    }

    @Override
    public void list(String in, Consumer<FileItem> out, Stop stop) throws IOException {
        String path = clean(in);
        int lost = use(v -> v.list(path, out, stop));
        Integer before = lost == 0 ? unreadable.remove(path) : unreadable.put(path, lost);
        if (!Objects.equals(before, lost == 0 ? null : lost)) noted.forEach(Runnable::run);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        return use(v -> v.open(clean(path), stop));
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path);
        Vault in = vault();
        FileSink sink = in(in, v -> v.write(p, size, replace, stop));
        return new FileSink() {
            @Override
            public void setTime(long modified) throws IOException {
                sink.setTime(modified);
            }

            @Override
            public void write(int b) throws IOException {
                sink.write(b);
            }

            @Override
            public void write(byte[] b, int from, int length) throws IOException {
                sink.write(b, from, length);
            }

            @Override
            public void commit() throws IOException {
                in(in, v -> {
                    sink.commit();
                    return null;
                });
                changed(p);
            }

            @Override
            public void close() throws IOException {
                sink.close();
            }
        };
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        String p = clean(path);
        act(v -> v.makeFolder(p, stop));
        changed(p);
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String a = clean(from), b = clean(to);
        act(v -> v.move(a, b, stop));
        changed(a);
        if (!FilePath.parent(a).equals(FilePath.parent(b))) changed(b);
    }

    /** What is in a file depends on which file it is, so a copy has to be encrypted again. */
    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        String p = clean(path);
        act(v -> v.delete(p, stop));
        changed(p);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        act(v -> v.setTime(p, modified, stop));
        changed(p);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        stop.check();
        return use(Vault::space);
    }

    @Override
    public Closeable watch(String in, Runnable changed) {
        Watch w = new Watch(clean(in), changed);
        watches.add(w);
        return () -> watches.remove(w);
    }

    /** The app is about to forget this vault. */
    @Override
    public void close() {
        lock();
        watches.clear();
    }

    @Override
    public Note note(String in) {
        Integer lost = unreadable.get(in);
        Vault v = vault;
        String reading = in.equals("/") ? onlyReading() : null, text;
        if (lost != null) {
            text = lost == 1 ? "One item in this folder can't be read. It was damaged or changed from outside, or a newer version of this app made it."
                    : lost + " items in this folder can't be read. They were damaged or changed from outside, or a newer version of this app made them.";
        } else if (in.equals("/") && v != null && v.hasLost) {
            text = "Some folders of this vault have lost their place, so they aren't shown." + (reading == null ? " A check brings them back." : "");
        } else {
            return reading == null ? null : Note.warning(reading);
        }
        Note n = Note.warning(reading == null ? text : reading + "\n" + text);
        return check == null ? n : n.button("Check the vault", () -> check.accept(this));
    }

    @Override
    public Closeable onNote(Runnable changed) {
        noted.add(changed);
        return () -> noted.remove(changed);
    }

    private void changed(String path) {
        String in = FilePath.parent(path);
        for (Watch w : watches) {
            if (w.folder.equals(in)) w.changed.run();
        }
    }

    private void changedAnywhere() {
        for (Watch w : watches) w.changed.run();
    }

    private static String clean(String path) {
        String p = FilePath.clean(path);
        if (p == null) throw new IllegalArgumentException("not a path in a vault: " + path);
        return p;
    }
}
