package dev.thorfiles.vault;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** A vault as a place for files. It keeps its id, but only answers while the vault is unlocked: LOCKED otherwise. */
public final class VaultSource implements FileSource {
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
    private final File folder;
    private final List<Watch> watches = new CopyOnWriteArrayList<>();
    private volatile Vault vault;

    /** A locked vault that lies in this folder. Nothing is read before {@link #unlock}. */
    public VaultSource(String id, File folder) {
        this.id = id;
        this.folder = folder;
    }

    /** Makes a new vault in an empty folder and leaves it unlocked. Takes a few seconds. */
    public void create(char[] password, String readMe) throws IOException {
        vault = Vault.create(new FolderDisk(folder), password, Password.measure(), readMe);
    }

    /** What is known about the vault in this folder without its password. Throws NOT_FOUND if there is none. */
    public static KeyFile look(File folder) throws IOException {
        return Vault.look(new FolderDisk(folder));
    }

    /** False if it is the wrong password. Takes about a second. The spare is the app's own copy of the key file, or null. */
    public synchronized boolean unlock(char[] password, KeyFile spare) throws IOException {
        if (vault != null) return true;
        vault = Vault.open(new FolderDisk(folder), password, spare);
        return vault != null;
    }

    /**
     * Unlocks it with the key that {@link #master} gave out. False if it takes the password this time, because the
     * key file in the folder isn't the one that the app knows.
     */
    public synchronized boolean unlock(byte[] master, KeyFile known) throws IOException {
        if (vault == null) vault = Vault.open(new FolderDisk(folder), master, known);
        return vault != null;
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
            v = vault;
            vault = null;
        }
        if (v != null) v.close();
        changedAnywhere();
    }

    public boolean isUnlocked() {
        return vault != null;
    }

    public KeyFile keyFile() throws IOException {
        return vault().keyFile();
    }

    /** Whether this is the password. Takes about a second. */
    public boolean knows(char[] password) throws IOException {
        return vault().knows(password);
    }

    public void changePassword(char[] password) throws IOException {
        vault().changePassword(password, Password.measure());
    }

    /** The key to everything, for the fingerprint to keep. Overwrite it after use. */
    public byte[] master() throws IOException {
        return vault().master();
    }

    public Checkup.Result check(Checkup.Progress progress, Stop stop) throws IOException {
        try {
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
        vault().list(clean(in), out, stop);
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
    public void makeFolder(String path) throws IOException {
        String p = clean(path);
        vault().makeFolder(p);
        changed(p);
    }

    @Override
    public void move(String from, String to) throws IOException {
        String a = clean(from), b = clean(to);
        vault().move(a, b);
        changed(a);
        if (!FilePath.parent(a).equals(FilePath.parent(b))) changed(b);
    }

    /** What is in a file depends on which file it is, so a copy has to be encrypted again. */
    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path) throws IOException {
        String p = clean(path);
        vault().delete(p);
        changed(p);
    }

    @Override
    public void setTime(String path, long modified) throws IOException {
        String p = clean(path);
        vault().setTime(p, modified);
        changed(p);
    }

    @Override
    public Space space(String path) throws IOException {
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
