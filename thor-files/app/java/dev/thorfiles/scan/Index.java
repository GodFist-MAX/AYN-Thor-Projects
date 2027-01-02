package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.OneThing;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Trash;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Everything in some places, in a {@link FileTable}. One walk finds it, and for as long as the index is open, it follows
 * what changes: through the news of the app, through the queue, and by watching the folders whose files the user sees.
 */
final class Index implements Events.Listener, Ops.Listener, Closeable {
    private static final long SETTLE = 300;
    private static final int WATCHES = 300;
    private static final Closeable NOTHING = () -> { };

    private static final class Watch {
        Closeable end;
        volatile boolean heard;
    }

    final FileTable table;
    /** How large the folders are that are one thing. Null if nobody has asked for all. */
    final Wholes wholes;
    private final List<Spot> places = new ArrayList<>();
    private final List<Integer> tops = new CopyOnWriteArrayList<>();
    private final boolean all;
    private final Runnable changed;
    private final Held sources = new Held(false);
    private final Walk walk;
    private final Pulse pulse = new Pulse("thorfiles-index", 50, this::work);
    private final ConcurrentLinkedQueue<Runnable> inbox = new ConcurrentLinkedQueue<>();
    private final List<Closeable> ears = new ArrayList<>();
    private final List<Crew<?>> friends = new CopyOnWriteArrayList<>();
    private final Map<String, IOException> lost = new ConcurrentHashMap<>();
    private final boolean far;
    private volatile boolean starting = true, resting;

    // Only on the thread of the pulse.
    /** Folders that have changed, and when to read them. */
    private final Map<Integer, Long> due = new LinkedHashMap<>();
    private final Map<Integer, Watch> watches = new LinkedHashMap<>();
    /** Folders that weren't where they should be, and how often. */
    private final Map<Integer, Integer> missed = new HashMap<>();
    /** Sources that somebody has taken out for good. */
    private final Set<String> out = new HashSet<>();

    private final class Walk extends Walker<Integer> {
        Walk(int threads) {
            super("thorfiles-index", threads);
        }

        @Override
        protected Spot spot(Integer row) {
            return table.spot(row);
        }

        @Override
        protected String place(Integer row) {
            return table.source(row).id();
        }

        @Override
        protected boolean parts() {
            return all;
        }

        @Override
        protected Collection<Integer> work(Integer row, Held held, Stop stop) throws IOException {
            if (table.parent(row) != FileTable.NONE || !isPart(held.get(table.source(row)), table.name(row), stop)) return super.work(row, held, stop);
            table.whole(row);
            return read(row, Collections.emptyList());
        }

        /** A place can lie deep in a folder that is one thing, and nothing in the place itself says so. */
        private boolean isPart(FileSource s, String place, Stop stop) throws IOException {
            for (String f = FilePath.parent(place); f != null; f = FilePath.parent(f)) {
                try {
                    if (OneThing.is(s, f, stop)) return true;
                } catch (IOException e) {
                    // Apps can't look into every folder around one that they can read.
                    if (isGone(e) || stop.stopped()) throw e;
                }
            }
            return false;
        }

        @Override
        protected List<Integer> found(Integer row, List<FileItem> items) {
            return read(row, table.fill(row, items));
        }

        private List<Integer> read(int row, List<Integer> next) {
            if (!all) next.removeIf(r -> table.is(r, FileTable.TRASH));
            else if (table.is(row, FileTable.WHOLE)) wholes.count(row);
            changed.run();
            return next;
        }

        @Override
        protected void failed(Integer row, IOException why) {
            boolean gone = SourceException.kind(why) == SourceException.Kind.NOT_FOUND;
            if (!gone || table.parent(row) == FileTable.NONE) shut(row);
            else send(() -> missed(row));
        }

        @Override
        protected void lost(Integer row, IOException why) {
            lost.put(place(row), why);
            changed.run();
        }

        @Override
        protected void over() {
            changed.run();
        }
    }

    /**
     * With "all", it has unfinished files and what lies in the trash as well, and it knows how large the folders are that
     * are one thing. The queue can be null. "changed" runs after each change and at the end of the walk, on any thread and
     * very often, so it only says to somebody that there is something new.
     */
    Index(Collection<Spot> places, boolean all, Ops ops, Runnable changed) {
        this(new FileTable(), places, all, ops, changed);
    }

    Index(FileTable table, Collection<Spot> places, boolean all, Ops ops, Runnable changed) {
        this.table = table;
        this.all = all;
        this.changed = changed;
        // What lies in another place is found from there.
        for (Spot p : places) {
            if (this.places.contains(p)) continue;
            boolean twice = false;
            for (Spot q : places) twice |= !q.equals(p) && q.source.id().equals(p.source.id()) && FilePath.isIn(q.path, p.path);
            if (!twice) this.places.add(p);
        }
        far = Walker.threads(places) == Walker.FAR;
        walk = new Walk(Walker.threads(places));
        wholes = all ? new Wholes(this, changed) : null;
        if (all) join(wholes);
        ears.add(Events.listen(this));
        if (ops != null) ears.add(ops.listen(this));
    }

    void start() {
        send(() -> {
            for (Spot p : places) {
                if (lost.containsKey(p.source.id())) continue;
                try {
                    tops.add(table.top(new Spot(sources.get(p.source), p.path)));
                } catch (IOException e) {
                    lost.put(p.source.id(), e);
                }
            }
            walk.go(tops);
            starting = false;
            changed.run();
        });
    }

    /** Whether there is more to come, without anything new happening. */
    boolean runs() {
        return starting || walk.runs() || all && wholes.runs();
    }

    List<Spot> places() {
        return places;
    }

    /** The rows of the places, in the same order. Those that can't be opened are left out. */
    List<Integer> tops() {
        return tops;
    }

    /** Why a place can't be read any more, by the id of its source. */
    Map<String, IOException> lost() {
        return lost;
    }

    /** Reads all folders once more. What is known stays until something else is found. */
    void again() {
        send(() -> {
            lost.keySet().retainAll(out);
            List<Integer> all = new ArrayList<>();
            for (int top : tops) if (!table.is(top, FileTable.GONE)) table.all(top, r -> {
                if (table.is(r, FileTable.FOLDER)) all.add(r);
            });
            walk.go(all);
        });
    }

    /**
     * With "on", nothing is read until somebody says so, because nobody sees it. Then it looks at everything once more, since
     * other apps can have changed something meanwhile. In far places, that is for the user to ask for.
     */
    void rest(boolean on) {
        if (resting == on) return;
        resting = on;
        walk.rest(on);
        for (Crew<?> c : friends) c.rest(on);
        if (!on && !far && !starting) again();
    }

    /** The user sees these rows now, so they have to be right. */
    void see(int[] rows) {
        Set<Integer> folders = new LinkedHashSet<>();
        for (int r : rows) {
            if (table.is(r, FileTable.GONE)) continue;
            if (table.parent(r) != FileTable.NONE) folders.add(table.parent(r));
            if (table.is(r, FileTable.WHOLE)) folders.add(r);
        }
        watch(folders);
    }

    /** These folders are read once more, and then watched. */
    void watch(Collection<Integer> folders) {
        List<Integer> now = new ArrayList<>(folders);
        send(() -> {
            for (int f : now) {
                Watch w = watches.remove(f);
                if (w != null) {
                    watches.put(f, w);
                } else if (!table.is(f, FileTable.GONE) && !table.source(f).can().contains(Can.FAR)) {
                    watches.put(f, new Watch());
                    due.put(f, 0L);
                }
            }
            for (Iterator<Watch> i = watches.values().iterator(); watches.size() > WATCHES && i.hasNext(); i.remove()) shut(i.next());
        });
    }

    /** Somebody has seen that this file isn't as the table says. */
    void doubt(int row) {
        send(() -> {
            if (!table.is(row, FileTable.GONE)) soon(table.parent(row));
        });
    }

    /** These work with the same files, so they also have to stop when a place goes away, and rest when everything does. */
    void join(Crew<?> friend) {
        friends.add(friend);
        if (resting) friend.rest(true);
    }

    void part(Crew<?> friend) {
        friends.remove(friend);
    }

    /** Ends everything that works with this source, because it is being taken out or was locked. */
    void leave(String source) {
        walk.leave(source);
        for (Crew<?> c : friends) c.leave(source);
        send(() -> {
            out.add(source);
            for (int top : tops) if (isIn(table.source(top), source, "/")) table.drop(top);
            lost.putIfAbsent(source, new SourceException(SourceException.Kind.OFFLINE, "That place isn't there any more."));
            changed.run();
        });
    }

    @Override
    public void close() {
        walk.close();
        if (all) wholes.close();
        pulse.end(() -> {
            for (Watch w : watches.values()) shut(w);
            for (Closeable c : ears) end(c);
            sources.close();
        });
    }

    private static void shut(Watch w) {
        if (w.end != null) end(w.end);
        w.end = null;
    }

    private static void end(Closeable c) {
        try {
            c.close();
        } catch (IOException ignored) {
            // It only ends something, and that is over with its source as well.
        }
    }

    private void send(Runnable r) {
        inbox.add(r);
        pulse.poke();
    }

    private void work() {
        for (Runnable r; (r = inbox.poll()) != null; ) r.run();
        long now = Pulse.now(), next = Long.MAX_VALUE;
        List<Integer> ready = new ArrayList<>();
        for (Iterator<Map.Entry<Integer, Long>> i = due.entrySet().iterator(); i.hasNext(); ) {
            Map.Entry<Integer, Long> e = i.next();
            if (e.getValue() > now) {
                next = Math.min(next, e.getValue());
                continue;
            }
            if (!table.is(e.getKey(), FileTable.GONE)) ready.add(e.getKey());
            i.remove();
        }
        // First the watch and then the look, so that nothing is missed between them.
        for (int row : ready) watchAgain(row);
        if (!ready.isEmpty()) walk.go(ready);
        if (next != Long.MAX_VALUE) pulse.poke(next - now);
    }

    /** A watch ends by itself when its folder gets another path. So each news is a reason to begin a new one. */
    private void watchAgain(int row) {
        Watch w = watches.get(row);
        if (w == null) return;
        shut(w);
        w.heard = false;
        Spot s = table.spot(row);
        try {
            Closeable c = s.source.watch(s.path, () -> {
                if (w.heard) return;
                w.heard = true;
                send(() -> soon(row));
            });
            w.end = c == null ? NOTHING : c;
        } catch (IOException e) {
            w.end = NOTHING;
        }
    }

    /** Mostly more news follow, and a folder with many files takes its time. */
    private void soon(int folder) {
        int[] many = {0};
        table.each(folder, r -> many[0]++);
        due.putIfAbsent(folder, Pulse.now() + Math.max(SETTLE, many[0] / 10));
    }

    /** It was deleted, or it was moved while somebody was about to read it. The folder around it knows. */
    private void missed(int row) {
        if (missed.merge(row, 1, Integer::sum) > 3) {
            shut(row);
            return;
        }
        table.unread(row);
        soon(table.parent(row));
    }

    /** It can't be read, so nothing is known of what is in it. */
    private void shut(int row) {
        synchronized (table) {
            table.each(row, table::drop);
            table.close(row);
        }
        changed.run();
    }

    // News.

    private boolean isMine(String source, String path) {
        for (Spot p : places) if (p.source.id().equals(source) && (FilePath.isIn(p.path, path) || FilePath.isIn(path, p.path))) return true;
        return false;
    }

    @Override
    public void changed(String source, String folder) {
        if (isMine(source, folder)) send(() -> look(source, folder));
    }

    /** The folder itself, or the one that has to be read to hear of it. */
    private void look(String source, String folder) {
        // What comes or goes above a place can make it a part of something, or a place of its own again.
        for (int top : tops) if (table.source(top).id().equals(source) && FilePath.isIn(folder, table.name(top))) soon(top);
        int row = table.near(source, folder);
        if (row != FileTable.NONE && !table.is(row, FileTable.FOLDER)) row = table.parent(row);
        if (row != FileTable.NONE && (all || !table.is(row, FileTable.TRASH))) soon(row);
    }

    @Override
    public void moved(String source, String from, String toSource, String to) {
        if (isMine(source, from)) send(() -> {
            // A file is found again with its folder, of which there are news as well.
            int row = table.find(source, from);
            if (row == FileTable.NONE || !table.is(row, FileTable.FOLDER)) return;
            int into = source.equals(toSource) ? table.find(source, FilePath.parent(to)) : FileTable.NONE;
            synchronized (table) {
                int now = into == FileTable.NONE || table.is(into, FileTable.WHOLE) ? FileTable.NONE : table.move(row, into, FilePath.name(to));
                if (now == FileTable.NONE) {
                    table.drop(row);
                } else {
                    if (all) wholes.moved(row, now);
                    // Somebody may have been about to read it under its old number.
                    due.put(now, 0L);
                }
            }
            changed.run();
        });
    }

    @Override
    public void gone(String source, String path) {
        if (isMine(source, path)) send(() -> {
            // Most likely it is in the trash now, and there are no news of that.
            if (all) for (int top : tops) if (table.source(top).id().equals(source)) look(source, Trash.home(table.source(top).volume(path)));
            int row = table.find(source, path);
            if (row == FileTable.NONE || !table.is(row, FileTable.FOLDER)) return;
            table.drop(row);
            changed.run();
        });
    }

    @Override
    public void locked(String source) {
        for (Spot p : places) {
            if (!isIn(p.source, source, "/")) continue;
            leave(p.source.id());
            pulse.hurry();
        }
    }

    @Override
    public void forget(String source, String path) {
        for (Spot p : places) if (isIn(p.source, source, path)) leave(p.source.id());
        if (!isMine(source, path)) return;
        send(() -> {
            int row = table.find(source, path);
            if (row == FileTable.NONE) return;
            table.drop(row);
            changed.run();
        });
        pulse.hurry();
    }

    /** Whether it is this source, or the inside of a file that lies there, such as an archive, or one in an archive. */
    static boolean isIn(FileSource s, String source, String path) {
        if (s.id().equals(source) && path.equals("/")) return true;
        for (Spot in = s.inside(); in != null; in = in.source.inside()) {
            if (in.source.id().equals(source) && FilePath.isIn(path, in.path)) return true;
        }
        return false;
    }
}
