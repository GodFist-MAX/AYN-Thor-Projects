package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Everything that changes files: copy, move, rename, delete, undo. Each call gives back a {@link Job} at once, which runs
 * on a thread of its own, goes on in the background and can be undone later. There is one of these in the app.
 *
 * <p>Jobs that touch the same files run one after the other, in the order in which they were asked for. What is about to
 * happen and what has happened is written down in the app's own folder, so that nothing is lost or left half done when
 * the app ends in the middle of it.
 */
public final class Ops {
    /** Hears what happens, on any thread. Has to come back quickly. */
    public interface Listener {
        /** Something about a job is new, except for its progress. */
        default void job(Job job) {
        }

        /** Something in the folder itself has changed. Comes a few times a second at most for each folder. */
        default void changed(String source, String folder) {
        }

        /** A file or a folder has another path now, and so has everything in it. */
        default void moved(String source, String from, String toSource, String to) {
        }

        /** A file or a folder was deleted. */
        default void gone(String source, String path) {
        }

        /**
         * What the user has picked went into a private place, or is on its way. What is still known about it outside has to
         * go as well. For a folder, this comes with its first file and once more at the end.
         */
        default void vanished(String source, String path) {
        }
    }

    /** Deletes the original of a file that now lies in a private place. */
    public interface Remover {
        void remove(FileSource from, FileItem item, Stop stop) throws IOException;
    }

    /** Hears how far a call to {@link #quietly(List, boolean, Choice, Watch, Stop)} is. */
    public interface Watch {
        void done(long bytes, int items);
    }

    private static final String JOBS = "jobs", REQUEST = "request";
    /** The job whose work runs on this thread, or on the one that started it. */
    private static final ThreadLocal<Job> WITHIN = new InheritableThreadLocal<>();
    /** Finished jobs that nobody watched are only kept until whoever started them has read what came out. */
    private static final int QUIET = 20;
    /** The copies that protect the last one. More of them would only make the request longer. */
    private static final int KEEPERS = 5;

    public final Options options = new Options();
    /** Unfinished files from before this belong to nobody. Cards keep times in steps of two seconds. */
    long started = System.currentTimeMillis() - 3000;

    private final File home;
    /** From the oldest to the newest. */
    private final List<Job> jobs = new ArrayList<>();
    private final List<Job> lanes = new ArrayList<>(), waiting = new ArrayList<>();
    private final Map<String, Integer> writing = new HashMap<>();
    /** Names at their targets that jobs are about to use, so that no two files get the same one. */
    final Map<String, Job> names = new ConcurrentHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final News news = new News((source, folder) -> tell(l -> l.changed(source, folder)));
    private volatile Remover remover = (from, item, stop) -> from.delete(item.path, stop);
    boolean loaded;
    private long lastId, turns, pokes;

    /** Where to keep the jobs, or null to keep nothing. */
    public Ops(File home) {
        this.home = home;
        loaded = home == null;
    }

    /** Finds the jobs from before, and cleans up after those that were in the middle of something. */
    public void start() {
        if (home != null) thread("thorfiles-jobs", this::load).start();
    }

    public Closeable listen(Listener l) {
        listeners.add(l);
        return () -> listeners.remove(l);
    }

    public void remover(Remover r) {
        remover = r;
    }

    Remover remover() {
        return remover;
    }

    // What the user can ask for

    public Job copy(String source, List<String> paths, String toSource, String folder) {
        return add(Job.Kind.COPY, into(source, paths, toSource, folder));
    }

    public Job move(String source, List<String> paths, String toSource, String folder) {
        return add(Job.Kind.MOVE, into(source, paths, toSource, folder));
    }

    private static List<Way> into(String source, List<String> paths, String toSource, String folder) {
        List<Way> all = new ArrayList<>();
        for (Way p : Way.all(source, paths)) all.add(p.into(toSource, folder));
        return all;
    }

    /** To the trash. Where there is none, the job asks before it deletes anything for good. */
    public Job trash(String source, List<String> paths) {
        return add(Job.Kind.TRASH, Way.all(source, paths));
    }

    /** For good. The job asks first, unless the user has confirmed it already. */
    public Job delete(String source, List<String> paths, boolean confirmed) {
        Order o = order(Job.Kind.DELETE, Way.all(source, paths));
        o.confirmed = confirmed;
        return add(o);
    }

    /** Deletes for good, and without a word, what was in the trash for as long as the user wants to keep it. */
    public Job expire(List<Trash.Item> items) {
        List<Way> all = new ArrayList<>();
        for (Trash.Item i : items) all.add(Way.of(i.source, i.item.path).like(i.item));
        Order o = order(Job.Kind.DELETE, all);
        o.fixed = Choice.SKIP;
        o.confirmed = true;
        return add(o);
    }

    /** New names, given as whole paths. They can also swap. */
    public Job rename(String source, Map<String, String> paths) {
        List<Way> all = new ArrayList<>();
        for (Map.Entry<String, String> p : paths.entrySet()) all.add(Way.of(source, p.getKey()).to(source, p.getValue()));
        return add(Job.Kind.RENAME, all);
    }

    /** Folders above it that are missing are made as well. */
    public Job newFolder(String source, String path) {
        return add(Job.Kind.NEW_FOLDER, Collections.singletonList(Way.made(source, path)));
    }

    public Job newFile(String source, String path) {
        return add(Job.Kind.NEW_FILE, Collections.singletonList(Way.made(source, path)));
    }

    /** Back to where it was. For an item whose place isn't known any more, the user has to say where: null here. */
    public Job restore(List<Trash.Item> items) {
        List<Way> all = new ArrayList<>();
        for (Trash.Item i : items) if (i.was != null) all.add(Way.of(i.source, i.item.path).to(i.source, i.was));
        // A folder comes before what was in it and was deleted earlier.
        all.sort(Comparator.comparingInt(p -> FilePath.chain(p.to).size()));
        return add(Job.Kind.RESTORE, all);
    }

    /** A copy or a move with a target for each item. */
    public Job transfer(Job.Kind kind, List<Way> ways) {
        if (kind != Job.Kind.COPY && kind != Job.Kind.MOVE) throw new IllegalArgumentException(kind.name());
        return add(kind, ways);
    }

    /**
     * A copy, a move or the trash without any question, for rules that run while nobody watches. A conflict ends as SKIP or
     * KEEP_BOTH says, and {@link #results} tells what became of each item. What can't go to a trash stays. It isn't what
     * the undo button takes back.
     */
    public Job quietly(Job.Kind kind, List<Way> ways, Choice conflicts) {
        return quietly(kind, ways, conflicts, null);
    }

    private Job quietly(Job.Kind kind, List<Way> ways, Choice conflicts, Job outer) {
        if (kind != Job.Kind.COPY && kind != Job.Kind.MOVE && kind != Job.Kind.TRASH) throw new IllegalArgumentException(kind.name());
        if (conflicts != Choice.SKIP && conflicts != Choice.KEEP_BOTH) throw new IllegalArgumentException(conflicts.name());
        Order o = order(kind, ways);
        o.fixed = conflicts;
        o.confirmed = true;
        o.outer = outer;
        return add(o);
    }

    /**
     * The same for a few files, and waits until it is done. A way without a target leads into the trash. The {@link Errand}
     * of a job can call this as well. It then belongs to that job: it doesn't wait for its turn, and pauses and stops
     * with it. Returns what became of each item, in the order in which they were given.
     */
    public List<Result> quietly(List<Way> ways, boolean move, Choice conflicts, Watch watch, Stop stop) throws StoppedException {
        Job within = WITHIN.get(), outer = within != null && within.alive ? within : null;
        List<Result> all = new ArrayList<>();
        long[] bytes = {0};
        for (int from = 0, to; from < ways.size(); from = to) {
            boolean trash = ways.get(from).to == null;
            Set<String> seen = new HashSet<>();
            for (to = from; to < ways.size() && (ways.get(to).to == null) == trash && seen.add(ways.get(to).source + "\n" + ways.get(to).path); ) to++;
            List<Way> some = ways.subList(from, to);
            Job job = quietly(trash ? Job.Kind.TRASH : move ? Job.Kind.MOVE : Job.Kind.COPY, some, conflicts, outer);
            int before = from;
            long sent = bytes[0];
            all.addAll(finish(job, outer, now -> {
                bytes[0] = sent + now.bytes;
                watch.done(bytes[0], before + Math.min(now.items, some.size()));
            }, stop));
        }
        return all;
    }

    /** Waits for a quiet job, and forgets it unless something is left to clean up. */
    private List<Result> finish(Job job, Job outer, Consumer<Progress.Now> watch, Stop stop) throws StoppedException {
        job.startNow(); // Somebody waits for it, maybe with a turn of its own that others wait for.
        try {
            attend(job, outer, watch, stop);
            return results(job);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalStateException(e); // The app's own storage takes the log, but doesn't give it back.
        } finally {
            if (!job.untidy) forget(job);
        }
    }

    /**
     * Brings back what a quiet job has put into a trash, to where it was, and waits until it is there. The text is the one
     * of its {@link Receipt}. Nothing is ever replaced: EXISTS. What isn't in the trash any more is NOT_FOUND. If the same
     * file is back at its place already, all is well. Like {@link #quietly(List, boolean, Choice, Watch, Stop)}, the work of a job can call this.
     */
    public void bringBack(String receipt, Stop stop) throws IOException {
        Receipt what = Receipt.read(receipt);
        FileSource place;
        try {
            place = Sources.hold(what.way.toSource);
        } catch (IOException e) {
            // Nobody can look into its trash, and the thing may still be there.
            throw new SourceException(SourceException.Kind.OFFLINE, e.getMessage(), e);
        }
        try {
            Job within = WITHIN.get(), outer = within != null && within.alive ? within : null;
            Order o = order(Job.Kind.RESTORE, Collections.singletonList(what.way));
            o.fixed = Choice.SKIP;
            o.confirmed = true;
            o.outer = outer;
            Result r = finish(add(o), outer, now -> { }, stop).get(0);
            if (r.done) return;
            SourceException.Kind kind = Problem.kind(r.why);
            boolean gone = kind == SourceException.Kind.NOT_FOUND;
            // An earlier try can have come that far before the app or the place went away.
            if ((gone || kind == SourceException.Kind.EXISTS) && what.is(place.stat(what.way.to, stop))) return;
            throw gone ? Receipt.lost(null) : new SourceException(kind, Phrases.why(r));
        } finally {
            Sources.release(place);
        }
    }

    /**
     * Cleans up after quiet jobs that ended while a place was away, as far as the places are back, and waits for that. Then
     * nothing of them is {@link Result#open} any more there. After a start it waits for what the last one has left as well.
     */
    public void tidy(Stop stop) throws StoppedException {
        Runnable end = this::wake;
        stop.onStop(end);
        try {
            until(() -> loaded, stop);
            poke();
            until(() -> jobs.stream().noneMatch(j -> j.quiet() && j.alive && !j.plainState().active()), stop);
        } finally {
            stop.forget(end);
        }
    }

    private synchronized void until(BooleanSupplier what, Stop stop) throws StoppedException {
        while (!what.getAsBoolean()) {
            stop.check();
            pause();
        }
    }

    /** Waits for a job, passes a pause or a stop on to it, and tells how far it is. */
    private void attend(Job job, Job outer, Consumer<Progress.Now> watch, Stop stop) throws StoppedException {
        Runnable end = job::stop;
        boolean interrupted = false;
        stop.onStop(end);
        try {
            while (true) {
                synchronized (this) {
                    if (!job.alive) break;
                    try {
                        wait(100);
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                if (interrupted || outer != null && outer.halt.stopped()) job.stop();
                if (outer != null && outer.halt.paused()) job.pause();
                else job.resume();
                watch.accept(job.progress());
            }
        } finally {
            stop.forget(end);
            if (interrupted) Thread.currentThread().interrupt();
        }
        watch.accept(job.progress());
        if (job.plainState() == Job.State.STOPPED) throw new StoppedException();
    }

    /** Files with the same content: those that stay and those that go to the trash, each as it was when they were compared. */
    public static final class Same {
        final List<Way> keep, drop;

        public Same(List<Way> keep, List<Way> drop) {
            if (keep.isEmpty()) throw new IllegalArgumentException("one copy has to stay");
            this.keep = keep;
            this.drop = drop;
        }
    }

    /** Deletes copies. Each one only goes while another one is there, so the last copy always stays. */
    public Job dropCopies(List<Same> groups) {
        Order o = new Order(Job.Kind.TRASH);
        for (Same g : groups) {
            List<Entry.Keeper> keepers = new ArrayList<>();
            for (Way p : g.keep.subList(0, Math.min(KEEPERS, g.keep.size()))) {
                keepers.add(new Entry.Keeper(o.source(p.source), p.path, p.size, p.modified));
            }
            for (Way p : g.drop) o.add(p).keepers = keepers;
        }
        return add(o);
    }

    /** Work of another part of the app, and the files that it reads and changes, so that no other job gets in its way. */
    public Job work(String title, List<Spot> reads, List<Spot> writes, Errand work) {
        Order o = new Order(Job.Kind.WORK);
        o.title = title;
        o.work = work;
        for (Spot s : reads) o.add(Way.of(s.source.id(), s.path));
        for (Spot s : writes) o.add(Way.made(s.source.id(), s.path));
        return add(o);
    }

    /** Takes back what the job has done, or what it did so far. Taking back an undo does the work again. */
    public Job undo(Job done) {
        synchronized (done) {
            if (!done.canUndo()) return null;
            done.undoneBy(-1); // A second tap comes too late.
        }
        Order o = new Order(Job.Kind.UNDO);
        o.sources.addAll(done.order.sources);
        o.items.addAll(done.order.items);
        o.undoes = done.id;
        o.of = done.of();
        o.redo = done.kind == Job.Kind.UNDO && !done.order.redo;
        o.confirmed = true;
        return add(o);
    }

    /** Tries once more what did not work out. */
    public Job retry(Job old) {
        synchronized (old) {
            if (!old.canRetry()) return null;
            old.retriedBy(-1);
        }
        Order o = new Order(old.kind);
        o.confirmed = old.order.confirmed && !old.quiet(); // Nobody has confirmed what a rule does.
        o.again = old.id;
        if (old.kind == Job.Kind.UNDO) {
            o.sources.addAll(old.order.sources);
            o.items.addAll(old.order.items);
            o.undoes = old.order.undoes;
            o.of = old.of();
            o.redo = old.order.redo;
            return add(o);
        }
        List<Problem> all = new ArrayList<>();
        try {
            History.told(old, all::add);
        } catch (IOException e) {
            all = old.problems();
        }
        all.removeIf(p -> p.why.note());
        if (old.kind == Job.Kind.MOVE) all.replaceAll(p -> whole(old, p));
        Set<String> paths = new HashSet<>(), tried = new HashSet<>();
        for (Problem p : all) paths.add(p.source + "\n" + p.path);
        for (Problem p : all) {
            if (p.path == null) return again(old);
            // What is in a folder that is tried again is tried again with it.
            if (!tried.add(p.source + "\n" + p.path) || inside(p, paths)) continue;
            boolean made = old.kind == Job.Kind.NEW_FOLDER || old.kind == Job.Kind.NEW_FILE;
            Way way = made ? Way.made(p.source, p.path) : p.to == null ? Way.of(p.source, p.path) : Way.of(p.source, p.path).to(p.toSource, p.to);
            List<Entry.Keeper> keepers = keepers(old, p, o);
            Order.Item i = o.add(way);
            i.keepers = keepers;
            i.second = true;
            i.tidy = old.kind == Job.Kind.COPY || made ? null : root(old, p);
        }
        return o.items.isEmpty() ? again(old) : add(o);
    }

    /**
     * Two folders of a place turned out to be on different disks. Where the place has a trash of its own, the folder that
     * was picked is tried again as a whole, because its files may not leave it one by one.
     */
    private static Problem whole(Job old, Problem p) {
        if (p.why != Problem.Why.UNSUPPORTED || p.path == null || root(old, p) == null) return p;
        try {
            if (!Ground.keeps(Sources.get(p.source))) return p;
        } catch (IOException e) {
            return p; // The next try says what is wrong with that place.
        }
        for (Order.Item i : old.order.items) {
            if (!old.order.sources.get(i.a).equals(p.source) || !FilePath.isIn(i.from, p.path)) continue;
            return new Problem(p.why, p.source, i.from, old.order.sources.get(i.b), i.target(), p.detail);
        }
        return p;
    }

    private static boolean inside(Problem p, Set<String> paths) {
        for (String up = FilePath.parent(p.path); up != null; up = FilePath.parent(up)) if (paths.contains(p.source + "\n" + up)) return true;
        return false;
    }

    /** The whole job anew. */
    private Job again(Job old) {
        Order o = new Order(old.kind);
        o.sources.addAll(old.order.sources);
        o.items.addAll(old.order.items);
        o.confirmed = old.order.confirmed && !old.quiet(); // Nobody has confirmed what a rule does.
        o.again = old.id;
        return add(o);
    }

    /** The folder that was picked the first time and that this was in, or null if it was picked itself. */
    private static String root(Job old, Problem p) {
        for (Order.Item i : old.order.items) {
            if (!old.order.sources.get(i.a).equals(p.source) || !FilePath.isIn(i.from, p.path)) continue;
            return i.tidy != null ? i.tidy : i.from.equals(p.path) ? null : i.from;
        }
        return null;
    }

    /** What protected the last copy the first time does so again. */
    private static List<Entry.Keeper> keepers(Job old, Problem p, Order o) {
        for (Order.Item i : old.order.items) {
            if (i.keepers == null || !i.from.equals(p.path) || !old.order.sources.get(i.a).equals(p.source)) continue;
            List<Entry.Keeper> all = new ArrayList<>();
            for (Entry.Keeper k : i.keepers) all.add(new Entry.Keeper(o.source(old.order.sources.get(k.source)), k.path, k.size, k.modified));
            return all;
        }
        return null;
    }

    /** Does the rest of a job that was interrupted. */
    public void goOn(Job job) {
        synchronized (this) {
            if (!job.canGoOn()) return;
            job.wanted = job.alive; // Somebody is cleaning up after it at this moment.
        }
        launch(job);
    }

    /** Leaves an interrupted job as it is. What it has done can still be undone. */
    public void leaveIt(Job job) {
        synchronized (this) {
            if (job.plainState() != Job.State.INTERRUPTED) return;
            if (!job.alive) takeTurn(job);
        }
        thread("thorfiles-leave-" + job.id, () -> tidyUp(job, true)).start();
    }

    private Job add(Job.Kind kind, List<Way> ways) {
        return add(order(kind, ways));
    }

    private static boolean secret(Order o) {
        for (String id : o.sources) {
            try {
                if (Ground.secret(Sources.get(id))) return true;
            } catch (IOException e) {
                return true; // A place that nobody knows any more could have been a private one.
            }
        }
        return false;
    }

    private static Order order(Job.Kind kind, List<Way> ways) {
        Order o = new Order(kind);
        for (Way p : ways) o.add(p);
        return o;
    }

    private Job add(Order o) {
        Job job, old;
        boolean secret = secret(o);
        synchronized (this) {
            lastId = Math.max(lastId + 1, System.currentTimeMillis());
            job = new Job(lastId, o, secret, this);
            jobs.add(job);
            old = job(o.again != 0 ? o.again : o.undoes);
        }
        if (old != null) {
            if (o.again != 0) old.retriedBy(job.id);
            else old.undoneBy(job.id);
            tell(old);
        }
        launch(job);
        return job;
    }

    // What there is to show

    /** All jobs that are running, waiting or can be undone, from the newest to the oldest. */
    public synchronized List<Job> jobs() {
        List<Job> all = new ArrayList<>(jobs);
        Collections.reverse(all);
        return all;
    }

    public synchronized Job job(long id) {
        for (Job j : jobs) if (j.id == id) return j;
        return null;
    }

    /** The one that this job tries again or takes back, or null. */
    private Job before(Job job) {
        return job(job.order.again != 0 ? job.order.again : job.order.undoes);
    }

    private History history(Job job) throws IOException {
        History h = History.of(job);
        for (Job j = before(job); j != null; j = before(j)) h.after(job, j);
        return h;
    }

    /** What the undo button takes back: the last thing that the user did and didn't take back yet. Null: nothing. */
    public Job undoable() {
        for (Job j : jobs()) {
            if (!j.quiet() && (j.kind != Job.Kind.UNDO || j.redo()) && j.canUndo()) return j;
        }
        return null;
    }

    /** The undo that can be taken back: only while nothing else was done after it. */
    public Job redoable() {
        for (Job j : jobs()) {
            boolean undo = j.kind == Job.Kind.UNDO;
            if (j.quiet() || !j.effects() && j.state().ended() || undo && (j.redo() || j.undone())) continue;
            return undo && j.canUndo() ? j : null;
        }
        return null;
    }

    /** What became of one item of a job. */
    public static final class Result {
        public final String source, path;
        /** Whether anything happened to it. */
        public boolean done;
        /**
         * A place went away in the middle of it. Nobody knows yet where it is, and it can be whole at both ends. What
         * cleans up once the place is back leaves it at one of them, see {@link #tidy}.
         */
        public boolean open;
        /** Where it is now. Null if it was left where it was, and if only its place knows where it put it. */
        public String toSource, to;
        /** What its place calls it in its own trash. Null if it isn't there, or if only the place can bring it back. */
        public String note;
        /** What went wrong with it or with something in it, or what there is to say. Null if all is well, or if a conflict kept it where it was. */
        public Problem.Why why;
        public String detail;

        Result(String source, String path) {
            this.source = source;
            this.path = path;
        }
    }

    /** What became of each item, in the order in which they were given. */
    public List<Result> results(Job job) throws IOException {
        List<Result> all = new ArrayList<>();
        Map<String, Result> by = new HashMap<>();
        for (Order.Item i : job.order.items) {
            Result r = new Result(i.from == null ? null : job.order.sources.get(i.a), i.from);
            all.add(r);
            by.put(i.from == null ? i.b + i.to : i.a + i.from, r);
        }
        Map<Integer, Result> entries = new HashMap<>();
        History history = new History();
        job.log.read(r -> {
            history.add(r);
            if (r.type == Record.Type.VOID && entries.containsKey(r.entry)) {
                Result of = entries.get(r.entry);
                of.done = false;
                of.to = of.toSource = of.note = null;
            }
            Result of = by.get(r.from == null ? r.b + r.to : r.a + r.from);
            if (of == null) return;
            if (r.entry >= 0) entries.put(r.entry, of);
            boolean trashed = r.type == Record.Type.TRASHED && r.code != Record.OLD, there = r.type == Record.Type.WROTE || r.type == Record.Type.MADE
                    || r.type == Record.Type.MOVED && r.code == Record.ITEM || r.type == Record.Type.RESTORED && r.text != null;
            of.done |= there || trashed || r.type == Record.Type.REMOVED;
            if (trashed) of.note = r.text;
            if (!there) return;
            of.toSource = job.order.sources.get(r.b);
            of.to = r.to;
        });
        for (History.Open o : history.unfinished()) {
            Result of = o.original != null ? find(by, o.a, o.original) : o.from != null ? find(by, o.a, o.from) : find(by, o.b, o.to);
            if (of == null) continue;
            of.open = true;
            of.done = false;
            of.to = of.toSource = of.note = null;
        }
        List<Problem> whole = new ArrayList<>();
        History.told(job, p -> {
            if (p.path == null) whole.add(p);
            Result of = find(by, job.order.sources.indexOf(p.source), p.path);
            if (of == null || of.why != null && !of.why.note()) return;
            of.why = p.why;
            of.detail = p.detail;
        });
        whole.addAll(job.problems());
        for (Problem p : whole) {
            if (p.path != null || p.why.note()) continue;
            for (Result r : all) {
                if (r.done || r.why != null && !(r.open && r.why.note())) continue;
                r.why = p.why;
                r.detail = p.detail;
            }
        }
        for (Result r : all) {
            if (r.open && (r.why == null || r.why.note())) r.why = Problem.Why.OFFLINE;
            // The closest name that the place takes was taken as well, so it still has neither.
            if (!r.done && r.why == Problem.Why.NEW_NAME) r.why = Problem.Why.EXISTS;
            if (job.kind == Job.Kind.TRASH && r.done && r.to == null && r.note == null && r.why == null) r.why = Problem.Why.OWN_TRASH;
        }
        return all;
    }

    /** The item that is this or that this lies in, or null. */
    private static Result find(Map<String, Result> by, int source, String path) {
        Result r = null;
        for (String p = path; r == null && p != null; p = FilePath.parent(p)) r = by.get(source + p);
        return r;
    }

    // What the rest of the app tells the engine

    /** A card or a server may be back. Jobs that wait for one look at once. */
    public void poke() {
        synchronized (this) {
            pokes++;
        }
        for (Job j : jobs()) {
            if (j.plainState() == Job.State.OFFLINE) j.halt.wake();
            tidyAgain(j);
        }
    }

    /** Cleans up after a job if a place may have come back since the last try. */
    private void tidyAgain(Job job) {
        synchronized (this) {
            if (!job.untidy || job.alive || job.poked == pokes) return;
            takeTurn(job);
        }
        thread("thorfiles-tidy-" + job.id, () -> tidyUp(job, false)).start();
    }

    /**
     * Drops everything that is known about work with this file or with anything in this folder, for example because it
     * went into the vault. That work can't be undone any more.
     */
    public void forget(String source, String path) {
        forget(source, path, null);
    }

    private void forget(String source, String path, Job except) {
        List<Job> gone = new ArrayList<>();
        synchronized (this) {
            for (Job j : jobs) {
                if (j == except || !j.claims.meets(source, path)) continue;
                j.forget = true;
                if (!j.alive) gone.add(j);
            }
        }
        for (Job j : gone) drop(j);
    }

    /** Takes a finished job out of the list. It can't be undone any more. */
    public void forget(Job job) {
        synchronized (this) {
            job.forget = true;
            if (job.alive) return;
        }
        drop(job);
    }

    private void drop(Job job) {
        synchronized (this) {
            jobs.remove(job);
        }
        synchronized (job.lock) {
            job.log.close();
            if (job.home != null) SmallFile.delete(job.home);
        }
        tell(job);
    }

    // What the jobs tell

    private void tell(Consumer<Listener> what) {
        for (Listener l : listeners) what.accept(l);
    }

    void tell(Job job) {
        tell(l -> l.job(job));
    }

    void changed(FileSource s, String folder) {
        news.changed(s.id(), folder);
    }

    void moved(FileSource a, String from, FileSource b, String to) {
        tell(l -> l.moved(a.id(), from, b.id(), to));
    }

    void gone(FileSource s, String path) {
        tell(l -> l.gone(s.id(), path));
    }

    /** The job itself may still have something to say. It knows that nothing of it may be written down. */
    void vanished(Job job, FileSource s, String path) {
        forget(s.id(), path, job);
        tell(l -> l.vanished(s.id(), path));
    }

    /** Counts the unfinished files that jobs have in a folder at this moment. */
    void writing(FileSource s, String folder, int more) {
        synchronized (writing) {
            writing.merge(s.id() + "\n" + folder, more, (a, b) -> a + b == 0 ? null : a + b);
        }
    }

    boolean writes(FileSource s, String folder) {
        synchronized (writing) {
            return writing.containsKey(s.id() + "\n" + folder);
        }
    }

    // Whose turn it is

    synchronized void wake() {
        notifyAll();
    }

    private void pause() throws StoppedException {
        try {
            wait();
        } catch (InterruptedException e) {
            throw new StoppedException();
        }
    }

    /** Waits for the earlier jobs that work on the same files. */
    private synchronized void queue(Job job) throws StoppedException {
        Job outer = job.order.outer;
        try {
            while (true) {
                if (job.halt.stopped()) throw new StoppedException();
                if (loaded && !behind(job)) return;
                if (outer != null && !outer.idle) {
                    outer.idle = true;
                    notifyAll();
                }
                pause();
            }
        } finally {
            job.queued = false;
            if (outer != null) outer.idle = false;
        }
    }

    /**
     * Whether others have to be done with the same files first. A job that was asked for by the work of another one comes
     * before all that still wait, because that work has its turn now.
     */
    private boolean behind(Job job) {
        Job outer = job.order.outer;
        for (Job j : jobs) {
            if (j == job || j == outer || !j.alive || !j.claims.meets(job.claims)) continue;
            if (j.turn < job.turn || outer != null && !j.queued) return true;
        }
        return false;
    }

    /** Waits until this job may send bytes. Jobs that only change names don't wait. */
    void enter(Job job) throws StoppedException {
        if (!job.lane) return;
        synchronized (this) {
            waiting.add(job);
        }
        try {
            for (boolean told = false; !entered(job, told); told = true) if (!told) job.state(Job.State.WAITING);
        } finally {
            synchronized (this) {
                waiting.remove(job);
                notifyAll();
            }
        }
        job.state(Job.State.RUNNING);
    }

    private synchronized boolean entered(Job job, boolean wait) throws StoppedException {
        if (job.halt.stopped()) throw new StoppedException();
        if (mayEnter(job)) return lanes.add(job);
        if (wait) pause();
        return false;
    }

    /** A paused job doesn't keep the others from running, and neither does one that waits for them. */
    private boolean mayEnter(Job job) {
        if (job.now) return true;
        int busy = 0;
        for (Job j : lanes) if (!j.halt.paused() && !j.idle) busy++;
        if (busy >= options.transfers) return false;
        for (Job j : waiting) if (j.turn < job.turn && !j.halt.paused()) return false;
        return !job.halt.paused();
    }

    synchronized void exit(Job job) {
        if (lanes.remove(job)) notifyAll();
    }

    // The life of a job

    private static Thread thread(String name, Runnable r) {
        // Folders can lie a thousand deep.
        Thread t = new Thread(null, r, name, 8 << 20);
        t.setDaemon(true);
        return t;
    }

    private void launch(Job job) {
        synchronized (this) {
            if (job.alive) return;
            takeTurn(job);
            job.queued = true;
            job.wanted = false;
            job.plainState(Job.State.QUEUED);
        }
        tell(job);
        thread("thorfiles-job-" + job.id, () -> live(job)).start();
    }

    private void takeTurn(Job job) {
        Job outer = job.order.outer;
        job.alive = true;
        job.turn = outer != null && outer.alive ? outer.turn : ++turns;
    }

    /**
     * The thread is done with the job. If a place came back meanwhile, or the user wants it to go on, the next thread
     * takes over at once, so that nobody sees a job that looks finished and isn't.
     */
    private void leave(Job job, Job.State state) {
        job.log.close();
        Runnable next = null;
        synchronized (this) {
            job.alive = false;
            job.plainState(state);
            if (job.untidy && job.poked != pokes) {
                next = () -> tidyUp(job, false);
            } else if (job.wanted && job.canGoOn()) {
                job.wanted = false;
                job.plainState(Job.State.QUEUED);
                next = () -> live(job);
            }
            if (next != null) takeTurn(job);
            notifyAll();
        }
        tell(job);
        if (next != null) thread("thorfiles-job-" + job.id, next).start();
        else if (job.forget || nothing(job, state)) drop(job);
    }

    private void live(Job job) {
        try {
            queue(job);
        } catch (StoppedException e) {
            // The job itself notices this as well, and cleans up what it may have begun before an interruption.
        }
        Job.State end;
        synchronized (job.lock) {
            end = job.order.work != null ? work(job) : files(job);
        }
        end(job, end);
    }

    private void end(Job job, Job.State end) {
        exit(job);
        news.flush();
        Job old = before(job);
        // An undo that could not do anything leaves the job as it was, and the user can try again.
        if (old != null && job.order.again == 0 && end.ended() && !job.effects() && !complete(end, job)) old.undoneBy(0);
        if (old != null && job.order.again != 0 && nothing(job, end)) old.retriedBy(0);
        if (end.ended() && !nothing(job, end)) {
            try {
                job.writeSummary(end);
                if (job.kind != Job.Kind.UNDO || complete(end, job)) job.plan.drop();
            } catch (IOException e) {
                // At the next start, the log says the same.
            }
        }
        leave(job, end);
        if (old != null) tell(old);
        trim();
    }

    /** Stopped before it did anything, and with nothing to say. Nobody needs to see that in the list. */
    private static boolean nothing(Job job, Job.State end) {
        return end == Job.State.STOPPED && !job.worked && !job.effects() && job.failed() == 0 && job.notes() == 0 && !job.untidy;
    }

    private static boolean complete(Job.State end, Job job) {
        return end == Job.State.DONE && job.failed() == 0;
    }

    /** Forgets the oldest jobs. The trash keeps their files. */
    private void trim() {
        List<Job> old = new ArrayList<>();
        synchronized (this) {
            Set<Long> needed = new HashSet<>();
            for (Job j : jobs) if (!j.plainState().ended()) Collections.addAll(needed, j.order.undoes, j.order.again);
            int loud = 0, quiet = 0, untidy = 0;
            for (int i = jobs.size() - 1; i >= 0; i--) {
                Job j = jobs.get(i);
                if (!j.plainState().ended() || j.alive || needed.contains(j.id)) continue;
                if (j.untidy && ++untidy <= options.remembered) continue; // Some cards never come back.
                if (j.quiet() ? ++quiet > QUIET : ++loud > options.remembered) old.add(j);
            }
        }
        for (Job j : old) drop(j);
    }

    private Job.State files(Job job) {
        keep(job);
        try (Access access = new Access(job.order.sources, options)) {
            job.access(access);
            History history;
            try {
                history = history(job);
            } catch (IOException e) {
                job.problem(Problem.Why.OTHER, 0, null, 0, null, null);
                return Job.State.FAILED;
            }
            Ground ground = new Ground(job, access, history);
            Runner runner = new Runner(job, access, ground, history, this);
            boolean again = history.started();
            runner.broken = job.plan.ready();
            Job.State end;
            try {
                prepare(job, access, ground, history, runner);
                runner.run();
                end = job.failed() > 0 && !history.worked() ? Job.State.FAILED : Job.State.DONE;
            } catch (StoppedException e) {
                job.log.add(new Record(Record.Type.ENDED, -1));
                end = Job.State.STOPPED;
            } catch (Runner.GaveUp e) {
                end = job.quiet() ? Job.State.FAILED : Job.State.INTERRUPTED;
                if (job.quiet()) runner.tell(Problem.Why.OFFLINE, 0, null, 0, null, e.getMessage());
            } catch (IOException | RuntimeException e) {
                // Nothing that one of the items is to blame for, such as a place that isn't known any more.
                end = history.worked() && !job.quiet() ? Job.State.INTERRUPTED : Job.State.FAILED;
                // A job that goes on later starts without it.
                if (end == Job.State.FAILED) runner.tell(Problem.why(e), 0, null, 0, null, Problem.detail(e));
                else job.problem(Problem.why(e), 0, null, 0, null, Problem.detail(e));
            }
            boolean smooth = end == Job.State.DONE && job.failed() == 0 && !again && runner.smooth();
            if (!smooth) tidyUp(job, runner, history, end != Job.State.INTERRUPTED);
            runner.vanished();
            effects(job, history, access);
            return end;
        } catch (IOException e) {
            throw new IllegalStateException(e); // Neither the log nor closing throws.
        } finally {
            job.access(null);
        }
    }

    /** Everything up to the first file that is touched: the plan, the questions, and the place in the queue. */
    private void prepare(Job job, Access access, Ground ground, History history, Runner runner) throws IOException {
        job.halt.rest();
        if (job.plan.ready()) job.plan.count(job.progress);
        while (!job.plan.ready()) {
            job.state(Job.State.COUNTING);
            try {
                plan(job, access, ground, runner);
            } catch (IOException x) {
                runner.solve(x);
            }
        }
        Asker asker = new Asker(job, access, ground, history);
        while (true) {
            try {
                asker.ask();
                break;
            } catch (IOException x) {
                runner.solve(x);
            }
        }
        if (!history.started()) runner.log(new Record(Record.Type.STARTED, -1));
        job.lane = asker.copies() && job.order.outer == null; // The other job has one already.
        enter(job);
        job.state(Job.State.RUNNING);
    }

    private void plan(Job job, Access access, Ground ground, Runner runner) throws IOException {
        try {
            planNow(job, access, ground);
        } catch (SourceException | StoppedException | Problem.Trouble e) {
            throw e;
        } catch (IOException e) {
            if (job.home == null) throw e;
            // The app's own storage is full. That must not keep anybody from making room.
            job.plan = new Plan(null);
            planNow(job, access, ground);
        }
        for (Problem p : job.problems()) runner.log(p);
    }

    private void planNow(Job job, Access access, Ground ground) throws IOException {
        if (job.kind != Job.Kind.UNDO) {
            List<Job> before = new ArrayList<>();
            for (Job j = job(job.order.again); j != null; j = job(j.order.again)) before.add(j);
            new Planner(job, access, ground, before).plan();
            return;
        }
        Job old = before(job);
        if (old == null) throw new Problem.Trouble(Problem.Why.NOT_FOUND);
        synchronized (old.lock) {
            if (job.order.again != 0) {
                Undo.rest(job, old);
                return;
            }
            if (old.state() == Job.State.INTERRUPTED || old.untidy) tidyUp(old, true);
            if (old.untidy) throw new SourceException(SourceException.Kind.OFFLINE, "Not all places can be reached.");
            List<Log> logs = new ArrayList<>();
            List<Job> before = new ArrayList<>();
            // An undo that needed a second try is taken back as a whole.
            for (Job j = old; j != null; j = j.kind == Job.Kind.UNDO ? job(j.order.again) : null) logs.add(j.log);
            if (old.kind != Job.Kind.UNDO) for (Job j = job(old.order.again); j != null; j = job(j.order.again)) if (j.undone()) before.add(j);
            Undo.plan(job, logs, before);
        }
    }

    private void tidyUp(Job job, Runner runner, History history, boolean undo) {
        synchronized (this) {
            job.poked = pokes;
        }
        boolean clean = false;
        try {
            runner.clean(undo);
            runner.unused();
            clean = true;
        } catch (IOException e) {
            // Its place is away. As soon as it is back, poke() comes here again.
        }
        job.untidy = !clean || !history.unfinished().isEmpty();
    }

    /** For a job that nobody works on: after a crash, when a place is back, or when the user leaves an interrupted one. */
    private void tidyUp(Job job, boolean end) {
        Job.State state;
        synchronized (job.lock) {
            synchronized (this) {
                state = job.plainState();
                if (state.active()) return;
                if (!job.alive) takeTurn(job);
            }
            try (Access access = new Access(job.order.sources, options)) {
                History history = history(job);
                Runner runner = new Runner(job, access, new Ground(job, access, history), history, this);
                boolean over = end || job.quiet() || state.ended() || history.ended();
                tidyUp(job, runner, history, over);
                runner.vanished();
                effects(job, history, access);
                // Without its plan, the rest can't be done any more. What was done can still be undone.
                if (!state.ended() && (over || history.started() && !job.plan.ready())) state = Job.State.STOPPED;
                if (state.ended()) {
                    if (!history.ended()) job.log.add(new Record(Record.Type.ENDED, -1));
                    job.writeSummary(state);
                }
            } catch (IOException e) {
                // The next start tries it once more.
            }
        }
        leave(job, state);
    }

    /** What the job has done. What went into a private place for good isn't taken out by an undo. Only its own screen does that. */
    private static void effects(Job job, History history, Access access) {
        boolean undo = history.effects();
        if (undo && job.kind == Job.Kind.MOVE) {
            try {
                for (Order.Item i : job.order.items) undo &= i.a == i.b || !Repair.vanishes(access.get(i.a), access.get(i.b));
            } catch (IOException e) {
                undo = false;
            }
        }
        job.did(history, undo);
    }

    private Job.State work(Job job) {
        job.lane = job.worked = true;
        WITHIN.set(job);
        try (Halt.Call stop = job.halt.call(); Access access = new Access(job.order.sources, options)) {
            for (int i = 0; i < access.count(); i++) access.get(i);
            job.access(access);
            keep(job);
            enter(job);
            job.progress.phase(Progress.Phase.WORKING);
            job.order.work.run(new Report(job, stop));
            return Job.State.DONE;
        } catch (IOException | RuntimeException e) {
            if (e instanceof StoppedException || job.halt.stopped()) return Job.State.STOPPED;
            job.problem(new Problem(Problem.why(e), null, null, null, null, Problem.detail(e)));
            return Job.State.FAILED;
        } finally {
            job.access(null);
        }
    }

    private final class Report implements Errand.Report {
        private final Job job;
        private final Stop stop;

        Report(Job job, Stop stop) {
            this.job = job;
            this.stop = stop;
        }

        @Override
        public Stop stop() {
            return stop;
        }

        @Override
        public void rest() throws IOException {
            job.halt.rest();
        }

        @Override
        public void total(int items, long bytes) {
            job.progress.total(items, bytes, 0);
        }

        @Override
        public void begin(String path, long size) {
            job.progress.begin(path, size);
        }

        @Override
        public void moved(long bytes) {
            job.progress.add(bytes);
        }

        @Override
        public void done(int items) {
            job.progress.done(items, 0, 0);
        }

        @Override
        public void problem(Problem.Why why, String source, String path, String detail) {
            job.problem(new Problem(why, source, path, null, null, detail));
        }

        @Override
        public void changed(String source, String folder) {
            news.changed(source, folder);
        }

        @Override
        public Choice ask(Question question) throws IOException {
            exit(job);
            Choice c = job.ask(question).choice;
            enter(job);
            return c;
        }
    }

    // After a start

    /** Gives the job a folder of its own, unless nothing of it may be written down or there is no room for that. */
    private void keep(Job job) {
        if (home == null || job.home != null || job.secret()) return;
        File folder = new File(new File(home, JOBS), String.valueOf(job.id));
        try {
            if (!folder.mkdirs()) return;
            job.order.write(new File(folder, REQUEST));
            job.keepIn(folder);
        } catch (IOException e) {
            SmallFile.delete(folder);
        }
    }

    private void load() {
        List<Job> old = new ArrayList<>(), open = new ArrayList<>();
        long last = 0;
        File[] all = new File(home, JOBS).listFiles();
        if (all != null) {
            Arrays.sort(all, Comparator.comparing(File::getName));
            for (File folder : all) {
                try {
                    last = Math.max(last, Long.parseLong(folder.getName()));
                    Job job = new Job(Long.parseLong(folder.getName()), Order.read(new File(folder, REQUEST)), false, this);
                    job.keepIn(folder);
                    if (job.summed()) job.read();
                    else open.add(job);
                    old.add(job);
                } catch (IOException | RuntimeException e) {
                    // Cut off before its request was complete, and with that before its first step. Anything else stays, because
                    // a later version may be able to read it.
                    if (!new File(folder, REQUEST).exists()) SmallFile.delete(folder);
                }
            }
        }
        for (Job j : open) j.plainState(Job.State.INTERRUPTED);
        for (Job j : old) {
            Job.State state = j.plainState();
            boolean counts = j.effects() || !state.ended() || complete(state, j);
            for (Job k : old) {
                if (k.id == j.order.again) k.retriedBy(j.id);
                else if (k.id == j.order.undoes && j.order.again == 0 && counts) k.undoneBy(j.id);
            }
        }
        for (Job j : old) if (j.untidy) open.add(j);
        synchronized (this) {
            jobs.addAll(old);
            jobs.sort(Comparator.comparingLong(j -> j.id));
            lastId = Math.max(lastId, last);
            // New jobs with the same files wait until these are cleaned up. All others can begin.
            for (Job j : open) takeTurn(j);
            loaded = true;
            notifyAll();
        }
        for (Job j : old) tell(j);
        for (Job j : open) thread("thorfiles-tidy-" + j.id, () -> tidyUp(j, false)).start();
    }
}
