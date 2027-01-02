package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.OneThing;

import java.io.Closeable;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/** A place in memory that only tests change. It can be big, slow, watched, broken, locked or gone. */
final class Place implements FileSource {
    private static final AtomicInteger IDS = new AtomicInteger();

    /** The key of a vault has exactly so many bytes. */
    static final int KEY = 168;

    /** What happens in the place of a call. It can still make the call. */
    interface Instead {
        Object call(Callable<Object> usual) throws Exception;
    }

    /** What a file is made of, so that a big one needs no memory. */
    interface Bytes {
        byte at(long position);
    }

    /** The same source, and only one of its methods does something else. */
    static FileSource but(FileSource s, String name, Instead what) {
        return (FileSource) Proxy.newProxyInstance(FileSource.class.getClassLoader(), new Class<?>[]{FileSource.class}, (self, method, with) -> {
            if (method.getName().equals("equals")) return self == with[0];
            Callable<Object> usual = () -> {
                try {
                    return method.invoke(s, with);
                } catch (InvocationTargetException e) {
                    throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                }
            };
            return method.getName().equals(name) ? what.call(usual) : usual.call();
        });
    }

    private static final class Node {
        final Map<String, Node> kids;
        long size, modified = 1_000_000;
        Bytes bytes = p -> 0;
        String link;

        Node(boolean folder) {
            kids = folder ? new TreeMap<>() : null;
        }
    }

    private final String id;
    private final EnumSet<Can> can = EnumSet.noneOf(Can.class);
    private final Node top = new Node(true);
    private long clock = 1_000_000;
    /**
     * With more than 0, folders get the time of a real clock in steps of so many milliseconds, and that clock is wrong by so
     * much. Otherwise each change has a time of its own.
     */
    volatile long step, wrong;
    private final Map<String, List<Runnable>> watchers = new HashMap<>();
    Spot inside;
    /** What each look at a folder takes, in milliseconds. */
    volatile long delay;
    /** Why everything fails, such as OFFLINE. */
    volatile SourceException.Kind closed;
    /** What can't be read. And what takes until it is in there no more: a folder, or a file in its first quarter. */
    final Set<String> denied = ConcurrentHashMap.newKeySet(), hangs = ConcurrentHashMap.newKeySet();
    /** Whether each item comes twice, first with a wrong size. */
    volatile boolean twice;
    /** Items after which each list rests for a millisecond, or 0. */
    volatile int restAfter;
    /** With more than 0: folders with so many folders each, down to this depth, and files everywhere. They take no memory. */
    int madeDeep, madeFolders, madeFiles;
    /** What is in those files, by their path. */
    Function<String, Bytes> made = path -> p -> 0;
    /** How often each folder was looked at, and each file opened. */
    final Map<String, Integer> looks = new ConcurrentHashMap<>(), opened = new ConcurrentHashMap<>();
    final AtomicInteger busy = new AtomicInteger(), atOnce = new AtomicInteger(), most = new AtomicInteger(), bytesRead = new AtomicInteger();
    /** How often somebody wanted something, whether he got it or not. */
    final AtomicInteger asked = new AtomicInteger();
    /** Channels that are open. */
    final AtomicInteger channels = new AtomicInteger();
    volatile boolean shut;
    volatile Space space;

    Place(String prefix, Can... what) {
        id = prefix + IDS.incrementAndGet();
        can.addAll(Arrays.asList(what));
        Sources.put(this);
    }

    // For tests.

    private Node find(String path) {
        Node at = top;
        for (String n : path.split("/")) {
            if (n.isEmpty()) continue;
            at = at.kids == null ? null : at.kids.get(n);
            if (at == null) return null;
        }
        return at;
    }

    /** As on a disk, a folder has the time when something in it changed last. */
    private void put(Node folder, String name, Node what) {
        if (what == null) folder.kids.remove(name);
        else folder.kids.put(name, what);
        folder.modified = step == 0 ? ++clock : (System.currentTimeMillis() + wrong) / step * step;
    }

    /** Somebody gives this folder a time, as those do who copy folders. */
    synchronized Place dated(String folder, long modified) {
        find(folder).modified = modified;
        return this;
    }

    synchronized Place folder(String path) {
        Node at = top;
        for (String n : path.split("/")) {
            if (n.isEmpty()) continue;
            if (!at.kids.containsKey(n)) put(at, n, new Node(true));
            at = at.kids.get(n);
        }
        return this;
    }

    Place file(String path, long size) {
        return file(path, size, 1_000_000, p -> 0);
    }

    Place file(String path, long size, long modified) {
        return file(path, size, modified, p -> 0);
    }

    Place text(String path, String text) {
        return file(path, text.getBytes(StandardCharsets.UTF_8));
    }

    Place file(String path, byte[] data) {
        return file(path, data.length, 1_000_000, p -> data[(int) p]);
    }

    Place file(String path, long size, long modified, Bytes bytes) {
        synchronized (this) {
            String in = FilePath.parent(path);
            if (find(in) == null) folder(in);
            Node n = new Node(false);
            n.size = size;
            n.modified = modified;
            n.bytes = bytes;
            put(find(in), FilePath.name(path), n);
        }
        tell(FilePath.parent(path));
        return this;
    }

    Place link(String path, String to) {
        file(path, 9);
        synchronized (this) {
            find(path).link = to;
        }
        return this;
    }

    Place remove(String path) {
        synchronized (this) {
            put(find(FilePath.parent(path)), FilePath.name(path), null);
        }
        tell(FilePath.parent(path));
        return this;
    }

    Place move(String from, String to) {
        synchronized (this) {
            Node n = find(from);
            put(find(FilePath.parent(from)), FilePath.name(from), null);
            put(find(FilePath.parent(to)), FilePath.name(to), n);
        }
        tell(FilePath.parent(from));
        tell(FilePath.parent(to));
        return this;
    }

    /** Runs the watchers of this folder. */
    void tell(String folder) {
        List<Runnable> now;
        synchronized (this) {
            now = new ArrayList<>(watchers.getOrDefault(folder, new ArrayList<>()));
        }
        for (Runnable r : now) r.run();
    }

    synchronized Set<String> watched() {
        return new HashSet<>(watchers.keySet());
    }

    int looks() {
        return looks.values().stream().mapToInt(i -> i).sum();
    }

    /** Bytes and files in there, links and all, but without what can't be read or isn't finished. */
    synchronized long[] sum(String folder) {
        long[] sum = {0, 0};
        Node n = find(folder);
        if (n != null && n.kids != null) sum(folder, n, sum);
        return sum;
    }

    private void sum(String path, Node n, long[] sum) {
        if (denied.contains(path)) return;
        n.kids.forEach((name, k) -> {
            if (FileSink.isPart(name)) return;
            if (k.kids != null) {
                sum(FilePath.join(path, name), k, sum);
                return;
            }
            sum[0] += k.link != null ? 0 : k.size;
            sum[1]++;
        });
    }

    /** All folders in there, itself included. */
    synchronized List<String> folders(String folder) {
        List<String> all = new ArrayList<>();
        all.add(folder);
        for (int i = 0; i < all.size(); i++) {
            String at = all.get(i);
            find(at).kids.forEach((name, k) -> {
                if (k.kids != null) all.add(FilePath.join(at, name));
            });
        }
        return all;
    }

    /** A name as a vault gives it to a piece of its own: sixteen bytes in letters of five bits each. */
    static String piece(byte[] sixteen) {
        StringBuilder s = new StringBuilder();
        BigInteger bits = new BigInteger(1, sixteen).shiftLeft(2);
        for (int i = 25; i >= 0; i--) s.append("abcdefghijklmnopqrstuvwxyz234567".charAt(bits.shiftRight(5 * i).intValue() & 31));
        return s.toString();
    }

    static String piece(int number) {
        byte[] b = new byte[16];
        new Random(number).nextBytes(b);
        return piece(b);
    }

    /** Folders that are one thing. Nobody may see what is in them. */
    synchronized List<String> vaults() {
        List<String> all = new ArrayList<>();
        for (String f : folders("/")) find(f).kids.forEach((name, k) -> {
            if (OneThing.marks(item(FilePath.join(f, name), k)) && !all.contains(f)) all.add(f);
        });
        return all;
    }

    /** Puts the key of a vault into this folder, or takes it away. */
    Place key(String folder, String name) {
        boolean there;
        synchronized (this) {
            there = find(FilePath.join(folder, name)) != null;
        }
        return there ? remove(FilePath.join(folder, name)) : file(FilePath.join(folder, name), KEY);
    }

    /** Everything in there that can be read, itself left out. */
    synchronized List<FileItem> items(String folder) {
        List<FileItem> all = new ArrayList<>();
        if (find(folder) == null) return all;
        List<String> shut = vaults();
        shut.addAll(denied);
        for (String f : folders(folder)) {
            boolean hidden = false;
            for (String d : shut) hidden |= FilePath.isIn(d, f);
            if (!hidden) find(f).kids.forEach((name, k) -> all.add(item(FilePath.join(f, name), k)));
        }
        return all;
    }

    /** The same in words, in the order of the paths. */
    Set<String> all(String folder) {
        Set<String> all = new TreeSet<>();
        for (FileItem i : items(folder)) all.add(i.toString());
        return all;
    }

    /** What is in a file, or "" if it isn't there. */
    synchronized String read(String path) {
        Node n = find(path);
        byte[] b = new byte[n == null ? 0 : (int) n.size];
        for (int i = 0; i < b.length; i++) b[i] = n.bytes.at(i);
        return new String(b, StandardCharsets.UTF_8);
    }

    Spot spot(String path) {
        return new Spot(this, path);
    }

    /** Folders in folders, each with some files. Returns how many files that makes. */
    int fill(String folder, int deep, int folders, int files, long size) {
        folder(folder);
        int all = files;
        synchronized (this) {
            Node n = find(folder);
            for (int i = 0; i < files; i++) {
                Node f = new Node(false);
                f.size = size;
                n.kids.put("file " + i + ".dat", f);
            }
        }
        if (deep > 0) for (int i = 0; i < folders; i++) all += fill(FilePath.join(folder, "folder " + i), deep - 1, folders, files, size);
        return all;
    }

    // The source itself.

    private void pass(String path, Stop stop) throws IOException {
        asked.incrementAndGet();
        stop.check();
        if (closed != null) throw new SourceException(closed, closed + " at " + path);
    }

    /** Waits, but not longer than until the stop. */
    private static void rest(long ms, Stop stop) throws IOException {
        Object bell = new Object();
        Runnable ring = () -> {
            synchronized (bell) {
                bell.notifyAll();
            }
        };
        long end = System.nanoTime() + ms * 1_000_000;
        stop.onStop(ring);
        try {
            synchronized (bell) {
                for (long left; !stop.stopped() && (left = end - System.nanoTime()) > 0; ) bell.wait(left / 1_000_000, (int) (left % 1_000_000));
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        } finally {
            stop.forget(ring);
        }
        stop.check();
    }

    private static FileItem item(String path, Node n) {
        return new FileItem(path, n.kids != null, n.link != null, n.kids != null ? -1 : n.size, n.modified);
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
    public FileItem stat(String path, Stop stop) throws IOException {
        pass(path, stop);
        Node n = at(path);
        return n == null ? null : item(path, n);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        most.accumulateAndGet(atOnce.incrementAndGet(), Math::max);
        try {
            looks.merge(folder, 1, Integer::sum);
            if (shut) throw new AssertionError(id + " is closed");
            pass(folder, stop);
            if (delay > 0) rest(delay, stop);
            while (hangs.contains(folder)) rest(5, stop);
            pass(folder, stop);
            if (madeDeep > 0) {
                make(folder, out);
                return;
            }
            List<FileItem> all = new ArrayList<>();
            synchronized (this) {
                Node n = find(folder);
                if (n == null) throw new SourceException(SourceException.Kind.NOT_FOUND, folder + " isn't there");
                if (n.kids == null) throw new SourceException(SourceException.Kind.UNSUPPORTED, folder + " is a file");
                if (denied.contains(folder)) throw new SourceException(SourceException.Kind.DENIED, folder + " can't be read");
                n.kids.forEach((name, k) -> all.add(item(FilePath.join(folder, name), k)));
            }
            if (twice) for (FileItem i : all) out.accept(i.folder ? i : FileItem.file(i.path, 1, 1));
            int n = 0;
            for (FileItem i : all) {
                out.accept(i);
                if (restAfter > 0 && ++n % restAfter == 0) rest(1, stop);
            }
        } finally {
            atOnce.decrementAndGet();
        }
    }

    private void make(String folder, Consumer<FileItem> out) {
        int deep = folder.equals("/") ? 0 : folder.length() - folder.replace("/", "").length();
        if (deep < madeDeep) for (int i = 0; i < madeFolders; i++) out.accept(FileItem.folder(FilePath.join(folder, "folder " + i), 1_000_000));
        for (int i = 0; i < madeFiles; i++) out.accept(FileItem.file(FilePath.join(folder, "file " + i + ".dat"), 100 + i, 1_000_000));
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        pass(path, stop);
        Node n = at(path);
        for (int i = 0; i < 40 && n != null && n.link != null; i++) n = at(n.link);
        if (n == null) throw new SourceException(SourceException.Kind.NOT_FOUND, path + " isn't there");
        if (denied.contains(path) || n.kids != null || n.link != null) throw new SourceException(SourceException.Kind.DENIED, path + " can't be read");
        if (madeDeep == 0) opened.merge(path, 1, Integer::sum);
        channels.incrementAndGet();
        return new Channel(path, n, stop);
    }

    private Node at(String path) {
        if (madeDeep == 0) {
            synchronized (this) {
                return find(path);
            }
        }
        Node n = new Node(false);
        n.size = 100 + Integer.parseInt(path.substring(path.lastIndexOf(' ') + 1, path.length() - 4));
        n.bytes = made.apply(path);
        return n;
    }

    private final class Channel implements SeekableByteChannel {
        private final String path;
        private final Node node;
        private final Stop stop;
        private long at;
        private boolean open = true;

        Channel(String path, Node node, Stop stop) {
            this.path = path;
            this.node = node;
            this.stop = stop;
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            while (at > 0 && at < node.size / 4 && hangs.contains(path)) rest(5, stop);
            pass(path, stop);
            if (at >= node.size) return -1;
            // Never all that was asked for, as it is with a network.
            int n = (int) Math.min(Math.min(to.remaining(), 100_000), node.size - at);
            for (int i = 0; i < n; i++) to.put(node.bytes.at(at + i));
            at += n;
            bytesRead.addAndGet(n);
            return n;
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
            return node.size;
        }

        @Override
        public int write(ByteBuffer from) {
            throw new UnsupportedOperationException();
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
        public void close() {
            if (open) channels.decrementAndGet();
            open = false;
        }
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        pass(path, stop);
        return space;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        if (!can.contains(Can.WATCH)) return null;
        synchronized (this) {
            watchers.computeIfAbsent(folder, k -> new ArrayList<>()).add(changed);
        }
        return () -> {
            synchronized (this) {
                List<Runnable> all = watchers.get(folder);
                if (all != null && all.remove(changed) && all.isEmpty()) watchers.remove(folder);
            }
        };
    }

    @Override
    public String follow(String link, Stop stop) {
        synchronized (this) {
            Node n = find(link);
            return n == null ? null : n.link;
        }
    }

    @Override
    public Spot inside() {
        return inside;
    }

    @Override
    public Closeable busy() {
        busy.incrementAndGet();
        return busy::decrementAndGet;
    }

    @Override
    public void close() {
        shut = true;
    }

    private static UnsupportedOperationException never() {
        return new UnsupportedOperationException("nothing in this package changes files itself");
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) {
        throw never();
    }

    @Override
    public void makeFolder(String path, Stop stop) {
        throw never();
    }

    @Override
    public void move(String from, String to, Stop stop) {
        throw never();
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        throw never();
    }

    @Override
    public void delete(String path, Stop stop) {
        throw never();
    }

    @Override
    public void setTime(String path, long modified, Stop stop) {
        throw never();
    }
}
