package dev.thorfiles.scan;

import dev.thorfiles.app.Sizes;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The sizes of the folders that somebody looks at. Each source has one {@link SizeTree}, however many panes show folders
 * of it, and keeps its numbers when nobody looks any more. They stay in memory: nothing of them is ever written.
 */
public final class FolderSizes implements Sizes, Events.Listener, Engine {
    /** Times in milliseconds, and limits. Tests have less patience. */
    static final class Pace {
        /** Rows hear of new numbers this often. */
        long tell = 250;
        /** A folder in which something has changed is read after this, because mostly more comes. */
        long settle = 300;
        /** A source stays open for this long after the last one who looked. Going into a folder is only a short gap. */
        long linger = 2000;
        /** Without news from a folder, it is read again after this, and later the longer all of them take. */
        long again = 30_000, atMost = 30 * 60_000;
        int watches = 1000;
        /** After folders have come or gone, it takes up to this long until others are watched. */
        long rewatch = 1000;
        /** So many folders are known one by one. One takes about 120 bytes. */
        int folders = (int) Math.min(400_000, Runtime.getRuntime().maxMemory() / 1200);
    }

    final Pace pace;
    private final Map<String, SizeTree> trees = new ConcurrentHashMap<>();
    private final AtomicInteger folders = new AtomicInteger();
    private final AtomicLong uses = new AtomicLong();
    private final Closeable events;
    private volatile boolean resting;

    public FolderSizes() {
        this(new Pace());
    }

    FolderSizes(Pace pace) {
        this.pace = pace;
        events = Events.listen(this);
    }

    /**
     * Counts nothing on a server, where each look takes its time and maybe the user's money. What the user asks for there
     * goes through {@link #count}.
     */
    @Override
    public Closeable show(FileSource source, String folder, Consumer<Collection<String>> changed) {
        boolean far = source.can().contains(Can.FAR);
        return look(source, far ? Collections.emptyList() : Collections.singletonList(folder), changed);
    }

    /** Counts exactly these folders until it is closed, also on a server, because the user wants to know. */
    public Closeable count(FileSource source, Collection<String> folders, Consumer<Collection<String>> changed) {
        return look(source, new ArrayList<>(folders), changed);
    }

    private Closeable look(FileSource source, List<String> paths, Consumer<Collection<String>> changed) {
        if (paths.isEmpty()) return () -> { };
        while (true) {
            SizeTree t = trees.computeIfAbsent(source.id(), id -> new SizeTree(this, source));
            t.used = uses.incrementAndGet();
            Closeable view = t.look(source, paths, changed);
            if (view != null) return view;
            trees.remove(source.id(), t);
        }
    }

    @Override
    public Size get(FileSource source, String folder) {
        SizeTree t = trees.get(source.id());
        return t == null ? null : t.get(folder);
    }

    @Override
    public void rest(boolean on) {
        resting = on;
        for (SizeTree t : trees.values()) t.wake();
    }

    boolean resting() {
        return resting;
    }

    @Override
    public void leave(String source) {
        drop(source);
    }

    // News.

    @Override
    public void changed(String source, String folder) {
        SizeTree t = trees.get(source);
        if (t != null) t.changed(folder);
    }

    /** A folder has another path now. Its numbers go along, so it isn't counted again. */
    @Override
    public void moved(String source, String from, String toSource, String to) {
        SizeTree t = trees.get(source);
        if (t == null) return;
        if (source.equals(toSource)) t.moved(from, to);
        else t.gone(from);
    }

    public void gone(String source, String path) {
        SizeTree t = trees.get(source);
        if (t != null) t.gone(path);
    }

    @Override
    public void locked(String source) {
        drop(source);
        for (SizeTree t : trees.values()) if (lies(t.source(), source, "/")) drop(t.source().id());
    }

    @Override
    public void forget(String source, String path) {
        gone(source, path);
        for (SizeTree t : trees.values()) if (lies(t.source(), source, path)) drop(t.source().id());
    }

    /** Whether it is the inside of a file that lies there, such as an archive, or one in an archive. */
    private static boolean lies(FileSource inner, String source, String path) {
        for (Spot s = inner.inside(); s != null; s = s.source.inside()) {
            if (s.source.id().equals(source) && FilePath.isIn(path, s.path)) return true;
        }
        return false;
    }

    private void drop(String source) {
        SizeTree t = trees.remove(source);
        if (t != null) t.end();
    }

    // For the trees.

    /** The tree knows so many folders more, or less. Returns true if all trees together know too many. */
    boolean grown(SizeTree mine, int by) {
        if (folders.addAndGet(by) <= pace.folders || by <= 0) return false;
        List<SizeTree> all = new ArrayList<>(trees.values());
        all.sort((a, b) -> Long.compare(a.used, b.used));
        for (SizeTree t : all) {
            if (t == mine || !t.endIfUnused()) continue;
            trees.remove(t.source().id(), t);
            if (folders.get() <= pace.folders) return false;
        }
        return folders.get() > pace.folders;
    }

    void forget(SizeTree t) {
        trees.remove(t.source().id(), t);
    }

    int folders() {
        return folders.get();
    }

    SizeTree tree(String source) {
        return trees.get(source);
    }

    Collection<SizeTree> trees() {
        return trees.values();
    }

    @Override
    public void close() {
        try {
            events.close();
        } catch (IOException e) {
            throw new AssertionError(e); // It only leaves a list.
        }
        for (String id : trees.keySet()) drop(id);
    }
}
