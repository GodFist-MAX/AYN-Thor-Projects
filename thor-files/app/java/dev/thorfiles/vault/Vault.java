package dev.thorfiles.vault;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * An open vault, with its keys in memory. VAULT.md says what lies where, and why each change has its steps in exactly
 * this order. Paths are those of {@link dev.thorfiles.fs.FileSource}.
 */
final class Vault implements Closeable {
    static final String KEY = "vault.key", README = "READ ME.txt", HIDE = ".nomedia", DATA = "data", NEW = "new";
    private static final int NAME_BYTES = 20;
    /** How many labels a helper reads in a row. */
    private static final int HANDFUL = 32;
    private static final long MOMENT = 5_000_000_000L;
    /** Storage with this much left isn't full. No folder grows by more at once. */
    private static final long ROOM = 1 << 20;
    private static final ExecutorService HELPERS = helpers(4);

    interface Work<T> {
        T run() throws IOException;
    }

    /** The vault's folder isn't in its place any more. Whoever hears that has to lock the vault. */
    static final class Lost extends SourceException {
        private Lost(String why) {
            super(Kind.LOCKED, why + " So the vault has locked itself.");
        }
    }

    /** The password is right, but the vault's folder isn't as it should be. It opens for somebody who wants that all the same. */
    static final class Unsure extends SourceException {
        private Unsure(String why) {
            super(Kind.DAMAGED, why);
        }

        private static Unsure missing(String what) {
            return new Unsure(what + " If the vault is being moved or copied right now, wait until that is done.");
        }
    }

    /** What lies in a folder to open a vault with. After two vaults were copied over each other, both have one there. */
    private static final class Keys {
        private static final int MOST = 16;

        private final Disk disk;
        private final Map<String, Object> marks = new LinkedHashMap<>();
        /** By name, the main one first. Those that nobody can use are missing. */
        final Map<String, KeyFile> good = new LinkedHashMap<>();
        /** The ids of the vaults whose key files a later version of the app has made, by name. Nothing here may touch those. */
        final Map<String, byte[]> newer = new LinkedHashMap<>();
        /** Why one that is there can't be used, or null. */
        private SourceException why;

        Keys(Disk disk) throws IOException {
            this.disk = disk;
            List<String> names = new ArrayList<>();
            disk.list("", n -> {
                if (isKey(n)) names.add(n.equalsIgnoreCase(KEY) ? KEY : n);
            });
            names.sort(Comparator.comparing((String n) -> !n.equals(KEY)).thenComparing(n -> n));
            for (String n : names.subList(0, Math.min(MOST, names.size()))) {
                Object mark = disk.mark(n);
                if (mark == null) continue;
                marks.put(n, mark);
                try {
                    good.put(n, read(disk, n));
                } catch (KeyFile.Newer e) {
                    newer.put(n, e.vault);
                    why = e;
                } catch (SourceException e) {
                    if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DAMAGED && e.kind != Kind.UNSUPPORTED) throw e;
                    if (newer.isEmpty() && (why == null || e.kind != Kind.NOT_FOUND)) why = e;
                }
            }
        }

        static KeyFile read(Disk disk, String name) throws IOException {
            // One byte more, so that a file that is too long doesn't pass for a whole one.
            byte[] b = new byte[KeyFile.SIZE + 1];
            try (Disk.Handle h = disk.open(name, Disk.Mode.READ)) {
                return KeyFile.read(Arrays.copyOf(b, Math.max(0, h.read(ByteBuffer.wrap(b), 0))));
            }
        }

        /** The vaults that have a key file here. */
        List<byte[]> vaults() {
            List<byte[]> all = new ArrayList<>(newer.values());
            for (KeyFile k : good.values()) all.add(k.vault);
            return all;
        }

        /** Whether the folder has lost the key files of this vault. A damaged one can have been one of them. */
        boolean lost(byte[] vault) {
            return good.size() + newer.size() == marks.size() && !isIn(vaults(), vault);
        }

        /** Whether a later version of the app has changed this vault. */
        boolean isNewer(byte[] vault) {
            return isIn(newer.values(), vault);
        }

        private static boolean isIn(Collection<byte[]> vaults, byte[] vault) {
            return vaults.stream().anyMatch(v -> Arrays.equals(v, vault));
        }

        /** Trying a password takes a while. What came into the folder since then may be another vault's. */
        void same() throws IOException {
            for (Map.Entry<String, Object> m : marks.entrySet()) {
                if (!m.getValue().equals(disk.mark(m.getKey()))) {
                    throw new SourceException(Kind.DENIED, "Something else is changing the folder of this vault right now. Try it again in a moment.");
                }
            }
        }

        SourceException none() {
            return why != null && why.kind != Kind.NOT_FOUND ? why : new SourceException(Kind.NOT_FOUND, "There is no vault in this folder.", why);
        }
    }

    /** The folder that an item stands for. It counts for as long as the item's file is the same. */
    private static final class Way {
        final Id id;
        final Object mark;

        Way(Id id, Object mark) {
            this.id = id;
            this.mark = mark;
        }
    }

    final Disk disk;
    final Id top;
    private final byte[] master, labelKey, nameKey;
    private final Contents contents;
    /** Files that were in "new" when the vault was opened, so nobody is still writing them. */
    final List<String> unfinished = new ArrayList<>();
    private final ReentrantReadWriteLock tree = new ReentrantReadWriteLock();
    /** Keys are only used while one of these is held, so that {@link #close} never takes them away in the middle. */
    final Lock looking = tree.readLock(), changing = tree.writeLock();
    private final Set<Held> open = ConcurrentHashMap.newKeySet();
    /** By the place of the folder's item. */
    private final Map<String, Way> folders = new ConcurrentHashMap<>();
    /** Folders whose place in "data" was there since the vault was opened. */
    private final Set<Id> seen = ConcurrentHashMap.newKeySet();
    /** Second copies of files, by the place of the one that counts. They go when that one goes, or it would come back. */
    final Map<String, List<String>> copies = new ConcurrentHashMap<>();
    /** Whether the storage may still know a file by its name in "new" that has its place already. */
    private boolean unsettled;
    private volatile KeyFile keyFile;
    /** The two key files in the folder, as they were when the folder was this vault's for sure. */
    private volatile List<Object> marks = Arrays.asList(null, null);
    /** Another number each time that something else has changed the vault's folder. */
    private final AtomicInteger state = new AtomicInteger();
    /** Whether there are folders that no item leads to, so that nobody sees what is in them. A check brings them back. */
    volatile boolean hasLost;
    /** Why nothing in here can be changed, in words for the user. Null if it can. */
    private String onlyReading;
    /** In which state each folder had only one way to it, and until when that counts. */
    private volatile int ordered = -1;
    private volatile long orderedUntil;
    private volatile boolean locked;

    private Vault(Disk disk, KeyFile keyFile, byte[] master) {
        this.disk = disk;
        this.keyFile = keyFile;
        this.master = master;
        labelKey = key("labels", Crypto.KEY);
        nameKey = key("names", Crypto.KEY);
        byte[] contentKey = key("contents", Crypto.KEY);
        contents = new Contents(contentKey);
        Crypto.wipe(contentKey);
        top = new Id(key("first folder", Id.SIZE));
    }

    private byte[] key(String what, int bytes) {
        return Crypto.derive(master, keyFile.vault, "thor-files vault 1 " + what, bytes);
    }

    private static ExecutorService helpers(int n) {
        ThreadPoolExecutor e = new ThreadPoolExecutor(n, n, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "vault");
            t.setDaemon(true);
            return t;
        });
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    // Making, opening and closing

    /** Makes a vault in an empty folder. The key files come last, so a folder with one is a whole vault. */
    static Vault create(Disk disk, char[] password, SlowKey.Cost cost, String readMe) throws IOException {
        disk.list("", n -> {
            throw new IllegalStateException("not an empty folder");
        });
        byte[] master = Crypto.random(Crypto.KEY);
        KeyFile key = KeyFile.make(Crypto.random(Id.SIZE), 0, master, password, cost);
        Vault v = new Vault(disk, key, master);
        disk.makeFolder(NEW);
        disk.makeFolder(DATA);
        disk.makeFolder(folder(v.top));
        disk.sync(DATA);
        v.put(HIDE, new byte[0]);
        v.put(README, readMe.getBytes(StandardCharsets.UTF_8));
        v.putKey(v.ownKey(), key);
        v.putKey(KEY, key);
        return v;
    }

    /** The name of the key file that no other vault has. The one that the user knows is {@link #KEY}. */
    private String ownKey() {
        return ownKey(keyFile.vault);
    }

    static String ownKey(byte[] vault) {
        return "vault-" + Crypto.base32(vault, 5) + ".key";
    }

    /** Whether this can be the name of a key file, also of one that some program has put a number behind. */
    static boolean isKey(String name) {
        String s = name.toLowerCase(Locale.ROOT);
        return s.startsWith("vault") && s.endsWith(".key");
    }

    static Vault open(Disk disk, char[] password, KeyFile spare) throws IOException {
        return open(disk, password, spare == null ? Collections.emptyList() : Collections.singletonList(spare), false);
    }

    /**
     * Opens a vault, or returns null if it is the wrong password. Takes about a second for each key file that it tries.
     * The spares are key files of which the app has a copy of its own. Anyway is for a vault that is {@link Unsure}.
     */
    static Vault open(Disk disk, char[] password, List<KeyFile> spares, boolean anyway) throws IOException {
        Keys keys = keys(disk, !spares.isEmpty());
        Set<KeyFile> all = new LinkedHashSet<>(keys.good.values());
        all.addAll(spares);
        Vault empty = null;
        SourceException tooMuch = null;
        for (KeyFile k : all) {
            byte[] master;
            try {
                master = k.open(password);
            } catch (SourceException e) {
                // One that asks for more than this device can do must not keep the others from being tried.
                tooMuch = e;
                continue;
            }
            if (master == null) continue;
            Vault v = new Vault(disk, k, master);
            if (!disk.has(folder(v.top))) {
                empty = v;
                continue;
            }
            // Whoever moves a vault takes its key files away first or last. Put back in the middle of that, they would stay behind.
            if (!anyway && keys.lost(k.vault)) throw Unsure.missing("The key files of this vault are missing in its folder.");
            // Whoever can write to the storage can also put key files there that no password opens.
            if (!anyway && !keys.good.containsValue(k)) {
                String other = "If you didn't, somebody else has changed them, and the app's own copy of the key file still opens the vault";
                if (keys.isNewer(k.vault)) {
                    throw new Unsure("The key files in the vault's folder are from a newer version of this app. If you used one on another device, install it here too. " + other + ", for reading only.");
                }
                if (keys.good.values().stream().anyMatch(o -> Arrays.equals(o.vault, k.vault) && o.changes >= k.changes)) {
                    throw new Unsure("This was the password before the key files in the vault's folder changed. If you changed it on another device, type the new one. " + other + ". Only this password counts then.");
                }
            }
            return v.start(keys);
        }
        if (empty == null && tooMuch != null) throw tooMuch;
        if (empty == null) return null;
        empty.checkEmpty(keys, anyway);
        return empty.start(keys);
    }

    /** For a vault without its first folder. Programs that copy folders can leave out empty ones, and then that is missing. */
    private void checkEmpty(Keys keys, boolean anyway) throws IOException {
        List<Id> others = new ArrayList<>();
        if (disk.has(DATA)) {
            disk.list(DATA, n -> {
                Id id = Id.read(n);
                if (id != null) others.add(id);
            });
        }
        boolean mine = ownsAny(others), lost = keys.lost(keyFile.vault);
        // With only the app's own copy of the key file, any folder with "data" in it could be meant.
        if (!mine && (lost || !others.isEmpty() && keys.isNewer(keyFile.vault))) throw keys.none();
        if (!others.isEmpty() && !mine) throw new SourceException(Kind.DAMAGED, "The key file in this folder belongs to another vault.");
        if (anyway) return;
        throw Unsure.missing(others.isEmpty() ? "There are no files in the folder of this vault. That is right if the vault was empty." : "A part of this vault is missing in its folder.");
    }

    /** Whether one of these folders in "data" has something in it that is this vault's. */
    boolean ownsAny(Collection<Id> folders) throws IOException {
        for (Id f : folders) {
            List<String> places = places(f);
            // All items in a folder are of the same vault. More than one is only for the case that one is damaged.
            for (String p : places.subList(0, Math.min(3, places.size()))) {
                Labels l = labels(p);
                if (l != null && l.newest() != null) return true;
            }
        }
        return false;
    }

    /**
     * Opens a vault with the master key that the fingerprint gave back. Returns null if it takes the password this time:
     * nobody can tell without it whether a key file that the app doesn't know is right.
     */
    static Vault open(Disk disk, byte[] master, KeyFile known) throws IOException {
        Keys keys = keys(disk, true);
        if (keys.isNewer(known.vault) || keys.lost(known.vault)) return null;
        for (KeyFile k : keys.good.values()) {
            if (Arrays.equals(k.vault, known.vault) && !k.equals(known)) return null;
        }
        Vault v = new Vault(disk, known, master.clone());
        return disk.has(folder(v.top)) ? v.start(keys) : null;
    }

    /** What is known without a password about the vaults in a folder, the main one first. Throws NOT_FOUND if there is none. */
    static List<KeyFile> look(Disk disk) throws IOException {
        return new ArrayList<>(keys(disk, false).good.values());
    }

    /** The ids of the vaults in a folder, also of those that only a later version of the app can open. Throws NOT_FOUND if there is none. */
    static List<byte[]> ids(Disk disk) throws IOException {
        Keys keys = new Keys(disk);
        List<byte[]> ids = keys.vaults();
        if (ids.isEmpty()) throw keys.none();
        return ids;
    }

    /** Whether a later version of the app has changed this vault. Only that one knows all passwords that open it. */
    static boolean isNewer(Disk disk, byte[] vault) throws IOException {
        return new Keys(disk).isNewer(vault);
    }

    /** Throws if nothing is left to open a vault with. */
    private static Keys keys(Disk disk, boolean spare) throws IOException {
        Keys keys = new Keys(disk);
        if (keys.good.isEmpty() && !(spare && disk.has(DATA))) throw keys.none();
        return keys;
    }

    private Vault start(Keys keys) throws IOException {
        keys.same();
        marks = keyMarks();
        if (keys.isNewer(keyFile.vault)) {
            onlyReading = "A newer version of this app was used with this vault, so this one only reads it. To change something in there, update the app.";
            return this;
        }
        try {
            if (!disk.has(NEW)) disk.makeFolder(NEW);
            if (!disk.has(DATA)) disk.makeFolder(DATA);
            makePlace(top);
            disk.list(NEW, unfinished::add);
            onlyThis(keyFile);
        } catch (SourceException e) {
            // Storage that can only be read is no reason to keep the vault closed.
            if (e.kind == Kind.OFFLINE) throw e;
        }
        return this;
    }

    /** Puts a key file in both of its places. Another one of this vault is damaged or has another password, so none stays. */
    private void onlyThis(KeyFile k) throws IOException {
        Keys there = new Keys(disk);
        for (String name : new String[] {ownKey(), KEY}) {
            if (!k.equals(there.good.get(name)) && !isOthers(there.good.get(name)) && !there.newer.containsKey(name)) putKey(name, k);
        }
        for (Map.Entry<String, KeyFile> e : there.good.entrySet()) {
            if (!e.getKey().equals(KEY) && !e.getKey().equalsIgnoreCase(ownKey()) && !isOthers(e.getValue())) disk.delete(e.getKey());
        }
    }

    private boolean isOthers(KeyFile k) {
        return k != null && isOthers(k.vault);
    }

    private boolean isOthers(byte[] vault) {
        return vault != null && !Arrays.equals(vault, keyFile.vault);
    }

    KeyFile keyFile() {
        return keyFile;
    }

    /** Why nothing in here can be changed, in words for the user. Null if it can. */
    String onlyReading() {
        return onlyReading;
    }

    private void checkWriting() throws SourceException {
        if (onlyReading != null) throw new SourceException(Kind.DENIED, onlyReading);
    }

    /** Whether this is the vault's password. Takes about a second. */
    boolean knows(char[] password) throws SourceException {
        byte[] m = keyFile.open(password);
        Crypto.wipe(m);
        return m != null;
    }

    /** From now on, the vault opens with this password only. */
    void changePassword(char[] password, SlowKey.Cost cost) throws IOException {
        checkWriting();
        KeyFile now = keyFile;
        KeyFile next = with(looking, () -> KeyFile.make(now.vault, now.changes + 1, master, password, cost));
        with(changing, () -> {
            onlyThis(next);
            keyFile = next;
            return null;
        });
    }

    /** Writes the key files again that are damaged or missing. Returns whether there was one. */
    boolean repairKeys() throws IOException {
        Keys there = new Keys(disk);
        boolean any = false;
        for (String name : new String[] {ownKey(), KEY}) {
            if (there.good.containsKey(name) || there.newer.containsKey(name)) continue;
            putKey(name, keyFile);
            any = true;
        }
        return any;
    }

    /** The master key, for the fingerprint to keep. The caller overwrites it after use. */
    byte[] master() throws IOException {
        return with(looking, master::clone);
    }

    /** Locks the vault: ends everything that still works with it, and overwrites its keys. */
    @Override
    public void close() {
        locked = true;
        for (Held h : open) h.end();
        changing.lock();
        try {
            Crypto.wipe(master);
            Crypto.wipe(labelKey);
            Crypto.wipe(nameKey);
            folders.clear();
            copies.clear();
        } finally {
            changing.unlock();
        }
    }

    /** Before it changes anything, it makes sure that the folder still is this vault's. */
    <T> T with(Lock lock, Work<T> work) throws IOException {
        lock.lock();
        try {
            if (locked) throw locked();
            if (lock == changing) {
                own();
                checkWriting();
            }
            return work.run();
        } catch (SourceException e) {
            // Maybe it isn't only this one file that is gone.
            if (e.kind == Kind.NOT_FOUND || e.kind == Kind.OFFLINE) own();
            throw e;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Throws {@link Lost} if the folder isn't this vault's any more. Other apps and computers can rename it, take it away
     * or put another vault in its place at any time. What the vault writes there after that would be out of everybody's
     * reach, or would destroy the other one.
     */
    void own() throws IOException {
        List<Object> before = marks, now;
        byte[] own, main;
        try {
            now = keyMarks();
            if (now.equals(before)) return;
            own = owner(ownKey());
            main = owner(KEY);
        } catch (SourceException e) {
            if (e.kind == Kind.OFFLINE || e.kind == Kind.UNSUPPORTED) throw away();
            throw e;
        }
        boolean mine = own != null && !isOthers(own);
        // Another vault's main key file next to this one's own is there after somebody copied that vault over this one.
        if (isOthers(own) || !mine && isOthers(main)) throw away();
        for (int i = 0; i < 2; i++) {
            if (now.get(i) == null && before.get(i) != null) throw new Lost("A key file of this vault isn't in its folder any more. Maybe something is moving the folder.");
        }
        if (own == null && main == null && !disk.has(folder(top))) throw away();
        marks = now;
        // Somebody has put a copy of this vault over it.
        state.incrementAndGet();
    }

    int state() {
        return state.get();
    }

    /** For after a look at all folders, which began in this state. Without a sign, something else can have changed them soon after that. */
    void inOrder(int state, long tookNanos) {
        ordered = state;
        orderedUntil = System.nanoTime() + MOMENT + 20 * tookNanos;
    }

    private boolean isInOrder() {
        return ordered == state.get() && System.nanoTime() - orderedUntil < 0;
    }

    /** Whether the key file of another vault lies here too. */
    boolean isShared() throws IOException {
        return new Keys(disk).vaults().stream().anyMatch(this::isOthers);
    }

    /** The id of the vault that a key file is for. Null if it isn't there or if nobody can use it. */
    private byte[] owner(String name) throws IOException {
        try {
            return Keys.read(disk, name).vault;
        } catch (KeyFile.Newer e) {
            if (onlyReading == null && !isOthers(e.vault)) throw new Lost("A newer version of this app has just changed this vault.");
            return e.vault;
        } catch (SourceException e) {
            if (e.kind == Kind.NOT_FOUND || e.kind == Kind.DAMAGED) return null;
            throw e;
        }
    }

    private List<Object> keyMarks() throws IOException {
        return Arrays.asList(disk.mark(KEY), disk.mark(ownKey()));
    }

    private static Lost away() {
        return new Lost("The folder of this vault isn't in its place any more. It was renamed, moved, replaced or deleted, or its card was taken out.");
    }

    static SourceException locked() {
        return new SourceException(Kind.LOCKED, "The vault is locked.");
    }

    // Looking

    FileItem stat(String path, Stop stop) throws IOException {
        stop.check();
        return with(looking, () -> {
            Labels l = null;
            try {
                if (!path.equals("/")) l = look(place(path));
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND) throw e;
            }
            if (l != null) return item(path, here(l, path));
            // Whoever hears that something isn't there may delete its copy somewhere else.
            own();
            return path.equals("/") ? FileItem.folder("/", -1) : null;
        });
    }

    /** Hands over what is in the folder, and returns how many items in it can't be read. */
    int list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        stop.check();
        List<Id> way = new ArrayList<>();
        List<String> places = new ArrayList<>();
        with(looking, () -> {
            own();
            way.addAll(way(folder));
            Id in = way.get(way.size() - 1);
            if (!disk.has(folder(in))) {
                throw new SourceException(Kind.DAMAGED, "What was in " + quoted(folder) + " isn't in the vault's folder any more. "
                        + "If it was empty, nothing is lost, and a check of the vault puts it right.");
            }
            seen.add(in);
            places.addAll(places(in));
            return null;
        });
        String base = folder.equals("/") ? "/" : folder + "/";
        List<Future<Seen>> parts = new ArrayList<>();
        Seen all = new Seen();
        try {
            if (places.size() <= HANDFUL) all.add(see(base, way, places, stop), out);
            else for (int i = 0; i < places.size(); i += HANDFUL) {
                List<String> some = places.subList(i, Math.min(places.size(), i + HANDFUL));
                parts.add(HELPERS.submit(() -> see(base, way, some, stop)));
            }
            for (Future<Seen> p : parts) all.add(p.get(), out);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            for (Future<Seen> p : parts) p.cancel(false);
        }
        // With not a single one that can be read, it is the storage and not the items.
        if (all.badSpots > 0 && all.badSpots == places.size()) throw all.trouble;
        return all.unreadable;
    }

    private static final class Seen {
        final List<FileItem> items = new ArrayList<>();
        int unreadable, badSpots;
        SourceException trouble;

        void add(Seen more, Consumer<FileItem> out) {
            more.items.forEach(out);
            unreadable += more.unreadable;
            badSpots += more.badSpots;
            if (trouble == null) trouble = more.trouble;
        }
    }

    private Seen see(String base, List<Id> way, List<String> places, Stop stop) throws IOException {
        Seen s = new Seen();
        for (String place : places) {
            stop.check();
            with(looking, () -> {
                Labels l = look(place);
                if (l == null) return null;
                // A folder inside itself can only come from old copies that were put back, and would never end.
                if (l.here != null && !(l.here.isFolder && way.contains(l.here.id))) {
                    s.items.add(item(base + l.here.name, l.here));
                    return null;
                }
                s.unreadable++;
                if (l.here != null || l.trouble == null) return null;
                s.badSpots++;
                s.trouble = l.trouble;
                return null;
            });
        }
        return s;
    }

    private static FileItem item(String path, Label l) {
        return l.isFolder ? FileItem.folder(path, l.modified) : FileItem.file(path, l.size, l.modified);
    }

    SeekableByteChannel open(String path, Stop stop) throws IOException {
        return open(path, true, stop);
    }

    private SeekableByteChannel open(String path, boolean whole, Stop stop) throws IOException {
        stop.check();
        return with(looking, () -> {
            if (path.equals("/")) throw isFolder(path);
            String place = place(path);
            Labels l = look(place);
            if (l == null) throw missing(path);
            Label label = here(l, path);
            if (label.isFolder) throw isFolder(path);
            return read(place, label, whole, stop);
        });
    }

    /** With whole, a file whose contents were cut off doesn't open. Otherwise reading fails where something is missing. */
    SeekableByteChannel read(String place, Label label, boolean whole, Stop stop) throws IOException {
        Held h = new Held(disk.open(place, Disk.Mode.READ), stop);
        boolean good = false;
        try {
            if (whole && h.size() < Contents.end(label.size)) throw new Contents.Changed(null);
            SeekableByteChannel c = contents.reader(h, label);
            good = true;
            return c;
        } finally {
            if (!good) h.end();
        }
    }

    /**
     * Copies what can still be read of a damaged file, and returns how many bytes are lost. There are zeros in their place,
     * so that everything else stays where it was. Many films and pictures open then.
     */
    long rescue(String path, OutputStream out, LongConsumer done, Stop stop) throws IOException {
        long lost = 0;
        try (SeekableByteChannel in = open(path, false, stop)) {
            for (long at = 0, end, size = in.size(); at < size; at = end) {
                end = Math.min(size, Contents.pieceEnd(at));
                byte[] piece = new byte[(int) (end - at)];
                try {
                    ByteBuffer b = ByteBuffer.wrap(piece);
                    in.position(at);
                    while (b.hasRemaining()) in.read(b);
                } catch (SourceException e) {
                    if (e.kind != Kind.DAMAGED) throw e;
                    Arrays.fill(piece, (byte) 0);
                    lost += piece.length;
                }
                out.write(piece);
                done.accept(end);
            }
        }
        // A card that was pulled out isn't a damaged file.
        if (lost > 0) checkOwn();
        return lost;
    }

    /** Throws {@link Lost} if the folder isn't this vault's any more. */
    void checkOwn() throws IOException {
        with(looking, () -> {
            own();
            return null;
        });
    }

    Space space() throws IOException {
        Space s = with(looking, disk::space);
        return s == null || s.biggestFile < 0 ? s : new Space(s.total, s.free, Contents.plainSize(s.biggestFile));
    }

    // Changing

    FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw isFolder(path);
        Id folder = with(changing, () -> {
            Id in = folder(FilePath.parent(path));
            checkFree(place(in, FilePath.name(path)), path, replace);
            needPlace(in);
            return in;
        });
        Space room = space();
        if (size >= 0 && room != null && Contents.sealedSize(size) > room.free) {
            throw new SourceException(Kind.NO_SPACE, "There isn't enough room on the vault's storage for " + quoted(path) + ".");
        }
        if (room != null && room.biggestFile >= 0 && size > room.biggestFile) {
            throw new SourceException(Kind.TOO_BIG, "The storage that this vault is on can't hold files of 4 GB or more, and " + quoted(path) + " is that big.");
        }
        return new Sink(path, folder, size, replace, stop);
    }

    /** Whether there is something to replace. Throws if it must not be replaced. */
    private boolean checkFree(String place, String path, boolean replace) throws IOException {
        Labels there = look(place);
        if (there == null) return false;
        if (!replace || here(there, path).isFolder) throw exists(path);
        return true;
    }

    /**
     * For before something leaves its place. If its name in "new" came back later, it would look like something that only
     * missed its last step, and a folder would then be in two places.
     */
    private void settle() throws IOException {
        if (unsettled) disk.sync(NEW);
        unsettled = false;
    }

    private final class Sink extends FileSink {
        private final String path, name, temp = newName();
        private final Id folder, id = Id.random();
        private final long size;
        private final boolean replace;
        private final Held file;
        private final OutputStream sealed;
        private final byte[] header = new byte[Contents.HEADER];
        private long written, modified = System.currentTimeMillis();
        private boolean broken, done;

        Sink(String path, Id folder, long size, boolean replace, Stop stop) throws IOException {
            this.path = path;
            this.name = FilePath.name(path);
            this.folder = folder;
            this.size = size;
            this.replace = replace;
            file = new Held(with(looking, () -> disk.open(temp, Disk.Mode.NEW)), stop);
            try {
                sealed = contents.writer(file, id, header);
            } catch (IOException e) {
                close();
                throw e;
            }
        }

        @Override
        public void setTime(long time) {
            modified = time;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            // After a failure nobody knows which pieces arrived, so the file must not be finished any more.
            boolean good = false;
            try {
                file.check();
                sealed.write(b, from, length);
                good = true;
            } finally {
                broken |= !good;
            }
            written += length;
        }

        @Override
        public void commit() throws IOException {
            if (done) return;
            file.check();
            if (broken || size >= 0 && written != size) {
                throw new SourceException(Kind.DAMAGED, quoted(path) + " didn't arrive whole: " + written + " of "
                        + (size < 0 ? "?" : size) + " bytes.");
            }
            // In a second try, the last piece would get the number of the one after it.
            broken = true;
            sealed.close();
            Label l = Label.file(modified, id, folder, name, written, header);
            byte[] label = with(looking, () -> l.seal(labelKey));
            file.write(ByteBuffer.wrap(label), 0);
            file.write(ByteBuffer.wrap(label), second(l));
            file.sync();
            file.close();
            with(changing, () -> {
                // A copy of the vault that was put back in the meantime can have another folder with this name.
                if (!folder(FilePath.parent(path)).equals(folder)) throw noFolder(path);
                needPlace(folder);
                String place = place(folder, name);
                if (checkFree(place, path, replace)) {
                    settle();
                    dropCopies(place);
                }
                moveIn(temp, place, name);
                done = unsettled = true;
                disk.sync(folder(folder));
                return null;
            });
        }

        @Override
        public void close() throws IOException {
            file.close();
            if (!done) remove(temp);
            done = true;
        }
    }

    void makeFolder(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw exists(path);
        with(changing, () -> {
            Id in = folder(FilePath.parent(path));
            if (look(place(in, FilePath.name(path))) != null) throw exists(path);
            needPlace(in);
            Id id = Id.random();
            newPlace(id);
            boolean done = false;
            try {
                disk.sync(DATA);
                addFolder(id, in, FilePath.name(path));
                done = true;
            } finally {
                if (!done) remove(folder(id));
            }
            return null;
        });
    }

    /** Puts a folder that has its place in "data" already under a name into another one. */
    void addFolder(Id id, Id in, String name) throws IOException {
        Label l = Label.folder(1, System.currentTimeMillis(), id, in, name);
        byte[] label = l.seal(labelKey);
        String temp = newName();
        boolean done = false;
        try {
            try (Disk.Handle h = disk.open(temp, Disk.Mode.NEW)) {
                h.write(ByteBuffer.wrap(label), 0);
                h.write(ByteBuffer.wrap(label), second(l));
                h.sync();
            }
            moveIn(temp, place(in, name), name);
            done = unsettled = true;
            disk.sync(folder(in));
        } finally {
            if (!done) remove(temp);
        }
    }

    void move(String from, String to, Stop stop) throws IOException {
        stop.check();
        if (from.equals("/")) throw new SourceException(Kind.DENIED, "The vault itself can't be moved from inside.");
        if (from.equals(to)) return;
        if (to.equals("/")) throw exists(to);
        with(changing, () -> {
            Id oldFolder = folder(FilePath.parent(from));
            String a = place(oldFolder, FilePath.name(from));
            Labels l = at(a);
            if (l == null) throw missing(from);
            Label label = here(l, from);
            clearOld(l);
            if (label.isFolder && FilePath.isIn(from, to)) {
                throw new SourceException(Kind.UNSUPPORTED, "A folder can't go into itself.");
            }
            Id newFolder = folder(FilePath.parent(to));
            String b = place(newFolder, FilePath.name(to));
            if (look(b) != null) throw exists(to);
            needPlace(newFolder);
            rename(a, l, label, newFolder, FilePath.name(to));
            return null;
        });
    }

    /**
     * Writes one label for the new place and then moves the file there. Until then the other one counts. Once the storage
     * has the move for good, that one gets the new name as well, or a bad spot in the first would bring the old one back.
     */
    void rename(String from, Labels l, Label label, Id folder, String name) throws IOException {
        String to = place(folder, name);
        settle();
        byte[] next = label.next(l.newest().count + 1, label.modified, folder, name).seal(labelKey);
        long first = l.free(label);
        label(from, next, first);
        moveIn(from, to, name);
        folders.remove(from);
        List<String> second = copies.remove(from);
        if (second != null) copies.put(to, second);
        disk.sync(parent(to));
        if (!parent(from).equals(parent(to))) disk.sync(parent(from));
        try {
            label(to, next, second(label) - first);
        } catch (IOException e) {
            // It has its new name all the same. A check finds the label that is missing.
        }
    }

    /** Gives the file of an item its place in a folder of the vault. */
    void moveIn(String from, String place, String name) throws IOException {
        try {
            disk.move(from, place);
        } catch (SourceException e) {
            throw full(e, "The folder for “" + name + "” can't take more items on this card or drive, although there is room. Put it into another one.");
        }
    }

    private void newPlace(Id folder) throws IOException {
        try {
            disk.makeFolder(folder(folder));
        } catch (SourceException e) {
            throw full(e, "This vault can't take more folders on this card or drive, although there is room.");
        }
    }

    /**
     * FAT32 has 65,536 lines for each folder, and every name in a vault takes a few. After that it says that it is full.
     * This isn't NO_SPACE, because everybody would ask for more room then.
     */
    private SourceException full(SourceException e, String why) throws IOException {
        Space s = e.kind == Kind.NO_SPACE ? disk.space() : null;
        return s == null || s.free < ROOM ? e : new SourceException(Kind.DENIED, why, e);
    }

    void delete(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw new SourceException(Kind.DENIED, "The vault itself can't be deleted from inside.");
        with(changing, () -> {
            if (!isInOrder()) Checkup.order(this);
            String place = place(path);
            Labels l = at(place);
            if (l == null) throw missing(path);
            Label label = here(l, path);
            settle();
            if (!label.isFolder) {
                dropCopies(place);
                disk.delete(place);
                return null;
            }
            clearOld(l);
            String inside = folder(label.id);
            if (disk.has(inside) && !places(label.id).isEmpty()) {
                throw new SourceException(Kind.EXISTS, quoted(path) + " isn't empty.");
            }
            disk.delete(place);
            folders.remove(place);
            disk.sync(parent(place));
            remove(inside);
            return null;
        });
    }

    private void dropCopies(String place) {
        List<String> all = copies.remove(place);
        if (all != null) all.forEach(this::remove);
    }

    void setTime(String path, long modified, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) return;
        with(changing, () -> {
            String place = place(path);
            Labels l = at(place);
            if (l == null) throw missing(path);
            Label old = here(l, path);
            clearOld(l);
            long first = l.free(old);
            label(place, old.next(l.newest().count + 1, modified, old.folder, old.name).seal(labelKey), first, second(old) - first);
            return null;
        });
    }

    /** Writes the label that counts over the other one. */
    void labelAgain(String place, Labels l) throws IOException {
        label(place, l.here.seal(labelKey), l.free(l.here));
    }

    /** Writes a label to one or both of its two places, one after the other, so that one is always whole. */
    private void label(String place, byte[] sealed, long... starts) throws IOException {
        try (Disk.Handle h = disk.open(place, Disk.Mode.CHANGE)) {
            for (long at : starts) {
                h.write(ByteBuffer.wrap(sealed), at);
                h.sync();
            }
        }
    }

    /** Where the second label of a file has its place. */
    static long second(Label l) {
        return l.isFolder ? Label.SIZE : Contents.sealedSize(l.size) - Label.SIZE;
    }

    private void putKey(String name, KeyFile k) throws IOException {
        put(name, k.bytes());
        List<Object> now = new ArrayList<>(marks);
        now.set(name.equals(KEY) ? 0 : 1, disk.mark(name));
        marks = now;
    }

    private void put(String name, byte[] bytes) throws IOException {
        String temp = newName();
        try (Disk.Handle h = disk.open(temp, Disk.Mode.NEW)) {
            h.write(ByteBuffer.wrap(bytes), 0);
            h.sync();
        }
        disk.move(temp, name);
        disk.sync("");
    }

    /** Programs that copy a vault can leave out empty folders. They come back when something goes into them. */
    private void needPlace(Id folder) throws IOException {
        if (seen.contains(folder) && !disk.has(folder(folder))) {
            throw new Lost("Something has just taken away a part of this vault. Maybe it is moving the vault's folder.");
        }
        makePlace(folder);
    }

    void makePlace(Id folder) throws IOException {
        if (!disk.has(folder(folder))) {
            newPlace(folder);
            disk.sync(DATA);
        }
        seen.add(folder);
    }

    /** For things that nobody needs any more. If one stays, the next opening or a check finds it. */
    void remove(String name) {
        try {
            disk.delete(name);
        } catch (IOException ignored) {
        }
    }

    // Places and labels

    /**
     * The folder of the vault that a file would be a piece of, by its name and place alone. Null for every other file, so
     * that hardly any file needs a closer look.
     */
    static String home(String path) {
        String in = FilePath.parent(path), above = in == null ? null : FilePath.parent(in), top = above == null ? null : FilePath.parent(above);
        if (in != null && isPiece(FilePath.name(path))) return in;
        if (above != null && (FilePath.name(in).equalsIgnoreCase(DATA) || FilePath.name(in).equalsIgnoreCase(NEW))) return above;
        return top != null && FilePath.name(above).equalsIgnoreCase(DATA) ? top : null;
    }

    /** Not every storage tells "A" from "a", and some programs make capitals of short names. */
    private static boolean isPiece(String name) {
        for (String s : new String[] {README, HIDE, DATA, NEW}) if (name.equalsIgnoreCase(s)) return true;
        return isKey(name);
    }

    static String newName() {
        return NEW + "/" + Id.random();
    }

    static String folder(Id id) {
        return DATA + "/" + id;
    }

    static String parent(String place) {
        return place.substring(0, place.lastIndexOf('/'));
    }

    /** Where an item with this name lies. */
    String place(Id folder, String name) throws SourceException {
        return folder(folder) + "/" + Crypto.base32(Crypto.hmac(nameKey, folder.bytes, Label.nameBytes(name)), NAME_BYTES);
    }

    private String place(String path) throws IOException {
        return place(folder(FilePath.parent(path)), FilePath.name(path));
    }

    /** All items in a folder. Anything else that got there isn't the vault's. */
    List<String> places(Id folder) throws IOException {
        String in = folder(folder);
        List<String> all = new ArrayList<>();
        disk.list(in, n -> {
            if (isItem(n)) all.add(in + "/" + n);
        });
        return all;
    }

    static boolean isItem(String name) {
        return Crypto.fromBase32(name, NAME_BYTES) != null;
    }

    private Id folder(String path) throws IOException {
        List<Id> way = way(path);
        return way.get(way.size() - 1);
    }

    /** The folders from the first one down to this path. */
    private List<Id> way(String path) throws IOException {
        List<Id> way = new ArrayList<>();
        way.add(top);
        for (String p : FilePath.chain(path)) {
            if (p.equals("/")) continue;
            String place = place(way.get(way.size() - 1), FilePath.name(p));
            Object mark = disk.mark(place);
            Way known = folders.get(place);
            if (known == null || !known.mark.equals(mark)) {
                Labels l = look(place);
                Label label = l == null ? null : here(l, p);
                if (mark == null || label == null || !label.isFolder) throw noFolder(path);
                folders.put(place, known = new Way(label.id, mark));
            }
            if (way.contains(known.id)) throw damaged(p);
            way.add(known.id);
        }
        return way;
    }

    /** The two labels of a file on the storage. One that is damaged or not of this vault is null. */
    final class Labels {
        final Label first, second;
        /** The newest one that belongs to this place, or null. */
        final Label here;
        /** Why the storage couldn't read a part of them, now at least. Or null. */
        final SourceException trouble;
        /** One of them is there, and yet none opens here. So another vault has made it, or a later version of the app. */
        final boolean foreign;
        private final byte[] bytes;

        /** Quick is for looking only. A file whose first label belongs to this place has all that it takes. */
        Labels(String place, Disk.Handle h, boolean quick) throws IOException {
            byte[] b = new byte[2 * Label.SIZE];
            SourceException atStart = fill(b, 0, h, 0), atEnd = null;
            first = Label.open(labelKey, b, 0);
            if (quick && first != null && !first.isFolder && fits(first, place)) {
                here = second = first;
                trouble = null;
                foreign = false;
                bytes = null;
                return;
            }
            long end = first != null ? second(first) : h.size() - Label.SIZE;
            if (end >= Label.SIZE) atEnd = fill(b, Label.SIZE, h, end);
            trouble = atStart != null ? atStart : atEnd;
            second = Arrays.equals(b, 0, Label.SIZE, b, Label.SIZE, b.length) ? first : Label.open(labelKey, b, Label.SIZE);
            foreign = newest() == null && (Label.starts(b, 0) || Label.starts(b, Label.SIZE));
            bytes = foreign ? b : null;
            Label newer = newest(), older = newer == first ? second : first;
            here = fits(newer, place) ? newer : fits(older, place) ? older : null;
        }

        /** Where the storage has a bad spot, it stays empty. Returns why. */
        private SourceException fill(byte[] b, int to, Disk.Handle h, long at) throws IOException {
            try {
                h.read(ByteBuffer.wrap(b, to, Label.SIZE), at);
                return null;
            } catch (SourceException e) {
                if (e.kind != Kind.DAMAGED) throw e;
                return e;
            }
        }

        private boolean fits(Label l, String place) throws SourceException {
            return l != null && place(l.folder, l.name).equals(place);
        }

        Label newest() {
            return first == null || second != null && second.count > first.count ? second : first;
        }

        /**
         * Where a label goes that is to take the place of this one: where this one isn't, so that it stays whole until the
         * new one is there. If it is in both places, then to the start, because that is all that a quick look reads.
         */
        long free(Label used) throws SourceException {
            return used == first && !isSettled() ? second(used) : 0;
        }

        /** Whether both are whole and say the same, so that the last change came to its end. */
        boolean isSettled() throws SourceException {
            return first != null && second != null && (first == second || first.isSame(second));
        }

        /** Whether it is a later version of the app for sure, and not another vault. */
        boolean isLater() {
            return foreign && (Label.isLater(labelKey, bytes, 0) || Label.isLater(labelKey, bytes, Label.SIZE));
        }
    }

    /** Null if nothing is there. */
    Labels labels(String place) throws IOException {
        return labels(place, false);
    }

    private Labels labels(String place, boolean quick) throws IOException {
        try (Disk.Handle h = disk.open(place, Disk.Mode.READ)) {
            return new Labels(place, h, quick);
        } catch (SourceException e) {
            if (e.kind == Kind.NOT_FOUND) return null;
            throw e;
        }
    }

    /**
     * The same, but without what a card can leave behind when it is pulled out while a folder is being moved: both
     * places. Whoever deletes what looks like a second copy would delete the only one, so the old place counts as empty.
     */
    private Labels at(String place) throws IOException {
        return at(labels(place, false));
    }

    /** Enough to know what is there, but not to change it. */
    private Labels look(String place) throws IOException {
        return at(labels(place, true));
    }

    private Labels at(Labels l) throws IOException {
        if (l == null || l.here == null || !l.here.isFolder || l.here == l.newest()) return l;
        return sameFolder(l.newest(), l.here) ? null : l;
    }

    /** Takes away what is left at a folder's old place, before its labels forget where that was. */
    private void clearOld(Labels l) throws IOException {
        Label now = l.here, old = now == l.first ? l.second : l.first;
        if (!now.isFolder || old == null || old.folder.equals(now.folder) && old.name.equals(now.name) || !sameFolder(old, now)) return;
        String place = place(old.folder, old.name);
        disk.delete(place);
        disk.sync(parent(place));
    }

    /** Whether the place that the one label names has the folder that the other one is for. */
    private boolean sameFolder(Label there, Label folder) throws IOException {
        Labels l = labels(place(there.folder, there.name), true);
        return l != null && l.here != null && l.here.id.equals(folder.id);
    }

    private static Label here(Labels l, String path) throws SourceException {
        if (l.here == null) throw damaged(path);
        return l.here;
    }

    private static String quoted(String path) {
        return "“" + FilePath.name(path) + "”";
    }

    private static SourceException missing(String path) {
        return new SourceException(Kind.NOT_FOUND, quoted(path) + " isn't in the vault any more.");
    }

    private static SourceException noFolder(String path) {
        return new SourceException(Kind.NOT_FOUND, "The folder for " + quoted(path) + " isn't in the vault any more.");
    }

    private static SourceException exists(String path) {
        return new SourceException(Kind.EXISTS, quoted(path) + " is in the vault already.");
    }

    private static SourceException isFolder(String path) {
        return new SourceException(Kind.UNSUPPORTED, quoted(path) + " is a folder.");
    }

    private static SourceException damaged(String path) {
        return new SourceException(Kind.DAMAGED, quoted(path) + " was damaged or changed in the vault's folder. It can't be shown.");
    }

    /** An open file that stops working when the vault is locked, or when nobody waits for it any more. */
    private final class Held implements Disk.Handle {
        private final Disk.Handle file;
        private final Stop stop;
        private final Runnable end = this::end;

        Held(Disk.Handle file, Stop stop) {
            this.file = file;
            this.stop = stop;
            open.add(this);
            stop.onStop(end);
        }

        @Override
        public void check() throws IOException {
            stop.check();
            if (locked) throw locked();
        }

        /** Once it has ended, the storage only says that the file is closed. The reason is what counts. */
        private <T> T use(Work<T> work) throws IOException {
            check();
            try {
                return work.run();
            } catch (IOException e) {
                check();
                throw e;
            }
        }

        @Override
        public int read(ByteBuffer to, long at) throws IOException {
            return use(() -> file.read(to, at));
        }

        @Override
        public void write(ByteBuffer from, long at) throws IOException {
            use(() -> {
                file.write(from, at);
                return null;
            });
        }

        @Override
        public long size() throws IOException {
            return use(file::size);
        }

        @Override
        public void sync() throws IOException {
            use(() -> {
                file.sync();
                return null;
            });
        }

        @Override
        public void close() throws IOException {
            stop.forget(end);
            open.remove(this);
            file.close();
        }

        void end() {
            try {
                close();
            } catch (IOException ignored) {
                // Nobody uses it any more.
            }
        }
    }
}
