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

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.util.Arrays;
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

/** A vault as a place for files. It keeps its id, but only answers while the vault is unlocked: LOCKED otherwise. */
public final class VaultSource implements FileSource, Notes {
    /** What the ids of all vaults start with. */
    public static final String PREFIX = "vault";
    private static final Set<Can> CAN = Collections.unmodifiableSet(
            EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.SPACE, Can.WATCH, Can.PRIVATE));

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
    /** The key file as it was when the vault was open last. */
    private volatile KeyFile last;
    private int busy;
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
        return Vault.look(new FolderDisk(folder));
    }

    /** False if it is the wrong password. Takes about a second. The spare is the app's own copy of the key file, or null. */
    public boolean unlock(char[] password, KeyFile spare) throws IOException {
        synchronized (this) {
            if (vault != null) return true;
            vault = Vault.open(new FolderDisk(folder), password, spare);
            if (vault == null) return false;
            last = vault.keyFile();
        }
        unlocked();
        return true;
    }

    /**
     * Unlocks it with the key that {@link #master} gave out. False if it takes the password this time, because the
     * key file in the folder isn't the one that the app knows.
     */
    public boolean unlock(byte[] master, KeyFile known) throws IOException {
        synchronized (this) {
            if (vault != null) return true;
            vault = Vault.open(new FolderDisk(folder), master, known);
            if (vault == null) return false;
            last = vault.keyFile();
        }
        unlocked();
        return true;
    }

    /** Call this once after {@link #unlock}, on a thread of its own. Returns how many files it gave back after a crash. */
    public int tidy(Stop stop) throws IOException {
        int back = Checkup.tidy(vault(), stop);
        if (back > 0) changedAnywhere();
        return back;
    }

    /** Ends everything that still reads or writes in here. */
    public void lock() {
        Vault v;
        synchronized (this) {
            lockSoon = false;
            v = vault;
            vault = null;
        }
        if (v == null) return;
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
            }
            if (now) lock();
        };
    }

    public KeyFile keyFile() throws IOException {
        return vault().keyFile();
    }

    /**
     * Whether a file in another source is a piece of this vault, so that the vault would lose something without it. Only
     * while the vault is open or in use: a locked one can go wherever the user wants.
     */
    boolean needs(FileSource from, String path, Stop stop) throws IOException {
        KeyFile key = last;
        String home = key == null || !isUnlocked() && !isUsed() ? null : Vault.home(path);
        if (home == null) return false;
        File f = from.file(home);
        if (f != null) return isSame(f, folder);
        if (from.can().contains(Can.FAR) || from.inside() != null) return false;
        // With root, the same folder can be reached by another path. Its key files say which vault it is.
        for (String name : new String[] {Vault.KEY, Vault.COPY}) {
            try (SeekableByteChannel in = from.open(FilePath.join(home, name), stop)) {
                ByteBuffer b = ByteBuffer.allocate(KeyFile.SIZE);
                while (b.hasRemaining() && in.read(b) >= 0) stop.check();
                if (Arrays.equals(KeyFile.read(b.array()).vault, key.vault)) return true;
            } catch (SourceException e) {
                if (e.kind != SourceException.Kind.NOT_FOUND && e.kind != SourceException.Kind.DAMAGED) throw e;
            }
        }
        return false;
    }

    private static boolean isSame(File a, File b) {
        try {
            return a.equals(b) || Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException e) {
            return false; // One of them isn't there.
        }
    }

    /** Whether this is the password. Takes about a second. */
    public boolean knows(char[] password) throws IOException {
        return vault().knows(password);
    }

    public void changePassword(char[] password) throws IOException {
        vault().changePassword(password, SlowKey.measure());
    }

    /** The key to everything, for the fingerprint to keep. Overwrite it after use. */
    public byte[] master() throws IOException {
        return vault().master();
    }

    public Checkup.Result check(Checkup.Progress progress, Stop stop) throws IOException {
        try (Closeable ignored = busy()) {
            return Checkup.run(vault(), progress, stop);
        } finally {
            changedAnywhere();
        }
    }

    public void deleteUnreadable(List<String> places) throws IOException {
        Checkup.deleteUnreadable(vault(), places);
        changedAnywhere();
    }

    private Vault vault() throws IOException {
        Vault v = vault;
        if (v == null) throw Vault.locked();
        return v;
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
        return folder;
    }

    /** The folder has another name or place now. That counts from the next unlocking on. */
    public void folder(File now) {
        folder = now;
    }

    @Override
    public Set<Can> can() {
        return CAN;
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        return vault().stat(clean(path), stop);
    }

    @Override
    public void list(String in, Consumer<FileItem> out, Stop stop) throws IOException {
        String path = clean(in);
        int lost = vault().list(path, out, stop);
        Integer before = lost == 0 ? unreadable.remove(path) : unreadable.put(path, lost);
        if (!Objects.equals(before, lost == 0 ? null : lost)) noted.forEach(Runnable::run);
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        return vault().open(clean(path), stop);
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path);
        FileSink sink = vault().write(p, size, replace, stop);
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
                sink.commit();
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
        vault().makeFolder(p, stop);
        changed(p);
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String a = clean(from), b = clean(to);
        vault().move(a, b, stop);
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
        vault().delete(p, stop);
        changed(p);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        vault().setTime(p, modified, stop);
        changed(p);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        stop.check();
        return vault().space();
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
        if (lost == null) return null;
        Note n = Note.warning(lost == 1 ? "One item in this folder was damaged or changed from outside and can't be read."
                : lost + " items in this folder were damaged or changed from outside and can't be read.");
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

    private void unlocked() {
        changedAnywhere();
        // Whoever was told that it is locked doesn't watch any more, and is at the top since then.
        Events.changed(id, "/");
    }

    private static String clean(String path) {
        String p = FilePath.clean(path);
        if (p == null) throw new IllegalArgumentException("not a path in a vault: " + path);
        return p;
    }
}
