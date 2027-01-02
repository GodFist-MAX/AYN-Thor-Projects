package dev.thorfiles.scan;

import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * What is known of the folders of one source, and the threads that find it out while somebody looks.
 *
 * <p>Nobody outside ever waits for it. What comes from there goes into a queue, and a thread of the tree, its keeper,
 * takes it out. The keeper reads no folders. It decides which ones have to be read, watches them, and tells the news.
 * Up to three others read. What is left to count follows from the numbers in the tree itself, so a count goes on where it
 * was when somebody comes back, and two panes never count the same folder twice.
 */
final class SizeTree {
    /** Stands for the keeper once the tree has ended. */
    private static final Thread OVER = new Thread("over");
    private static final Closeable NOTHING = () -> { };
    private static final int ASKED = 32;

    /** A folder that somebody looks at, at least one. */
    static final class Root {
        final String path;
        SizeNode node;
        int views;
        /** Nothing is at this path now, and the node is an empty one. */
        boolean lost;
        /** The folders in it that aren't complete. They take turns, so that each one has a number soon. */
        final Set<SizeNode> turns = new LinkedHashSet<>();
        final Set<SizeNode> news = new LinkedHashSet<>();

        Root(String path) {
            this.path = path;
        }
    }

    private final class View implements Closeable {
        final List<String> paths;
        final Consumer<Collection<String>> changed;
        final List<Root> roots = new ArrayList<>();
        volatile boolean closed;

        View(List<String> paths, Consumer<Collection<String>> changed) {
            this.paths = paths;
            this.changed = changed;
        }

        @Override
        public void close() {
            closed = true;
            send(() -> leave(this));
        }
    }

    /** One look into a folder, and for one that is kept as a whole, into all that are in it. */
    private final class Reading {
        final SizeNode node;
        final String path;
        final boolean whole, again, pass;
        final StopSwitch stop = new StopSwitch();
        final long began = now();
        final List<String> folders = new ArrayList<>();
        private long bytes, told = began;
        private int files, items;

        Reading(SizeNode node, boolean again, boolean pass) {
            this.node = node;
            this.again = again;
            this.pass = pass;
            path = node.path();
            whole = node.depth() >= deepest && !isOpen(node);
        }

        void run(FileSource s) throws IOException {
            look(s, path);
            while (whole && !folders.isEmpty()) {
                try {
                    look(s, folders.remove(folders.size() - 1));
                } catch (IOException e) {
                    if (stop.stopped() || Walker.isGone(e)) throw e;
                }
            }
        }

        private void look(FileSource s, String folder) throws IOException {
            // Some sources list an item twice, and then the last one counts.
            Map<String, Long> seen = new HashMap<>();
            s.list(folder, i -> {
                if (FileSink.isPart(i.name)) return;
                long size = i.folder ? -1 : i.link ? 0 : Math.max(0, i.size);
                Long before = seen.put(i.name, size);
                if (i.folder) {
                    if (before == null) folders.add(whole ? i.path : i.name);
                    return;
                }
                bytes += size - (before == null ? 0 : Math.max(0, before));
                if (before == null) files++;
                if ((++items & 255) == 0 && now() - told >= all.pace.tell) tellPart();
            }, stop);
            stop.check();
        }

        /** A folder can have a hundred thousand files. Its number grows while they come. */
        private void tellPart() {
            told = now();
            synchronized (lock) {
                if (!node.read && isIn(node)) own(node, Math.max(bytes, node.ownBytes), Math.max(files, node.ownFiles), 0, 0);
            }
        }
    }

    private final FolderSizes all;
    private final boolean far;
    private final int most;
    private volatile FileSource given;
    /** Which of the trees were used last. */
    volatile long used;

    private final ConcurrentLinkedQueue<Runnable> inbox = new ConcurrentLinkedQueue<>();
    private final AtomicReference<Thread> keeper = new AtomicReference<>();
    private volatile boolean ended;
    private final SizeNode top = new SizeNode(null, "");
    /** The folders whose rows were drawn last and aren't complete. They are counted first, because the user sees them. */
    private final AtomicReferenceArray<SizeNode> asked = new AtomicReferenceArray<>(ASKED);
    private final AtomicInteger asks = new AtomicInteger();

    // Only under the lock. Views and roots change only on the keeper's thread, so that one may look at them without it.
    private final Object lock = new Object();
    private final List<View> views = new ArrayList<>();
    private final Map<String, Root> roots = new LinkedHashMap<>();
    private final Set<Reading> readings = new HashSet<>();
    /** Folders that have changed, with the time at which they are to be read, and those whose time has come. */
    private final Map<SizeNode, Long> due = new LinkedHashMap<>();
    private final Set<SizeNode> soon = new LinkedHashSet<>();
    /** The folders of which nothing was heard for a long time, while they are all read again. */
    private ArrayDeque<SizeNode> pass;
    private boolean passing;
    private long nextPass, age;
    private int workers, rereads, rootTurn, askTurn, count, foldAt, deepest = Integer.MAX_VALUE;
    private long retryAt, pause = 1000;
    private volatile FileSource held;
    /** There are other folders than before, so others may have to be watched. */
    private boolean shape;
    private boolean news;
    private long watchedAt, toldAt, lonely = now();
    /** Until when the keeper sleeps. In the past while it is awake, because then it looks at everything before it sleeps. */
    private long wake;

    // Only on the keeper's thread.
    private final Map<SizeNode, Closeable> watched = new HashMap<>();
    private final List<SizeNode> moved = new ArrayList<>();
    private Closeable busy;

    SizeTree(FolderSizes all, FileSource source) {
        this.all = all;
        given = source;
        far = source.can().contains(Can.FAR);
        most = far ? Walker.FAR : Walker.HERE;
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    FileSource source() {
        return given;
    }

    // From outside, on any thread, also the main one.

    /** Null if the tree has ended. */
    Closeable look(FileSource source, List<String> paths, Consumer<Collection<String>> changed) {
        View v = new View(paths, changed);
        given = source;
        return send(() -> enter(v)) ? v : null;
    }

    Sizes.Size get(String folder) {
        SizeNode n = find(folder);
        if (n == null) return null;
        // First this one: once it is 0, the sums are complete.
        boolean counting = n.unread > 0;
        long bytes = n.bytes;
        int files = n.files;
        if (counting) asked.set(asks.getAndIncrement() & ASKED - 1, n);
        return bytes == 0 && files == 0 && (!n.read || n.closed) ? null : new Sizes.Size(bytes, files, counting);
    }

    void changed(String folder) {
        send(() -> {
            SizeNode n = near(folder);
            if (n != null) changed(n);
        });
    }

    void moved(String from, String to) {
        // A queue that moves ten thousand files one by one says so ten thousand times. Only folders matter here.
        if (!inbox.isEmpty() || find(from) != null) send(() -> move(from, to));
    }

    void gone(String path) {
        if (!inbox.isEmpty() || find(path) != null) {
            send(() -> {
                SizeNode n = find(path);
                if (n != null) cut(n, true);
            });
        }
    }

    /** Something is different for all trees. */
    void wake() {
        if (keeper.get() != null) ring();
    }

    void end() {
        ended = true;
        if (!endIfUnused()) ring();
    }

    boolean endIfUnused() {
        if (!keeper.compareAndSet(null, OVER)) return false;
        ended = true;
        all.grown(this, -count);
        return true;
    }

    private boolean send(Runnable r) {
        inbox.add(r);
        return ring();
    }

    private boolean ring() {
        while (true) {
            Thread t = keeper.get();
            if (t == OVER) return false;
            if (t != null) {
                LockSupport.unpark(t);
                return true;
            }
            Thread mine = Walker.quiet("thorfiles-sizes", this::keep);
            if (keeper.compareAndSet(null, mine)) {
                mine.start();
                return true;
            }
        }
    }

    // The keeper.

    private void keep() {
        boolean over;
        do {
            while (round()) {
                long rest = rest();
                if (rest == Long.MAX_VALUE) LockSupport.park(this);
                else if (rest > 0) LockSupport.parkNanos(this, rest * 1_000_000);
            }
            over = ended;
            pack(over);
            keeper.set(over ? OVER : null);
            // Nobody tells what changes on a server, so its numbers are only good for the one who wanted them.
            if (far && !over && inbox.isEmpty() && endIfUnused()) all.forget(this);
            // Something can have come in just before that, and nobody else would take it out.
        } while (!over && (ended || !inbox.isEmpty()) && keeper.compareAndSet(null, Thread.currentThread()));
    }

    /** Gives back everything. The numbers stay. */
    private void pack(boolean over) {
        for (Closeable c : watched.values()) shut(c);
        watched.clear();
        if (busy != null) shut(busy);
        busy = null;
        if (held != null) Sources.release(held);
        synchronized (lock) {
            held = null;
            shape = true;
            if (over) all.grown(this, -count);
        }
    }

    /** Does what is to be done now. Returns false if nobody needs the tree any more. */
    private boolean round() {
        long now = now();
        synchronized (lock) {
            wake = 0;
            for (Runnable r; (r = inbox.poll()) != null; ) r.run();
            if (ended) for (Reading r : readings) r.stop.stop();
            if (readings.isEmpty() && (ended || roots.isEmpty() && now - lonely >= all.pace.linger)) return false;
            if (ended) return true;
        }
        // Android knows a folder by more than its path, so the old watches have to end before new ones begin.
        for (SizeNode n : moved) {
            Closeable c = watched.remove(n);
            if (c != null) shut(c);
        }
        moved.clear();
        if (roots.isEmpty()) return true;
        if (held == null && now >= retryAt && !all.resting()) hold();
        if (held != null) watch(now);
        List<SizeNode> ready = new ArrayList<>();
        synchronized (lock) {
            due.keySet().removeIf(n -> !isIn(n) || n.waits());
            if (works()) due.forEach((n, at) -> {
                if (at <= now && !n.busy && isWanted(n)) ready.add(n);
            });
            due.keySet().removeAll(ready);
        }
        for (SizeNode n : ready) watchAgain(n);
        synchronized (lock) {
            soon.addAll(ready);
            boolean counts = works() && counts();
            if (counts && busy == null) {
                busy = held.busy();
            } else if (!counts && busy != null) {
                shut(busy);
                busy = null;
            }
            if (passes() && now >= nextPass) beginPass(now);
            hire(0);
        }
        tell(now);
        return true;
    }

    /** For how long there is nothing to do. */
    private long rest() {
        synchronized (lock) {
            long now = now();
            wake = Long.MAX_VALUE;
            if (ended) {
                // The last reading can be over since the round began.
                if (readings.isEmpty()) wake = now;
            } else if (roots.isEmpty()) {
                if (readings.isEmpty()) wake = lonely + all.pace.linger;
            } else {
                if (news) wake = toldAt + all.pace.tell;
                if (shape && held != null) wake = Math.min(wake, watchedAt + all.pace.rewatch);
                if (passes()) wake = Math.min(wake, nextPass);
                if (works()) due.forEach((n, at) -> {
                    if (!n.busy && isWanted(n)) wake = Math.min(wake, at);
                });
                if (now < retryAt) wake = Math.min(wake, retryAt);
                else if (held == null && !all.resting() || (works() && counts()) != (busy != null)) wake = now;
            }
            return wake == Long.MAX_VALUE ? wake : Math.max(0, wake - now);
        }
    }

    /** There is something to do for the keeper then. Everything that it looks at before it sleeps has to come with this. */
    private void need(long at) {
        if (at >= wake) return;
        wake = at;
        ring();
    }

    private void hold() {
        try {
            held = Sources.hold(given);
        } catch (IOException e) {
            synchronized (lock) {
                later();
            }
        }
    }

    private static void shut(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // It only ends something, and that is over with the source as well.
        }
    }

    private void tell(long now) {
        Map<View, Set<String>> out = new LinkedHashMap<>();
        synchronized (lock) {
            if (!news || now < toldAt + all.pace.tell) return;
            news = false;
            toldAt = now;
            for (Root r : roots.values()) {
                if (r.news.isEmpty()) continue;
                Set<String> paths = new HashSet<>();
                for (SizeNode n : r.news) paths.add(n == r.node ? r.path : FilePath.join(r.path, n.name));
                r.news.clear();
                for (View v : views) if (v.roots.contains(r)) out.computeIfAbsent(v, x -> new HashSet<>()).addAll(paths);
            }
        }
        out.forEach((v, paths) -> {
            if (!v.closed && !ended) v.changed.accept(Collections.unmodifiableSet(paths));
        });
    }

    // Who looks.

    private void enter(View v) {
        if (v.closed) return;
        views.add(v);
        for (String p : v.paths) {
            Root r = roots.get(p);
            if (r == null) {
                r = new Root(p);
                r.node = open(p);
                roots.put(p, r);
            }
            r.views++;
            v.roots.add(r);
            attach(r, r.node);
        }
        for (Reading r : readings) if (r.whole && isOpen(r.node)) r.stop.stop();
        long now = now();
        retryAt = 0;
        pause = 1000;
        // The first numbers come quickly, and then there is time for more at once.
        toldAt = Math.min(toldAt, now - all.pace.tell + Math.min(60, all.pace.tell));
        pass = null;
        nextPass = now + all.pace.tell;
        shape = true;
        watchedAt = 0;
    }

    private void leave(View v) {
        if (!views.remove(v)) return;
        for (Root r : v.roots) {
            if (--r.views > 0) continue;
            roots.remove(r.path);
            r.node.root = null;
        }
        for (Reading r : readings) if (!isWanted(r.node)) r.stop.stop();
        lonely = now();
        shape = true;
    }

    private void attach(Root r, SizeNode n) {
        r.node = n;
        r.lost = false;
        n.root = r;
        r.turns.clear();
        r.news.add(n);
        for (SizeNode k : n.kids) {
            if (k.waiting > 0) r.turns.add(k);
            r.news.add(k);
        }
        fresh();
    }

    /** After folders have come or gone: whoever looks at a path looks at what is there now. */
    private void attach() {
        shape = true;
        need(watchedAt + all.pace.rewatch);
        for (Root r : roots.values()) {
            if (isIn(r.node)) continue;
            SizeNode n = find(r.path);
            if (n == null && r.lost) continue;
            r.node.root = null;
            if (n == null) {
                n = new SizeNode(null, "");
                n.read = true;
                n.unread = n.waiting = 0;
            }
            attach(r, n);
            r.lost = n.parent == null && n != top;
        }
    }

    private void fresh() {
        news = true;
        need(toldAt + all.pace.tell);
    }

    private boolean isWanted(SizeNode n) {
        for (SizeNode at = n; at != null; at = at.parent) if (at.root != null) return true;
        return false;
    }

    /** Whether somebody looks at it or at something below. */
    private boolean isOpen(SizeNode n) {
        for (Root r : roots.values()) if (r.node.isIn(n)) return true;
        return false;
    }

    // The tree.

    private boolean isIn(SizeNode n) {
        while (n.parent != null) n = n.parent;
        return n == top;
    }

    /** Without the lock. In the middle of a change it can miss a folder that is being moved. */
    private SizeNode find(String path) {
        SizeNode n = top;
        for (int from = 1, to; n != null && from < path.length(); from = to + 1) {
            to = path.indexOf('/', from);
            if (to < 0) to = path.length();
            n = n.kid(path, from, to);
        }
        return n;
    }

    /** The folder itself, or the one that has to be read to hear of it. Null if that will happen anyway. */
    private SizeNode near(String path) {
        SizeNode n = top;
        for (int from = 1, to; from < path.length(); from = to + 1) {
            to = path.indexOf('/', from);
            if (to < 0) to = path.length();
            SizeNode k = n.kid(path, from, to);
            if (k == null) return n.read || n.busy ? n : null;
            n = k;
        }
        return n;
    }

    /** Finds the folder, or makes it with all that are on the way there. Those are read once somebody looks at them. */
    private SizeNode open(String path) {
        SizeNode n = top;
        unfold(n);
        for (String name : path.split("/")) {
            if (name.isEmpty()) continue;
            SizeNode k = n.kid(name);
            if (k == null) {
                k = new SizeNode(null, name);
                put(n, k);
                count++;
                all.grown(this, 1);
            }
            n = k;
            unfold(n);
        }
        return n;
    }

    /** Adds to the folder and to all that it lies in. */
    private void add(SizeNode n, long bytes, int files, int unread, int waiting) {
        boolean tells = bytes != 0 || files != 0 || unread != 0;
        for (SizeNode at = n; at != null; at = at.parent) {
            boolean turn = at.waiting == 0 && waiting > 0;
            at.waiting += waiting;
            at.bytes += bytes;
            at.files += files;
            at.unread += unread;
            Root in = at.parent == null ? null : at.parent.root;
            if (in != null) {
                if (turn) in.turns.add(at);
                if (tells) in.news.add(at);
            }
            if (tells && at.root != null) at.root.news.add(at);
            if (tells && (in != null || at.root != null)) fresh();
        }
    }

    /** What lies right in the folder, and how the numbers of the folders in it have changed. */
    private void own(SizeNode n, long bytes, int files, int unread, int waiting) {
        long b = bytes - n.ownBytes;
        int f = files - n.ownFiles;
        n.ownBytes = bytes;
        n.ownFiles = files;
        add(n, b, f, unread, waiting);
    }

    private void put(SizeNode folder, SizeNode n) {
        SizeNode[] old = folder.kids, now = new SizeNode[old.length + 1];
        int i = 0;
        while (i < old.length && old[i].name.compareTo(n.name) < 0) i++;
        System.arraycopy(old, 0, now, 0, i);
        now[i] = n;
        System.arraycopy(old, i, now, i + 1, old.length - i);
        n.parent = folder;
        folder.kids = now;
        if (folder.root != null) {
            folder.root.news.add(n);
            if (n.waiting > 0) folder.root.turns.add(n);
        }
        add(folder, n.bytes, n.files, n.unread, n.waiting);
        attach();
    }

    private void cut(SizeNode n, boolean forGood) {
        SizeNode folder = n.parent;
        if (folder == null) return;
        SizeNode[] old = folder.kids, now = new SizeNode[old.length - 1];
        for (int i = 0, j = 0; i < old.length; i++) if (old[i] != n) now[j++] = old[i];
        folder.kids = now;
        lose(folder, n);
        add(folder, -n.bytes, -n.files, -n.unread, -n.waiting);
        if (forGood) grow(-size(n));
        attach();
    }

    private static void lose(SizeNode folder, SizeNode n) {
        n.parent = null;
        if (folder.root == null) return;
        folder.root.turns.remove(n);
        folder.root.news.remove(n);
    }

    private static int size(SizeNode n) {
        int[] many = {0};
        each(n, x -> many[0]++);
        return many[0];
    }

    private static void each(SizeNode n, Consumer<SizeNode> out) {
        ArrayDeque<SizeNode> left = new ArrayDeque<>();
        left.push(n);
        while (!left.isEmpty()) {
            SizeNode at = left.pop();
            out.accept(at);
            for (SizeNode k : at.kids) left.push(k);
        }
    }

    private void move(String from, String to) {
        SizeNode n = find(from), into = find(FilePath.parent(to));
        if (n == null || n == top) return;
        boolean stays = into != null && !into.whole && !into.isIn(n);
        each(n, k -> {
            if (watched.containsKey(k)) moved.add(k);
        });
        // What they still find under the old path isn't all.
        for (Reading r : readings) if (r.node.isIn(n)) r.stop.stop();
        cut(n, !stays);
        if (!stays) return;
        SizeNode there = into.kid(FilePath.name(to));
        if (there != null) cut(there, true);
        n.name = FilePath.name(to);
        put(into, n);
    }

    // What to read.

    /** Something right in the folder is different. It is read again, but not all the time. */
    private void changed(SizeNode n) {
        if (n.waits() || due.containsKey(n)) return;
        long at = Math.max(now() + all.pace.settle, n.time + 10L * n.took);
        due.put(n, at);
        need(at);
    }

    private boolean works() {
        return held != null && !ended && !all.resting() && now() >= retryAt;
    }

    /** Whether it is the time for looking at old folders again. */
    private boolean passes() {
        return !far && pass == null && works() && !counts();
    }

    private boolean counts() {
        for (Root r : roots.values()) if (r.node.unread > 0) return true;
        return false;
    }

    /** Starts threads if there is work for more than those that are there. So many of them look for work themselves. */
    private void hire(int looking) {
        if (!works()) return;
        long work = soon.size() + (pass != null && !passing ? 1 : 0) - looking;
        for (Root r : roots.values()) work += r.node.waiting;
        while (workers < most && work-- > 0) {
            workers++;
            Walker.quiet("thorfiles-sizes-" + workers, this::work).start();
        }
    }

    private void work() {
        while (true) {
            Reading r;
            FileSource s;
            synchronized (lock) {
                r = take();
                s = held;
                if (r == null) {
                    workers--;
                    return;
                }
            }
            IOException bad = null;
            try {
                r.run(s);
            } catch (IOException e) {
                bad = e;
            } catch (RuntimeException e) {
                bad = new IOException(e.toString(), e); // One folder that confuses its source isn't the end of the app.
            }
            String[] names = r.folders.toArray(new String[0]);
            Arrays.sort(names);
            synchronized (lock) {
                finish(r, names, bad);
                hire(1);
            }
        }
    }

    private Reading take() {
        if (!works()) return null;
        SizeNode n = null;
        boolean again = false, old = false;
        // A folder that changes all the time doesn't keep the others from getting their first number.
        if (rereads < most - 1 || !counts()) {
            for (Iterator<SizeNode> i = soon.iterator(); n == null && i.hasNext(); i.remove()) {
                SizeNode s = i.next();
                if (isIn(s) && !s.waits() && !s.busy) n = s;
            }
            again = n != null;
        }
        if (n == null) n = asked();
        if (n == null) n = inTurn();
        if (n == null) old = (n = old()) != null;
        if (n == null) return null;
        if (!n.read) add(n, 0, 0, 0, -1);
        n.busy = true;
        if (again) rereads++;
        if (old) passing = true;
        Reading r = new Reading(n, again, old);
        readings.add(r);
        return r;
    }

    /** From the folders that the user sees, one after the other. */
    private SizeNode asked() {
        for (int i = 0; i < ASKED; i++) {
            SizeNode n = asked.get(askTurn++ & ASKED - 1);
            if (n != null && n.waiting > 0 && n.parent != null && n.parent.root != null && isIn(n)) return down(n);
        }
        return null;
    }

    private SizeNode inTurn() {
        List<Root> all = new ArrayList<>(roots.values());
        for (int i = 0; i < all.size(); i++) {
            Root r = all.get(Math.floorMod(rootTurn++, all.size()));
            if (r.node.waiting == 0) continue;
            if (r.node.waits()) return r.node;
            for (Iterator<SizeNode> t = r.turns.iterator(); t.hasNext(); ) {
                SizeNode k = t.next();
                t.remove();
                if (k.waiting == 0) continue;
                if (k.waiting > 1) r.turns.add(k);
                return down(k);
            }
        }
        return null;
    }

    /** A folder in there that waits. It stays with one until that is done, because files of one folder belong together. */
    private static SizeNode down(SizeNode n) {
        while (!n.waits()) {
            SizeNode[] kids = n.kids;
            if (n.at >= kids.length) n.at = 0;
            for (int i = 0; kids[n.at].waiting == 0; i++) {
                if (i == kids.length) throw new IllegalStateException("nothing waits in " + n);
                n.at = (n.at + 1) % kids.length;
            }
            n = kids[n.at];
        }
        return n;
    }

    // Looking again.

    /**
     * Nobody tells of everything that changes: not every source can, only so many folders are watched, and a file that
     * grows is only heard of when it is closed. So from time to time all of them are read again, by one thread. The
     * longer that takes, the more rarely it happens.
     */
    private void beginPass(long now) {
        long[] cost = {0}, oldest = {now};
        for (Root r : roots.values()) each(r.node, n -> cost[0] += n.took);
        age = Math.max(all.pace.again, Math.min(all.pace.atMost, 20 * cost[0]));
        ArrayDeque<SizeNode> old = new ArrayDeque<>();
        for (Root r : roots.values()) {
            each(r.node, n -> {
                if (!n.read) return;
                if (n.time <= now - age) old.add(n);
                else oldest[0] = Math.min(oldest[0], n.time);
            });
        }
        if (old.isEmpty()) nextPass = oldest[0] + age;
        else pass = old;
    }

    private SizeNode old() {
        if (pass == null || passing) return null;
        for (SizeNode n; (n = pass.poll()) != null; ) {
            if (n.read && !n.busy && n.time <= now() - age && isIn(n) && isWanted(n)) return n;
        }
        pass = null;
        nextPass = now() + age;
        need(nextPass);
        return null;
    }

    // What was read.

    private void finish(Reading r, String[] names, IOException bad) {
        SizeNode n = r.node;
        readings.remove(r);
        n.busy = false;
        if (r.again) rereads--;
        if (r.pass) passing = false;
        if (readings.isEmpty() && (ended || roots.isEmpty()) || due.containsKey(n)) need(0);
        if (!isIn(n)) return;
        boolean gone = bad != null && (Walker.isGone(bad) || bad instanceof StoppedException);
        if (gone && !r.stop.stopped()) later();
        if (gone || r.stop.stopped() || r.whole && isOpen(n)) {
            if (!n.read) add(n, 0, 0, 0, 1);
            else if (r.again) changed(n);
            return;
        }
        pause = 1000;
        n.time = now();
        n.took = (int) (n.time - r.began);
        if (bad != null) lock(n, bad);
        else merge(n, r, names);
    }

    private void later() {
        long now = now();
        if (now < retryAt) return; // Another thread has run into it at the same time.
        retryAt = now + pause;
        pause = Math.min(2 * pause, 60_000);
        need(0);
    }

    /** It can't be read, so nothing is known of it. */
    private void lock(SizeNode n, IOException why) {
        int less = size(n) - 1;
        for (SizeNode k : n.kids) lose(n, k);
        n.kids = SizeNode.NONE;
        n.read = n.closed = true;
        n.ownBytes = 0;
        n.ownFiles = 0;
        add(n, -n.bytes, -n.files, -n.unread, -n.waiting);
        if (less > 0) {
            grow(-less);
            attach();
        }
        if (n.parent != null && n.parent.read && SourceException.kind(why) == SourceException.Kind.NOT_FOUND) changed(n.parent);
    }

    /** Folders that are still there keep what is known of them. */
    private void merge(SizeNode n, Reading r, String[] names) {
        SizeNode[] old = n.kids, now = r.whole || names.length == 0 ? SizeNode.NONE : new SizeNode[names.length];
        long bytes = 0;
        int files = 0, unread = n.read ? 0 : -1, waiting = 0, more = 0, i = 0;
        for (int j = 0; j <= now.length; j++) {
            int c = -1;
            while (i < old.length && (j == now.length || (c = old[i].name.compareTo(names[j])) < 0)) {
                SizeNode gone = old[i++];
                lose(n, gone);
                bytes -= gone.bytes;
                files -= gone.files;
                unread -= gone.unread;
                waiting -= gone.waiting;
                more -= size(gone);
            }
            if (j == now.length) break;
            if (i < old.length && c == 0) {
                now[j] = old[i++];
                continue;
            }
            SizeNode k = now[j] = new SizeNode(n, names[j]);
            if (n.root != null) n.root.turns.add(k);
            unread++;
            waiting++;
            more++;
        }
        boolean same = Arrays.equals(old, now);
        if (!same) n.kids = now;
        n.read = true;
        n.closed = false;
        n.whole = r.whole;
        bytes += r.bytes - n.ownBytes;
        files += r.files - n.ownFiles;
        n.ownBytes = r.bytes;
        n.ownFiles = r.files;
        add(n, bytes, files, unread, waiting);
        if (same) return;
        // What is in a folder that shows is watched at once, so that little has to be read twice.
        if (n.root != null) watchedAt = 0;
        attach();
        grow(more);
    }

    // Not more than there is room for.

    private void grow(int by) {
        count += by;
        if (by != 0 && all.grown(this, by) && count > foldAt) fold();
    }

    /** From some depth on, only sums are kept, so that half of the folders are enough. What somebody looks at stays. */
    private void fold() {
        int[] many = new int[256];
        each(top, n -> many[Math.min(255, n.depth())]++);
        int room = count / 2, d = 0;
        while (d < 255 && many[d] <= room) room -= many[d++];
        deepest = Math.max(1, Math.min(deepest, d - 1));
        List<SizeNode> close = new ArrayList<>();
        ArrayDeque<SizeNode> left = new ArrayDeque<>();
        left.push(top);
        while (!left.isEmpty()) {
            SizeNode n = left.pop();
            if (n.depth() < deepest || isOpen(n)) for (SizeNode k : n.kids) left.push(k);
            else if (n.kids.length > 0) close.add(n);
        }
        int before = count;
        for (SizeNode n : close) fold(n);
        all.grown(this, count - before);
        foldAt = count + count / 4 + 1000;
        attach();
    }

    private void fold(SizeNode n) {
        for (Reading r : readings) if (r.node.isIn(n)) r.stop.stop();
        count -= size(n) - 1;
        for (SizeNode k : n.kids) k.parent = null;
        n.kids = SizeNode.NONE;
        n.whole = true;
        n.ownBytes = n.bytes;
        n.ownFiles = n.files;
        if (n.unread == 0) return;
        n.read = false;
        add(n, 0, 0, 1 - n.unread, (n.busy ? 0 : 1) - n.waiting);
    }

    /** Somebody looks into a folder of which only the sum is known. */
    private void unfold(SizeNode n) {
        if (!n.whole) return;
        n.whole = false;
        int unread = n.read ? 1 : 0;
        n.read = false;
        own(n, 0, 0, unread, unread == 1 && !n.busy ? 1 : 0);
    }

    // Watching.

    /** The folders that somebody looks at, then those in them, then the next level, as far as the limit allows. */
    private void watch(long now) {
        FileSource s = held;
        if (far || !s.can().contains(Can.WATCH)) {
            synchronized (lock) {
                shape = false;
            }
            return;
        }
        Set<SizeNode> want = new LinkedHashSet<>();
        Map<SizeNode, String> more = new LinkedHashMap<>();
        synchronized (lock) {
            if (!shape || now < watchedAt + all.pace.rewatch) return;
            shape = false;
            watchedAt = now;
            for (Root r : roots.values()) if (isIn(r.node)) want.add(r.node);
            for (int i = 0; i < ASKED; i++) {
                SizeNode n = asked.get(i);
                if (n != null && isIn(n) && isWanted(n)) want.add(n);
            }
            ArrayDeque<SizeNode> level = new ArrayDeque<>(want);
            while (!level.isEmpty() && want.size() < all.pace.watches) {
                for (SizeNode k : level.poll().kids) {
                    if (want.size() < all.pace.watches && want.add(k)) level.add(k);
                }
            }
            for (SizeNode n : want) if (!watched.containsKey(n)) more.put(n, n.path());
        }
        watched.entrySet().removeIf(e -> {
            if (want.contains(e.getKey())) return false;
            shut(e.getValue());
            return true;
        });
        more.forEach((n, path) -> watched.put(n, watch(s, n, path)));
        synchronized (lock) {
            // What happened between reading it and this isn't known.
            for (SizeNode n : more.keySet()) changed(n);
        }
    }

    private Closeable watch(FileSource s, SizeNode n, String path) {
        try {
            Closeable c = s.watch(path, () -> heard(n));
            return c == null ? NOTHING : c;
        } catch (IOException e) {
            return NOTHING;
        }
    }

    /** A watch ends by itself when its folder gets another path. So each news is a reason to begin a new one. */
    private void watchAgain(SizeNode n) {
        Closeable c = watched.get(n);
        if (c == null) return;
        shut(c);
        String path;
        synchronized (lock) {
            path = n.path();
        }
        watched.put(n, watch(held, n, path));
    }

    private void heard(SizeNode n) {
        if (n.heard) return;
        n.heard = true;
        send(() -> {
            n.heard = false;
            if (isIn(n)) changed(n);
        });
    }

    // For tests.

    /** Says what is wrong with the numbers, or null. */
    String check() {
        StringBuilder wrong = new StringBuilder();
        synchronized (lock) {
            int[] many = {0};
            each(top, n -> {
                many[0]++;
                long bytes = n.ownBytes, files = n.ownFiles, unread = n.read ? 0 : 1, waiting = n.waits() ? 1 : 0;
                for (SizeNode k : n.kids) {
                    bytes += k.bytes;
                    files += k.files;
                    unread += k.unread;
                    waiting += k.waiting;
                    if (k.parent != n) wrong.append(k).append(" has another parent\n");
                }
                for (int i = 1; i < n.kids.length; i++) if (n.kids[i - 1].name.compareTo(n.kids[i].name) >= 0) wrong.append(n).append(" isn't in order\n");
                if (bytes != n.bytes || files != n.files || unread != n.unread || waiting != n.waiting) {
                    wrong.append(n).append(" should be ").append(bytes).append(" in ").append(files).append(", ").append(unread).append(" unread\n");
                }
            });
            if (many[0] - 1 != count) wrong.append("there are ").append(many[0] - 1).append(" folders and not ").append(count).append('\n');
        }
        return wrong.length() == 0 ? null : wrong.toString();
    }

    /** Says what is left to do but to look again some time, or null. */
    String left() {
        StringBuilder left = new StringBuilder();
        synchronized (lock) {
            if (!inbox.isEmpty()) left.append("the inbox, ");
            for (SizeNode n : due.keySet()) if (isIn(n) && isWanted(n)) left.append("due ").append(n).append(", ");
            for (SizeNode n : soon) left.append("soon ").append(n).append(", ");
            for (Reading r : readings) left.append("reading ").append(r.node).append(", ");
            for (Root r : roots.values()) {
                if (r.node.unread > 0) left.append("counting ").append(r.node).append(" with ").append(r.node.waiting).append(" that wait and turns ").append(r.turns).append(", ");
            }
            if (news) left.append("news, ");
            if (shape) left.append("what to watch, ");
            return left.length() == 0 ? null : left.append(workers).append(" threads").toString();
        }
    }
}
