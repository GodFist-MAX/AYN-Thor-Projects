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
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * An open vault, with its keys in memory. VAULT.md says what lies where, and why each change has its steps in exactly
 * this order. Paths are those of {@link dev.thorfiles.fs.FileSource}.
 */
final class Vault implements Closeable {
    static final String KEY = "vault.key", COPY = "vault-copy.key", README = "READ ME.txt", HIDE = ".nomedia";
    static final String DATA = "data", NEW = "new";
    /** What lies directly in the vault's folder. */
    private static final Set<String> PIECES = new HashSet<>(Arrays.asList(KEY, COPY, README, HIDE, DATA, NEW));
    private static final int NAME_BYTES = 20;
    /** How many labels a helper reads in a row. */
    private static final int HANDFUL = 32;
    private static final ExecutorService HELPERS = helpers(4);

    interface Work<T> {
        T run() throws IOException;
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
    /** The ids of folders by the place of their item. */
    private final Map<String, Id> folders = new ConcurrentHashMap<>();
    /** Whether the storage may still know a file by its name in "new" that has its place already. */
    private boolean unsettled;
    private volatile KeyFile keyFile;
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
        v.put(key);
        return v;
    }

    /**
     * Opens a vault, or returns null if it is the wrong password. Takes about a second for each key file that it tries.
     * The spare is the app's own copy of the key file, or null.
     */
    static Vault open(Disk disk, char[] password, KeyFile spare) throws IOException {
        KeyFile[] both = keyFiles(disk, spare);
        Vault empty = null;
        for (KeyFile k : usable(both, spare)) {
            byte[] master = k.open(password);
            if (master == null) continue;
            Vault v = new Vault(disk, k, master);
            if (disk.has(folder(v.top))) return v.start(both);
            empty = v;
        }
        if (empty == null) return null;
        // Programs that copy folders can leave out empty ones, so an empty vault may have lost its first folder.
        boolean[] others = new boolean[1];
        if (disk.has(DATA)) disk.list(DATA, n -> others[0] |= Id.read(n) != null);
        if (others[0]) throw new SourceException(Kind.DAMAGED, "The key file in this folder belongs to another vault.");
        return empty.start(both);
    }

    /**
     * Opens a vault with the master key that the fingerprint gave back. Returns null if it takes the password this time:
     * nobody can tell without it whether a key file that the app doesn't know is right.
     */
    static Vault open(Disk disk, byte[] master, KeyFile known) throws IOException {
        KeyFile[] both = keyFiles(disk, known);
        for (KeyFile k : both) {
            if (k != null && !k.equals(known)) return null;
        }
        Vault v = new Vault(disk, known, master.clone());
        return disk.has(folder(v.top)) ? v.start(both) : null;
    }

    /** What is known about a vault without its password. Throws NOT_FOUND if there is none. */
    static KeyFile look(Disk disk) throws IOException {
        return usable(keyFiles(disk, null), null).iterator().next();
    }

    /**
     * What a password is tried on. The spare counts if the folder has lost its key files, or has got older ones or
     * another vault's. If it has newer ones, the password was changed on another device and the old one is out.
     */
    private static Set<KeyFile> usable(KeyFile[] both, KeyFile spare) {
        Set<KeyFile> all = new LinkedHashSet<>();
        boolean counts = spare != null;
        for (KeyFile k : both) {
            if (k == null) continue;
            all.add(k);
            counts &= !(spare != null && Arrays.equals(k.vault, spare.vault) && k.changes >= spare.changes);
        }
        if (counts) all.add(spare);
        return all;
    }

    /** The two in the folder, null for one that can't be used. Throws if nothing is left to open the vault with. */
    private static KeyFile[] keyFiles(Disk disk, KeyFile spare) throws IOException {
        KeyFile[] both = new KeyFile[2];
        SourceException why = null;
        for (int i = 0; i < 2; i++) {
            try (Disk.Handle h = disk.open(i == 0 ? KEY : COPY, Disk.Mode.READ)) {
                // One byte more, so that a file that is too long doesn't pass for a whole one.
                byte[] b = new byte[KeyFile.SIZE + 1];
                int n = h.read(ByteBuffer.wrap(b), 0);
                both[i] = KeyFile.read(Arrays.copyOf(b, Math.max(0, n)));
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DAMAGED) throw e;
                // A damaged key file says more than a missing one.
                if (why == null || e.kind == Kind.DAMAGED) why = e;
            }
        }
        if (both[0] == null && both[1] == null && (spare == null || !disk.has(DATA))) {
            throw why.kind == Kind.DAMAGED ? why : new SourceException(Kind.NOT_FOUND, "There is no vault in this folder.", why);
        }
        return both;
    }

    private Vault start(KeyFile[] both) throws IOException {
        try {
            if (!disk.has(NEW)) disk.makeFolder(NEW);
            if (!disk.has(DATA)) disk.makeFolder(DATA);
            needPlace(top);
            disk.list(NEW, unfinished::add);
            // The one that opened the vault replaces the other, which is damaged or has another password.
            if (!keyFile.equals(both[1])) put(COPY, keyFile.bytes());
            if (!keyFile.equals(both[0])) put(KEY, keyFile.bytes());
        } catch (SourceException e) {
            // Storage that can only be read is no reason to keep the vault closed.
            if (e.kind == Kind.OFFLINE) throw e;
        }
        return this;
    }

    KeyFile keyFile() {
        return keyFile;
    }

    /** Whether this is the vault's password. Takes about a second. */
    boolean knows(char[] password) throws SourceException {
        byte[] m = keyFile.open(password);
        Crypto.wipe(m);
        return m != null;
    }

    /** From now on, the vault opens with this password only. */
    void changePassword(char[] password, SlowKey.Cost cost) throws IOException {
        KeyFile now = keyFile;
        KeyFile next = with(looking, () -> KeyFile.make(now.vault, now.changes + 1, master, password, cost));
        put(next);
        keyFile = next;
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
        } finally {
            changing.unlock();
        }
    }

    <T> T with(Lock lock, Work<T> work) throws IOException {
        lock.lock();
        try {
            if (locked) throw locked();
            return work.run();
        } finally {
            lock.unlock();
        }
    }

    static SourceException locked() {
        return new SourceException(Kind.LOCKED, "The vault is locked.");
    }

    // Looking

    FileItem stat(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) return FileItem.folder("/", -1);
        return with(looking, () -> {
            try {
                Labels l = at(place(path));
                return l == null ? null : item(path, here(l, path), l.length);
            } catch (SourceException e) {
                if (e.kind == Kind.NOT_FOUND) return null;
                throw e;
            }
        });
    }

    /** Hands over what is in the folder, and returns how many items in it can't be read. */
    int list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        stop.check();
        List<Id> way = new ArrayList<>();
        List<String> places = new ArrayList<>();
        with(looking, () -> {
            way.addAll(way(folder));
            Id in = way.get(way.size() - 1);
            if (!disk.has(folder(in))) {
                throw new SourceException(Kind.DAMAGED, "What was in " + quoted(folder) + " isn't in the vault's folder any more. "
                        + "If it was empty, nothing is lost, and a check of the vault puts it right.");
            }
            places.addAll(places(in));
            return null;
        });
        String base = folder.equals("/") ? "/" : folder + "/";
        if (places.size() <= HANDFUL) return look(base, way, places, stop).handOver(out);
        List<Future<Seen>> parts = new ArrayList<>();
        try {
            for (int i = 0; i < places.size(); i += HANDFUL) {
                List<String> some = places.subList(i, Math.min(places.size(), i + HANDFUL));
                parts.add(HELPERS.submit(() -> look(base, way, some, stop)));
            }
            int unreadable = 0;
            for (Future<Seen> p : parts) unreadable += p.get().handOver(out);
            return unreadable;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException) throw (IOException) e.getCause();
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        } finally {
            for (Future<Seen> p : parts) p.cancel(false);
        }
    }

    private static final class Seen {
        final List<FileItem> items = new ArrayList<>();
        int unreadable;

        int handOver(Consumer<FileItem> out) {
            items.forEach(out);
            return unreadable;
        }
    }

    private Seen look(String base, List<Id> way, List<String> places, Stop stop) throws IOException {
        Seen s = new Seen();
        for (String place : places) {
            stop.check();
            with(looking, () -> {
                Labels l = at(place);
                if (l == null) return null;
                // A folder inside itself can only come from old copies that were put back, and would never end.
                if (l.here == null || l.here.isFolder && way.contains(l.here.id)) s.unreadable++;
                else s.items.add(item(base + l.here.name, l.here, l.length));
                return null;
            });
        }
        return s;
    }

    private static FileItem item(String path, Label l, long length) {
        return l.isFolder ? FileItem.folder(path, l.modified) : FileItem.file(path, Contents.plainSize(length), l.modified);
    }

    SeekableByteChannel open(String path, Stop stop) throws IOException {
        stop.check();
        return with(looking, () -> {
            if (path.equals("/")) throw isFolder(path);
            String place = place(path);
            Labels l = at(place);
            if (l == null) throw missing(path);
            Label label = here(l, path);
            if (label.isFolder) throw isFolder(path);
            return read(place, label, stop);
        });
    }

    SeekableByteChannel read(String place, Label label, Stop stop) throws IOException {
        Held h = new Held(disk.open(place, Disk.Mode.READ), stop);
        boolean good = false;
        try {
            SeekableByteChannel c = contents.reader(h, label.id);
            good = true;
            return c;
        } finally {
            if (!good) h.end();
        }
    }

    Space space() throws IOException {
        return disk.space();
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
        Space room = disk.space();
        if (size >= 0 && room != null && Contents.sealedSize(size) > room.free) {
            throw new SourceException(Kind.NO_SPACE, "There isn't enough room on the vault's storage for " + quoted(path) + ".");
        }
        return new Sink(path, folder, size, replace, stop);
    }

    /** Whether there is something to replace. Throws if it must not be replaced. */
    private boolean checkFree(String place, String path, boolean replace) throws IOException {
        Labels there = at(place);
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
        private long written, modified = System.currentTimeMillis();
        private boolean broken, done;

        Sink(String path, Id folder, long size, boolean replace, Stop stop) throws IOException {
            this.path = path;
            this.name = FilePath.name(path);
            this.folder = folder;
            this.size = size;
            this.replace = replace;
            file = new Held(disk.open(temp, Disk.Mode.NEW), stop);
            try {
                sealed = contents.writer(file, id);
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
            sealed.close();
            byte[] label = with(looking, () -> new Label(false, 1, modified, id, folder, name).seal(labelKey));
            file.write(ByteBuffer.wrap(label), 0);
            file.write(ByteBuffer.wrap(label), Label.SIZE);
            file.sync();
            file.close();
            with(changing, () -> {
                if (!disk.has(folder(folder))) throw noFolder(path);
                String place = place(folder, name);
                if (checkFree(place, path, replace)) settle();
                disk.move(temp, place);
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
            if (at(place(in, FilePath.name(path))) != null) throw exists(path);
            needPlace(in);
            Id id = Id.random();
            disk.makeFolder(folder(id));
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
        byte[] label = new Label(true, 1, System.currentTimeMillis(), id, in, name).seal(labelKey);
        String temp = newName();
        boolean done = false;
        try {
            try (Disk.Handle h = disk.open(temp, Disk.Mode.NEW)) {
                h.write(ByteBuffer.wrap(label), 0);
                h.write(ByteBuffer.wrap(label), Label.SIZE);
                h.sync();
            }
            disk.move(temp, place(in, name));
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
            if (at(b) != null) throw exists(to);
            needPlace(newFolder);
            rename(a, l, label, newFolder, FilePath.name(to));
            return null;
        });
    }

    /** Writes the label that isn't in use for the new place, then moves the file there. Until then the old one counts. */
    void rename(String from, Labels l, Label label, Id folder, String name) throws IOException {
        String to = place(folder, name);
        settle();
        label(from, new Label(label.isFolder, l.count() + 1, label.modified, label.id, folder, name), l.unused(label));
        disk.move(from, to);
        folders.remove(from);
        disk.sync(parent(to));
        if (!parent(from).equals(parent(to))) disk.sync(parent(from));
    }

    void delete(String path, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) throw new SourceException(Kind.DENIED, "The vault itself can't be deleted from inside.");
        with(changing, () -> {
            String place = place(path);
            Labels l = at(place);
            if (l == null) throw missing(path);
            Label label = here(l, path);
            settle();
            if (!label.isFolder) {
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

    void setTime(String path, long modified, Stop stop) throws IOException {
        stop.check();
        if (path.equals("/")) return;
        with(changing, () -> {
            String place = place(path);
            Labels l = at(place);
            if (l == null) throw missing(path);
            Label old = here(l, path);
            clearOld(l);
            int first = l.unused(old);
            label(place, new Label(old.isFolder, l.count() + 1, modified, old.id, old.folder, old.name), first, Label.SIZE - first);
            return null;
        });
    }

    /** Writes a label to one or both of its two places, one after the other, so that one is always whole. */
    void label(String place, Label label, int... starts) throws IOException {
        byte[] sealed = label.seal(labelKey);
        try (Disk.Handle h = disk.open(place, Disk.Mode.CHANGE)) {
            for (int at : starts) {
                h.write(ByteBuffer.wrap(sealed), at);
                h.sync();
            }
        }
    }

    void put(KeyFile k) throws IOException {
        put(COPY, k.bytes());
        put(KEY, k.bytes());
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
    void needPlace(Id folder) throws IOException {
        if (disk.has(folder(folder))) return;
        disk.makeFolder(folder(folder));
        disk.sync(DATA);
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
        if (in != null && PIECES.contains(FilePath.name(path))) return in;
        if (above != null && (FilePath.name(in).equals(DATA) || FilePath.name(in).equals(NEW))) return above;
        return top != null && FilePath.name(above).equals(DATA) ? top : null;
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
            if (Crypto.fromBase32(n, NAME_BYTES) != null) all.add(in + "/" + n);
        });
        return all;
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
            Id id = folders.get(place);
            if (id == null) {
                Labels l = at(place);
                Label label = l == null ? null : here(l, p);
                if (label == null || !label.isFolder) throw noFolder(path);
                id = label.id;
                folders.put(place, id);
            }
            if (way.contains(id)) throw damaged(p);
            way.add(id);
        }
        return way;
    }

    /** The two labels at the start of a file on the storage. One that is damaged or not of this vault is null. */
    final class Labels {
        final Label first, second;
        /** The newest one that belongs to this place, or null. */
        final Label here;
        final long length;

        Labels(String place, Disk.Handle h) throws IOException {
            byte[] b = new byte[2 * Label.SIZE];
            length = h.size();
            h.read(ByteBuffer.wrap(b), 0);
            first = Label.open(labelKey, b, 0);
            boolean same = Arrays.equals(b, 0, Label.SIZE, b, Label.SIZE, b.length);
            second = same ? first : Label.open(labelKey, b, Label.SIZE);
            Label newer = newest(), older = newer == first ? second : first;
            here = fits(newer, place) ? newer : fits(older, place) ? older : null;
        }

        private boolean fits(Label l, String place) throws SourceException {
            return l != null && place(l.folder, l.name).equals(place);
        }

        Label newest() {
            return first == null || second != null && second.count > first.count ? second : first;
        }

        long count() {
            return newest().count;
        }

        /** Where the label starts that isn't this one. */
        int unused(Label used) {
            return used == first ? Label.SIZE : 0;
        }
    }

    /** Null if nothing is there. */
    Labels labels(String place) throws IOException {
        try (Disk.Handle h = disk.open(place, Disk.Mode.READ)) {
            return new Labels(place, h);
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
        Labels l = labels(place);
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
        Labels l = labels(place(there.folder, there.name));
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
