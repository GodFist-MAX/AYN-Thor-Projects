package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** A place in memory that works in the same small steps as a real one, and in which things go wrong when a test says so. */
final class MemorySource implements FileSource {
    private static final class Node {
        String name, link;
        Map<String, Node> kids;
        byte[] data;
        long modified = System.currentTimeMillis();

        Node(String name, boolean folder) {
            this.name = name;
            if (folder) kids = new TreeMap<>();
            else data = new byte[0];
        }
    }

    private final String id;
    private final Script script;
    private final EnumSet<Can> can = EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.SPACE);
    private final Node root;
    /** "a" and "A" are the same name. */
    boolean noCase;
    /** Refuses the names that an SD card refuses. */
    boolean fat;
    /**
     * Leaves everything with a dot at its start out of its lists, as some web servers do. They would delete it along with
     * its folder, so the app keeps every folder there.
     */
    boolean hides;
    /** Sets times in steps of two seconds, as a card does. */
    boolean coarse;
    /** In bytes. */
    long room = 1L << 40, biggest = -1;
    volatile boolean offline;
    /** Why it throws instead of working, such as LOCKED. */
    volatile SourceException.Kind closed;
    /** What a broken card throws. */
    volatile IOException fault;
    /** Paths that can't be deleted, moved or read. */
    final Set<String> stuck = new HashSet<>(), unreadable = new HashSet<>();
    /** What a damaged card can't read the name of. Its folder leaves that out without an error, and takes it along when it is deleted. */
    final Set<String> hidden = new HashSet<>();
    /** What its folder lists without size and date, because nobody can look at it. Right after that, the place is gone. */
    final Set<String> unseen = new HashSet<>();
    /** Why those can't be read. */
    SourceException.Kind bad = SourceException.Kind.DENIED;
    /** Names of files that get other bytes than they were given, as on a broken card. */
    final Set<String> broken = new HashSet<>();
    /** Folders below the root that are disks of their own. */
    final Set<String> disks = new HashSet<>();
    /** Whether volume() knows about them. A server doesn't. */
    boolean tellsDisks = true;
    /**
     * Whether a file that is being written can be seen and says where it is, or comes all at once. Whether it takes its time
     * before the first byte, and whether the place compares it itself.
     */
    boolean tellsPart = true, timesFirst, compares;
    /** Folders keep the time when something last changed in them, as on a server. */
    boolean undatedFolders;
    /** Closing a file that was only read fails, as it can in Android's shared storage. */
    boolean badCloses;
    /** Whether its own trash says how to bring something back. */
    boolean tellsNotes = true;
    /** How many jobs keep it from locking itself, and how often a file was opened to read it. */
    final AtomicInteger busy = new AtomicInteger(), opened = new AtomicInteger();
    /** How many bytes were read from it. */
    final AtomicInteger taken = new AtomicInteger();
    /** What went away with a call of its own: into the trash of the place, or for good. */
    final List<String> trashed = Collections.synchronizedList(new ArrayList<>()), deleted = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Binned> trash;
    private int notes;
    private long used;

    MemorySource(String id, Script script) {
        this.id = id;
        this.script = script;
        root = new Node("", true);
        trash = new TreeMap<>();
    }

    /** The same storage under another name. */
    MemorySource(String id, MemorySource other) {
        this.id = id;
        script = other.script;
        root = other.root;
        trash = other.trash;
    }

    /** What lies in the trash of the place itself. */
    private static final class Binned {
        final String path;
        final Node node;

        Binned(String path, Node node) {
            this.path = path;
            this.node = node;
        }
    }

    MemorySource can(Can... more) {
        can.addAll(Arrays.asList(more));
        return this;
    }

    MemorySource cannot(Can... less) {
        can.removeAll(Arrays.asList(less));
        return this;
    }

    // For tests, without any points

    synchronized MemorySource file(String path, String text, long modified) {
        return file(path, text.getBytes(), modified);
    }

    synchronized MemorySource file(String path, byte[] data, long modified) {
        folder(FilePath.parent(path));
        Node n = new Node(FilePath.name(path), false);
        n.data = data;
        n.modified = modified;
        Node old = find(FilePath.parent(path)).kids.put(key(n.name), n);
        used += data.length - (old == null || old.data == null ? 0 : old.data.length);
        return this;
    }

    synchronized MemorySource link(String path, String to) {
        file(path, "", 1000);
        find(path).link = to;
        return this;
    }

    synchronized MemorySource folder(String path) {
        Node at = root;
        for (String n : path.split("/")) if (!n.isEmpty()) at = at.kids.computeIfAbsent(key(n), k -> new Node(n, true));
        return this;
    }

    synchronized boolean has(String path) {
        return find(path) != null;
    }

    synchronized byte[] data(String path) {
        return find(path).data;
    }

    synchronized long time(String path) {
        return find(path).modified;
    }

    synchronized void time(String path, long modified) {
        find(path).modified = modified;
    }

    synchronized void remove(String path) {
        Node n = find(FilePath.parent(path)).kids.remove(key(FilePath.name(path)));
        used -= size(n);
    }

    synchronized long free() {
        return room - used;
    }

    interface Visitor {
        /** Data is null for a folder. */
        void item(String path, byte[] data, long modified);
    }

    synchronized void each(Visitor v) {
        each("", root, v);
        trash.forEach((note, b) -> each("/.thorfiles/trash/" + note + "/" + b.node.name, b.node, v));
    }

    private static void each(String path, Node n, Visitor v) {
        if (!path.isEmpty()) v.item(path, n.link != null ? ("-> " + n.link).getBytes() : n.data, n.modified);
        if (n.kids != null) for (Node k : n.kids.values()) each(path + "/" + k.name, k, v);
    }

    private static long size(Node n) {
        if (n.kids == null) return n.data.length;
        long all = 0;
        for (Node k : n.kids.values()) all += size(k);
        return all;
    }

    private String key(String name) {
        return noCase ? name.toLowerCase(Locale.ROOT) : name;
    }

    private Node find(String path) {
        Node at = root;
        for (String n : path.split("/")) {
            if (n.isEmpty()) continue;
            at = at.kids == null ? null : at.kids.get(key(n));
            if (at == null) return null;
        }
        return at;
    }

    // The source itself

    private static SourceException bad(SourceException.Kind kind, String path) {
        return new SourceException(kind, kind + " at " + path);
    }

    private void pass() throws IOException {
        script.pass();
        if (offline) throw bad(SourceException.Kind.OFFLINE, id);
        if (closed != null) throw bad(closed, id);
        if (fault != null) throw fault;
    }

    /** A call that is stopped doesn't say whether it still did its work. */
    private void pass(Stop stop) throws IOException {
        pass();
        stop.check();
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Set<Can> can() {
        return can;
    }

    @Override
    public String volume(String path) {
        return tellsDisks ? disk(path) : "/";
    }

    private String disk(String path) {
        for (String d : disks) if (FilePath.isIn(d, path)) return d;
        return "/";
    }

    private static FileItem item(String path, Node n) {
        return new FileItem(path, n.kids != null, n.link != null, n.kids != null ? -1 : n.data.length, n.modified);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        pass();
        synchronized (this) {
            Node n = find(path);
            if (unseen.contains(path)) {
                offline = true;
                throw bad(SourceException.Kind.DAMAGED, path);
            }
            return n == null || hidden.contains(path) ? null : item(path, n);
        }
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        pass();
        List<FileItem> all = new ArrayList<>();
        synchronized (this) {
            Node n = find(folder);
            if (n == null) throw bad(SourceException.Kind.NOT_FOUND, folder);
            if (n.kids == null) throw bad(SourceException.Kind.UNSUPPORTED, folder);
            if (unreadable.contains(folder)) throw bad(bad, folder);
            for (Node k : n.kids.values()) {
                String path = FilePath.join(folder, k.name);
                if (!hidden.contains(path) && !(hides && k.name.startsWith("."))) all.add(unseen.contains(path) ? new FileItem(path, false, false, -1, -1) : item(path, k));
            }
        }
        for (FileItem i : all) {
            stop.check();
            out.accept(i);
        }
        stop.check();
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        pass();
        synchronized (this) {
            Node n = find(path);
            if (n != null && n.link != null) n = find(n.link);
            if (n == null) throw bad(SourceException.Kind.NOT_FOUND, path);
            if (n.kids != null) throw bad(SourceException.Kind.UNSUPPORTED, path);
            if (unreadable.contains(path)) throw bad(bad, path);
            opened.incrementAndGet();
            return new Channel(n, stop);
        }
    }

    private final class Channel implements SeekableByteChannel {
        private final Node node;
        private final Stop stop;
        private long at;
        private boolean open = true;

        Channel(Node node, Stop stop) {
            this.node = node;
            this.stop = stop;
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            stop.check();
            pass();
            byte[] b = node.data;
            if (at >= b.length) return -1;
            int n = (int) Math.min(to.remaining(), b.length - at);
            to.put(b, (int) at, n);
            at += n;
            taken.addAndGet(n);
            return n;
        }

        @Override
        public int write(ByteBuffer from) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            at = to;
            return this;
        }

        @Override
        public long size() {
            return node.data.length;
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() throws IOException {
            open = false;
            if (badCloses) throw new IOException("I/O error");
        }
    }

    /** The folder that something new goes into. */
    private Node above(String path) throws IOException {
        Node n = find(FilePath.parent(path));
        if (n == null || n.kids == null) throw bad(SourceException.Kind.NOT_FOUND, path);
        String name = FilePath.name(path);
        if (fat) for (int i = 0; i < name.length(); i++) if ("\"*:<>?\\|".indexOf(name.charAt(i)) >= 0) throw bad(SourceException.Kind.BAD_NAME, path);
        if (fat && !StandardCharsets.UTF_8.newEncoder().canEncode(name)) throw bad(SourceException.Kind.BAD_NAME, path);
        return n;
    }

    /** A new name for a thing in the same disk, or an empty one that keeps the name for a moment. */
    private void put(String path, Node n) {
        n.name = FilePath.name(path);
        Node above = find(FilePath.parent(path));
        above.kids.put(key(n.name), n);
        above.modified = System.currentTimeMillis();
    }

    private void take(String path, Node n) {
        Node above = find(FilePath.parent(path));
        above.kids.remove(key(FilePath.name(path)), n);
        above.modified = System.currentTimeMillis();
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        pass();
        Sink out;
        synchronized (this) {
            above(path);
            Node there = find(path);
            if (there != null && (!replace || there.kids != null)) throw bad(SourceException.Kind.EXISTS, path);
            if (size > free()) throw bad(SourceException.Kind.NO_SPACE, path);
            String part = FilePath.join(FilePath.parent(path), FileSink.partName());
            out = new Sink(path, part, size, replace, stop);
            if (tellsPart) put(part, out.node);
        }
        pass();
        return out;
    }

    private final class Sink extends FileSink {
        final Node node;
        private final String path, part;
        private final long size;
        private final boolean replace;
        private final Stop stop;
        private boolean done;
        private long time = -1;

        Sink(String path, String part, long size, boolean replace, Stop stop) {
            this.path = path;
            this.part = part;
            this.size = size;
            this.replace = replace;
            this.stop = stop;
            node = new Node(FilePath.name(part), false);
        }

        @Override
        public String part() {
            return tellsPart ? part : null;
        }

        @Override
        public void setTime(long modified) {
            if (node.data.length > 0) throw new IllegalStateException("the time comes before the first byte");
            if (timesFirst) time = modified;
        }

        @Override
        public boolean checked() {
            if (!done) throw new IllegalStateException("nothing was compared yet");
            return compares;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            stop.check();
            pass();
            synchronized (MemorySource.this) {
                int fits = (int) Math.min(len, free()), had = node.data.length;
                node.data = Arrays.copyOf(node.data, had + fits);
                System.arraycopy(b, off, node.data, had, fits);
                node.modified = System.currentTimeMillis();
                used += fits;
                if (fits < len) throw bad(SourceException.Kind.NO_SPACE, path);
            }
        }

        @Override
        public void commit() throws IOException {
            stop.check();
            pass();
            if (size >= 0 && node.data.length != size) throw bad(SourceException.Kind.DAMAGED, path);
            Node empty = null;
            synchronized (MemorySource.this) {
                Node there = find(path);
                if (!replace) {
                    if (there != null) throw bad(SourceException.Kind.EXISTS, path);
                    if (tellsPart) put(path, empty = new Node(FilePath.name(path), false));
                } else if (there != null) {
                    used -= there.data.length;
                }
            }
            if (empty != null) pass();
            synchronized (MemorySource.this) {
                take(part, node);
                put(path, node);
                if (broken.contains(node.name)) node.data[node.data.length / 2] ^= 1;
                if (time >= 0) node.modified = coarse ? time / 2000 * 2000 : time;
                done = true;
            }
            pass(stop);
        }

        @Override
        public void close() throws IOException {
            if (done) return;
            pass();
            synchronized (MemorySource.this) {
                take(part, node);
                used -= node.data.length;
                done = true;
            }
        }
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        pass(stop);
        synchronized (this) {
            above(path);
            if (find(path) != null) throw bad(SourceException.Kind.EXISTS, path);
            if (free() <= 0) throw bad(SourceException.Kind.NO_SPACE, path);
            put(path, new Node(FilePath.name(path), true));
        }
        pass(stop);
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        pass(stop);
        Node what, empty = null;
        synchronized (this) {
            what = find(from);
            if (what == null) throw bad(SourceException.Kind.NOT_FOUND, from);
            if (stuck.contains(from)) throw bad(SourceException.Kind.DENIED, from);
            above(to);
            if (!disk(from).equals(disk(to))) throw bad(SourceException.Kind.UNSUPPORTED, from);
            if (FilePath.isIn(from, to) && !from.equals(to)) throw bad(SourceException.Kind.UNSUPPORTED, from);
            Node there = find(to);
            if (there != null && there != what) throw bad(SourceException.Kind.EXISTS, to);
            if (there == null) put(to, empty = new Node(FilePath.name(to), what.kids != null));
        }
        if (empty != null) pass();
        synchronized (this) {
            take(from, what);
            put(to, what);
        }
        pass(stop);
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        if (!can.contains(Can.COPY_INSIDE)) return false;
        pass();
        Node n, all;
        synchronized (this) {
            all = find(from);
            if (all == null) throw bad(SourceException.Kind.NOT_FOUND, from);
            above(to);
            if (find(to) != null) throw bad(SourceException.Kind.EXISTS, to);
            n = new Node(FilePath.name(to), false);
            put(to, n);
            n.data = Arrays.copyOf(all.data, all.data.length / 2);
            used += n.data.length;
        }
        pass();
        synchronized (this) {
            used += all.data.length - n.data.length;
            n.data = all.data.clone();
        }
        pass(stop);
        return true;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        pass(stop);
        synchronized (this) {
            Node n = find(path);
            if (n == null) throw bad(SourceException.Kind.NOT_FOUND, path);
            if (stuck.contains(path)) throw bad(SourceException.Kind.DENIED, path);
            if (hides && n.kids != null && !FileSink.isPart(n.name) && n.kids.values().stream().allMatch(k -> k.name.startsWith("."))) {
                throw bad(SourceException.Kind.UNSUPPORTED, path);
            }
            if (n.kids != null) for (Node k : n.kids.values()) if (!hidden.contains(FilePath.join(path, k.name))) throw bad(SourceException.Kind.EXISTS, path);
            take(path, n);
            used -= size(n);
            deleted.add(path);
        }
        pass(stop);
    }

    @Override
    public String trash(String path, Stop stop) throws IOException {
        if (!can.contains(Can.TRASH)) return FileSource.super.trash(path, stop);
        pass(stop);
        String note;
        synchronized (this) {
            Node n = find(path);
            if (n == null) throw bad(SourceException.Kind.NOT_FOUND, path);
            if (stuck.contains(path)) throw bad(SourceException.Kind.DENIED, path);
            take(path, n);
            trashed.add(path);
            note = "own-" + ++notes;
            trash.put(note, new Binned(path, n));
        }
        pass(stop);
        return tellsNotes ? note : null;
    }

    @Override
    public void restore(String note, Stop stop) throws IOException {
        if (!can.contains(Can.TRASH)) FileSource.super.restore(note, stop);
        pass(stop);
        synchronized (this) {
            Binned b = trash.get(note);
            if (b == null) throw bad(SourceException.Kind.NOT_FOUND, note);
            above(b.path);
            if (find(b.path) != null) throw bad(SourceException.Kind.EXISTS, b.path);
            trash.remove(note);
            put(b.path, b.node);
        }
        pass(stop);
    }

    @Override
    public Closeable busy() {
        busy.incrementAndGet();
        AtomicBoolean over = new AtomicBoolean();
        return () -> {
            if (!over.getAndSet(true)) busy.decrementAndGet();
        };
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        pass(stop);
        synchronized (this) {
            Node n = find(path);
            if (n == null) throw bad(SourceException.Kind.NOT_FOUND, path);
            if (undatedFolders && n.kids != null) throw bad(SourceException.Kind.UNSUPPORTED, path);
            n.modified = coarse ? modified / 2000 * 2000 : modified;
        }
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        pass(stop);
        return can.contains(Can.SPACE) ? new Space(room, Math.max(0, free()), biggest) : null;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }

    @Override
    public String follow(String link, Stop stop) throws StoppedException {
        stop.check();
        synchronized (this) {
            Node n = find(link);
            return n == null || n.link == null || find(n.link) == null ? null : n.link;
        }
    }
}
