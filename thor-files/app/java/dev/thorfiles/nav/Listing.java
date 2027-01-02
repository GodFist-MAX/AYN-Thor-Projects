package dev.thorfiles.nav;

import android.os.SystemClock;

import dev.thorfiles.app.Access;
import dev.thorfiles.app.Deck;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.Notes;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What is in one folder: read and sorted in the background, and kept up to date for as long as it is open. What is there
 * already can be used while more arrives. Its methods are for the main thread.
 */
final class Listing {
    private interface Reading {
        Void call() throws IOException;
    }

    /** How often new files show up while a folder is read, and the least time between two looks at a folder that changes. */
    private static final long STEP = 150, QUIET = 400;
    /** How long something counts as new. */
    private static final long NEW = 2500;

    final Spot folder;
    private final Runnable changed;
    private final Runnable again = this::readAgain;
    private final Events.Listener events = new Events.Listener() {
        @Override
        public void changed(String source, String in) {
            if (source.equals(folder.source.id()) && in.equals(folder.path)) Work.main(Listing.this::soon);
        }
    };
    private FileSource source;
    private Collection<FileItem> all = Collections.emptyList();
    private List<FileItem> shown = Collections.emptyList();
    private Order order;
    private Predicate<FileItem> filter;
    private boolean loading, loaded, open, waiting, due;
    /** Whether the user may be asked for what is missing, such as a password. */
    private boolean asks;
    private int version;
    private Exception problem;
    /** What came in while the folder was open, and when. */
    private final Map<String, Long> arrived = new HashMap<>();
    private StopSwitch reading, sorting;
    private Closeable watch, heard, notes;
    private long lastRead;

    /**
     * Changed runs on the main thread whenever there is something new to show. Without asks, a locked folder stays locked
     * until somebody calls {@link #refresh}.
     */
    Listing(Spot folder, boolean asks, Order order, Predicate<FileItem> filter, Runnable changed) {
        this.folder = folder;
        this.asks = asks;
        this.order = order;
        this.filter = filter;
        this.changed = changed;
    }

    void open() {
        if (open) return;
        open = true;
        heard = Events.listen(events);
        read();
    }

    void close() {
        if (!open) return;
        open = false;
        Work.never(again);
        if (reading != null) reading.stop();
        if (sorting != null) sorting.stop();
        shut(heard);
        shut(watch);
        shut(notes);
        heard = watch = notes = null;
        if (source != null) {
            FileSource s = source;
            source = null;
            // Closing an archive can take a moment.
            Work.run(() -> Sources.release(s));
        }
    }

    private static void shut(Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
            // Nothing depends on it.
        }
    }

    // Reading.

    /** Reads the folder again in a moment. */
    void soon() {
        if (!open) return;
        if (loading) {
            waiting = true;
            return;
        }
        due = true;
        Work.never(again);
        Work.later(Math.max(60, lastRead + QUIET - System.currentTimeMillis()), again);
    }

    private void readAgain() {
        if (open) read();
    }

    void refresh() {
        asks = true;
        if (reading != null) reading.stop();
        read();
    }

    private void read() {
        loading = true;
        waiting = due = false;
        lastRead = System.currentTimeMillis();
        boolean first = !loaded, look = watch == null && notes == null, ask = asks;
        Order by = order;
        Predicate<FileItem> keep = filter;
        Collection<FileItem> before = all;
        reading = Work.run(stop -> {
            // Without it Android shows the folders and hides the files, which looks as if they were gone.
            if (folder.source.file("/") != null && !Access.has()) {
                throw new SourceException(SourceException.Kind.DENIED, Deck.name() + " isn't allowed to see the files.");
            }
            FileSource s = source;
            if (s == null) {
                s = Sources.hold(folder.source);
                FileSource held = s;
                Work.main(() -> {
                    if (open && source == null) source = held;
                    else Work.run(() -> Sources.release(held));
                });
            }
            FileSource from = s;
            if (look) start(from, stop);
            Map<String, FileItem> found = new LinkedHashMap<>();
            long[] next = {System.currentTimeMillis() + STEP};
            Reading list = () -> {
                found.clear();
                from.list(folder.path, i -> {
                    if (FileSink.isPart(i.name)) return;
                    found.put(i.path, i);
                    if (!first || System.currentTimeMillis() < next[0]) return;
                    // Each look costs as much as sorting what is there, so they get rarer while it grows.
                    List<FileItem> now = new ArrayList<>(found.values()), sorted = sorted(now, by, keep);
                    next[0] = System.currentTimeMillis() + STEP + found.size() / 20;
                    Work.main(() -> {
                        if (!stop.stopped()) show(now, sorted);
                    });
                }, stop);
                return null;
            };
            try {
                if (ask) Deck.ask(from, list::call, stop);
                else list.call();
            } catch (SourceException e) {
                // A damaged archive ends in the middle of its list. What came before is worth having, and its note says what is wrong.
                if (e.kind != SourceException.Kind.DAMAGED || found.isEmpty()) throw e;
            }
            List<FileItem> end = new ArrayList<>(found.values());
            Set<String> fresh = first ? Collections.emptySet() : new HashSet<>(found.keySet());
            if (!first) for (FileItem i : before) fresh.remove(i.path);
            return new Object[] {end, sorted(end, by, keep), by, keep, fresh};
        }, result -> {
            loading = false;
            loaded = true;
            problem = null;
            @SuppressWarnings("unchecked")
            List<FileItem> end = (List<FileItem>) result[0], sorted = (List<FileItem>) result[1];
            @SuppressWarnings("unchecked")
            Set<String> fresh = (Set<String>) result[4];
            arrived(fresh);
            show(end, sorted);
            if (result[2] != order || result[3] != filter) sort();
            if (waiting) soon();
        }, e -> {
            loading = false;
            problem = e;
            all = shown = Collections.emptyList();
            // The folder may come back as another one under the same path.
            shut(watch);
            shut(notes);
            watch = notes = null;
            version++;
            changed.run();
            if (waiting) soon();
        });
        if (first) changed.run();
    }

    /** Before the first look, so that no change gets lost between them. */
    private void start(FileSource from, Stop stop) {
        Closeable w = null, n = null;
        try {
            w = from.watch(folder.path, () -> Work.main(this::soon));
        } catch (IOException e) {
            // Then it is up to the other parts to say what has changed.
        }
        if (from instanceof Notes) n = ((Notes) from).onNote(() -> Work.main(changed));
        Closeable watching = w, noting = n;
        Work.main(() -> {
            if (stop.stopped() || !open) {
                shut(watching);
                shut(noting);
                return;
            }
            shut(watch);
            shut(notes);
            watch = watching;
            notes = noting;
        });
    }

    private void show(Collection<FileItem> now, List<FileItem> sorted) {
        boolean same = loaded && sorted.equals(shown);
        all = now;
        if (!same) {
            shown = sorted;
            version++;
        }
        changed.run();
    }

    private void arrived(Set<String> fresh) {
        long now = SystemClock.uptimeMillis();
        arrived.values().removeIf(t -> now - t > NEW);
        for (String path : fresh) arrived.put(path, now);
    }

    /** When this one came in, if that was just now, in the time of {@link SystemClock#uptimeMillis}. Otherwise 0. */
    long arrived(String path) {
        Long t = arrived.isEmpty() ? null : arrived.get(path);
        return t == null || SystemClock.uptimeMillis() - t > NEW ? 0 : t;
    }

    // Sorting.

    private static List<FileItem> sorted(Collection<FileItem> all, Order order, Predicate<FileItem> filter) {
        List<FileItem> keep = new ArrayList<>(all.size());
        for (FileItem i : all) if (filter.test(i)) keep.add(i);
        return order.sort(keep);
    }

    void view(Order o, Predicate<FileItem> f) {
        order = o;
        filter = f;
        if (loaded) sort();
    }

    private void sort() {
        if (sorting != null) sorting.stop();
        Collection<FileItem> now = all;
        Order by = order;
        Predicate<FileItem> keep = filter;
        sorting = Work.run(stop -> sorted(now, by, keep), list -> {
            // A newer reading has sorted its own.
            if (all != now) return;
            shown = list;
            version++;
            changed.run();
        }, e -> { });
    }

    // What is known.

    List<FileItem> shown() {
        return shown;
    }

    /** How many there are, with those that the filter leaves out. */
    int count() {
        return all.size();
    }

    /** Different when {@link #shown} is. */
    int version() {
        return version;
    }

    boolean loading() {
        return loading;
    }

    boolean loaded() {
        return loaded;
    }

    /** Whether it is read, and nothing has changed since then as far as anybody knows. */
    boolean settled() {
        return loaded && !loading && !waiting && !due;
    }

    /** Why it can't be read, or null. */
    Exception problem() {
        return problem;
    }

    /** What the source wants to say about this folder, or null. */
    Note note() {
        return source instanceof Notes ? ((Notes) source).note(folder.path) : null;
    }

    /** The source that is held, or the one that it was opened with. */
    FileSource source() {
        return source == null ? folder.source : source;
    }
}
