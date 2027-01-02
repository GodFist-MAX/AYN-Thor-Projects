package dev.thorfiles.rules;

import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;
import dev.thorfiles.rules.Run.Entry;
import dev.thorfiles.rules.Run.Entry.State;
import dev.thorfiles.ui.Texts;

import java.io.Closeable;
import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Runs rules, one at a time, and takes back what they did. The app's queue does all that changes files. */
final class Runner {
    /** So many files go together, unless they are big. */
    private static final int GROUP = 50;
    private static final long BIG = 50_000_000;
    private static final long HOUR = 3_600_000;
    /** Half of the time that Android gives an app in the background. */
    private static final long LONG = 5 * 60_000;
    private static final String LOST = "The run ended while this file was on its way.";

    private final Store store;
    private final Supplier<Jobs> jobs;
    private final LongSupplier clock;
    private final BooleanSupplier sees;
    private final ReentrantLock one = new ReentrantLock(true);

    /** Sees: whether Android lets the app see all files of the device now. */
    Runner(Store store, Supplier<Jobs> jobs, LongSupplier clock, BooleanSupplier sees) {
        this.store = store;
        this.jobs = jobs;
        this.clock = clock;
        this.sees = sees;
    }

    // Before it runs

    /** What is missing in a rule or can't work, in one sentence. Null if it is fine. */
    static String wrong(Rule r) {
        if (r.from.isEmpty()) return "Choose the folder that it looks in.";
        if (r.act == Rule.Act.SORT && r.by == Rule.By.NOTHING) return "Choose what the subfolders are named after.";
        if (r.act != Rule.Act.SORT && r.to.isEmpty()) return "Choose the folder that files go to.";
        if (r.from.equals(r.to) && r.by == Rule.By.NOTHING && !r.deep) return "All files are in that folder already. Choose another one, or subfolders.";
        if (r.most >= 0 && r.least > r.most) return "No file has " + Texts.size(r.least) + " or more and " + Texts.size(r.most) + " or less.";
        if (r.when.kind == Schedule.Kind.TIME && r.when.days.isEmpty()) return "Choose at least one day of the week.";
        try {
            for (String spot : Arrays.asList(r.from, r.target())) {
                FileSource s = Sources.get(Saved.source(spot));
                if (s.can().contains(Can.PRIVATE)) return "Rules leave alone what is private.";
                if (s.inside() != null) return "Rules can't look into archives.";
                if (!s.can().contains(Can.WRITE) && (r.moves() || !spot.equals(r.from))) return "Nothing can be changed in “" + s.name() + "”.";
            }
            // The accounts of the cloud or the shares of a server: each of them is a volume, and nothing can lie beside them.
            FileSource to = Sources.get(Saved.source(r.target()));
            if (Saved.path(r.target()).equals("/") && !to.volume("/a").equals("/")) return "“" + to.name() + "” only lists places. Choose a folder in one of them.";
            // A server is only asked once a file is about to go there, see Planner.
            if (!to.can().contains(Can.FAR) && isVault(to, r.target())) return Vaults.refuses(r.target());
        } catch (IOException e) {
            return e.getMessage();
        }
        return null;
    }

    private static boolean isVault(FileSource s, String spot) {
        try {
            return Vaults.holds(s, Saved.path(spot), Stop.NEVER);
        } catch (IOException e) {
            // Whoever works with the place hears what is the matter with it.
            return false;
        }
    }

    /** The other rules that would send files round in a circle with this one, if it ran by itself. Otherwise null. */
    List<Rule> circle(Rule r) throws IOException {
        List<Rule> way = r.runs() ? Circle.find(r, store.rules()) : null;
        return way == null ? null : way.subList(1, way.size());
    }

    /** Why it can't be stored like this, also because of the other rules. Null if it is fine. */
    String no(Rule r) throws IOException {
        String wrong = wrong(r);
        List<Rule> circle = wrong == null ? circle(r) : null;
        return circle == null ? wrong : Words.circle(r, circle);
    }

    /** The places of a rule, each held for as long as something works with it. */
    private static final class Ends implements Closeable {
        private final Map<String, FileSource> held = new HashMap<>();
        private final List<Closeable> busy = new ArrayList<>();

        FileSource source(String spot) throws IOException {
            String id = Saved.source(spot);
            FileSource s = held.get(id);
            if (s == null) {
                held.put(id, s = Sources.hold(id));
                busy.add(s.busy());
            }
            return s;
        }

        Spot spot(String saved) throws IOException {
            return new Spot(source(saved), Saved.path(saved));
        }

        @Override
        public void close() {
            for (Closeable b : busy) {
                try {
                    b.close();
                } catch (IOException e) {
                    // It only kept the source from locking itself.
                }
            }
            for (FileSource s : held.values()) Sources.release(s);
        }
    }

    /** Asked: the user wants to know. Then the target may have got a trash since it refused a copy. */
    private Plan plan(Rule r, Ends ends, boolean asked, Planner.Looking looking, Stop stop) throws IOException {
        String wrong = wrong(r);
        if (wrong != null) throw new SourceException(Kind.UNSUPPORTED, wrong);
        FileSource from = ends.source(r.from), to = ends.source(r.target());
        // Android would show it some of the files and hide the others.
        if ((from.file("/") != null || to.file("/") != null) && !sees.getAsBoolean()) throw new SourceException(Kind.DENIED, "The app has no permission for all files at the moment.");
        long now = clock.getAsLong();
        Copies copies = store.copies(r);
        boolean trash = (to.can().contains(Can.TRASH) || to.can().contains(Can.MOVE)) && (asked || !copies.refuses(to.id(), now));
        return new Planner(store.rules(), store::seen, now, ZoneId.systemDefault()).plan(r, from, to, copies, trash, looking, stop);
    }

    /** What the rule would do now. It doesn't have to be stored yet. */
    Plan plan(Rule r, Planner.Looking looking, Stop stop) throws IOException {
        try (Ends ends = new Ends()) {
            return plan(r, ends, true, looking, stop);
        }
    }

    // Running

    private void begin(Stop stop) throws StoppedException {
        try {
            while (!one.tryLock(100, TimeUnit.MILLISECONDS)) stop.check();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        }
    }

    /** Takes the files that the preview has shown, and no others. Returns null if there were none. */
    Run run(Rule r, Plan shown, Jobs.Progress p, Stop stop) throws IOException {
        return run(r, shown, true, p, stop);
    }

    /** At its time. Returns null if nothing went. */
    Run run(String id, Stop stop) throws IOException {
        Rule r = store.rule(id);
        Run run = r == null ? null : run(r, null, false, new Part(null, 0, 0), stop);
        return run == null || run.done == 0 ? null : run;
    }

    private Run run(Rule r, Plan plan, boolean byHand, Jobs.Progress p, Stop stop) throws IOException {
        begin(stop);
        try {
            Health health = store.health(r.id);
            long start = health.last = clock.getAsLong();
            // If the app ends in the middle of it, it goes on a little later. Not at once, because it may have been the reason.
            health.retry = start + HOUR / 4;
            store.health(r.id, health);
            try (Ends ends = new Ends()) {
                List<Rule> circle = byHand ? null : circle(r);
                if (circle != null) throw new SourceException(Kind.UNSUPPORTED, Words.circle(r, circle));
                finish(r, ends, health, stop);
                if (plan == null) plan = plan(r, ends, false, (looked, fit) -> { }, stop);
                Run run = go(r, plan, ends, health, byHand, p, stop);
                health.retry = 0;
                return run;
            } catch (StoppedException e) {
                // Android wants it to end, or somebody has stopped it in the app's list of jobs.
                if (byHand || !stop.stopped()) health.retry = 0;
                if (plan == null && clock.getAsLong() - start > LONG) {
                    health.retry = 0;
                    health.why = "It has more files to look at than Android gives it time for in the background. Choose a smaller folder, or run it yourself.";
                }
                throw e;
            } catch (IOException e) {
                health.why = e.getMessage();
                health.retry = SourceException.kind(e) == Kind.OFFLINE ? start + HOUR : 0;
                throw e;
            } catch (RuntimeException e) {
                health.why = "Something in the app went wrong: " + e;
                health.retry = 0;
                throw e;
            } finally {
                store.health(r.id, health);
            }
        } finally {
            one.unlock();
        }
    }

    private Run go(Rule r, Plan plan, Ends ends, Health health, boolean byHand, Jobs.Progress p, Stop stop) throws IOException {
        FileSource from = ends.source(r.from), to = ends.source(r.target());
        Seen seen = store.seen(r);
        Copies copies = store.copies(r);
        List<Plan.Line> left = new ArrayList<>(), slow = new ArrayList<>();
        for (Plan.Line l : plan.go) {
            // What an earlier run has left half done has been finished since the preview.
            if (!seen.has(from.id(), l.item)) (!byHand && health.isSlow(seen.mark(from.id(), l.item)) ? slow : left).add(l);
        }
        health.slow = "";
        for (Plan.Line l : slow) health.slow += seen.mark(from.id(), l.item) + " ";
        health.stay = plan.stay.size() + slow.size();
        health.ran = health.last;
        tell(health, r, slow, Collections.emptyList(), plan);
        health.done = 0;
        for (FileItem i : plan.there) seen.add(from.id(), i);
        if (left.isEmpty()) {
            seen.save();
            return null;
        }
        Log.Writer log = store.log.start(r, byHand, clock.getAsLong());
        Run run = log.run;
        health.open = run.id;
        store.health(r.id, health);
        try {
            long all = 0, bytes = 0, files = 0, failed = 0;
            Set<String> folders = new HashSet<>();
            for (Plan.Line l : left) all += l.item.size;
            p.total(all, left.size());
            // So many in a row can only mean that something bigger is wrong.
            for (int i = 0, n; i < left.size() && failed < 3 * GROUP; i += n) {
                n = group(left, i);
                List<Plan.Line> now = left.subList(i, i + n);
                long began = clock.getAsLong();
                try {
                    failed = move(r, now, from, to, folders, log, seen, copies, new Part(p, bytes, files), stop) > 0 ? 0 : failed + n;
                } catch (StoppedException e) {
                    // Otherwise it would begin with this file again and again and never get through.
                    if (!byHand && n == 1 && clock.getAsLong() - began > LONG) health.slow += seen.mark(from.id(), now.get(0).item) + " ";
                    throw e;
                }
                if (failed > 0) {
                    // Perhaps one of the two places has gone. Then that is what the user has to know.
                    from.stat("/", stop);
                    to.stat("/", stop);
                }
                for (Plan.Line l : now) bytes += l.item.size;
                files += n;
                p.done(bytes, files);
            }
            return run;
        } catch (StoppedException e) {
            run.why = byHand || !stop.stopped() ? "It was stopped." : "Android gave it no more time. The rest goes on later.";
            throw e;
        } catch (IOException e) {
            run.why = e.getMessage();
            throw e;
        } finally {
            try {
                seen.save();
                copies.save();
                log.close();
            } finally {
                health.open = "";
                for (Entry e : run.entries) {
                    if (e.state == State.STAYED) health.stay++;
                    if (e.isOpen()) health.open = run.id;
                }
                tell(health, r, slow, run.entries, plan);
                run.end = clock.getAsLong();
                // What doesn't work at night doesn't fill the log. The rule itself shows it.
                store.log.store(run, byHand);
                health.done = run.done;
            }
        }
    }

    /** What the rule's line in the list says about files that didn't go. */
    private static void tell(Health health, Rule r, List<Plan.Line> slow, List<Entry> entries, Plan plan) {
        Words.Left left = new Words.Left(r);
        for (Entry e : entries) if (e.state == State.STAYED) left.add(Saved.name(e.from), e.why, !e.instead.isEmpty());
        for (Plan.Line l : plan.stay) if (l.kept) left.add(l.item.name, l.why, l.old != null);
        health.why = (slow.isEmpty() ? "" : Words.slow(slow.get(0).item.name, slow.size()) + " ") + left;
        health.why = health.why.trim();
    }

    /** How many of them go in one step. What takes the place of an older copy goes alone, so that only one place at a time is empty. */
    private static int group(List<Plan.Line> all, int from) {
        int n = 0;
        while (n < GROUP && from + n < all.size() && all.get(from + n).item.size < BIG && all.get(from + n).old == null) n++;
        return Math.max(1, n);
    }

    /** Adds what one group does to what was done before it. */
    private static final class Part implements Jobs.Progress {
        private final Jobs.Progress all;
        private final long bytes, files;

        Part(Jobs.Progress all, long bytes, long files) {
            this.all = all;
            this.bytes = bytes;
            this.files = files;
        }

        @Override
        public void total(long b, long f) {
        }

        @Override
        public void done(long b, long f) {
            if (all != null) all.done(bytes + Math.max(0, b), files + Math.max(0, f));
        }

        @Override
        public void now(String what) {
            if (all != null) all.now(what);
        }
    }

    /** Adds the folders on the way to this one that aren't there yet. */
    private static void missing(FileSource s, String folder, Set<String> known, List<String> missing, Stop stop) throws IOException {
        if (folder == null || !known.add(folder) || s.stat(folder, stop) != null) return;
        missing(s, FilePath.parent(folder), known, missing, stop);
        missing.add(Spot.save(s.id(), folder));
    }

    /** Returns how many of them went. */
    private int move(Rule r, List<Plan.Line> lines, FileSource from, FileSource to, Set<String> folders, Log.Writer log, Seen seen, Copies copies, Jobs.Progress p, Stop stop)
            throws IOException {
        List<Entry> entries = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<Jobs.Step> steps = new ArrayList<>();
        Map<Jobs.Step, Entry> of = new IdentityHashMap<>();
        for (Plan.Line l : lines) {
            Jobs.Step s = new Jobs.Step(new Spot(from, l.item.path), l.item, new Spot(to, l.old == null ? l.target() : FilePath.join(l.folder, l.beside)));
            Entry e = new Entry(s.from.save(), s.to.save(), l.item.size, l.item.modified);
            if (l.old != null) e.instead = Spot.save(to.id(), l.target());
            missing(to, l.folder, folders, missing, stop);
            steps.add(s);
            entries.add(e);
            of.put(s, e);
        }
        log.plan(entries, missing);
        StoppedException stopped = null;
        try {
            for (Jobs.Done d : jobs.get().quietly(steps, r.moves(), r.both, p, stop)) {
                Entry e = of.get(d.step);
                if (e == null) continue;
                e.state = d.at == null ? State.STAYED : State.DONE;
                e.why = d.why == null ? "" : d.why;
                if (d.at != null) e.to = d.at.save();
            }
        } catch (StoppedException e) {
            stopped = e;
        }
        StopSwitch late = new StopSwitch();
        if (stopped != null) soon(late);
        Folders there = new Folders(stopped == null ? stop : late);
        for (Entry e : entries) {
            try {
                if (e.isOpen()) settle(e, r.moves(), from, to, there);
                FileItem now = e.state == State.DONE ? there.find(to, Saved.path(e.to)) : null;
                if (now != null) e.modified = now.modified;
            } catch (IOException x) {
                // What went has the time of the original, as far as anybody knows.
                if (e.state == State.ON_ITS_WAY) e.why = LOST;
            }
            if (e.state == State.DONE && !e.waits()) remember(e, !r.moves(), seen, copies);
        }
        log.tell(entries);
        if (stopped != null) throw stopped;
        int done = 0;
        for (Entry e : entries) {
            if (e.waits()) {
                end(e, new Spot(from, Saved.path(e.from)), new Spot(to, Saved.path(e.to)), new Spot(to, Saved.path(e.instead)), log, copies, stop);
                if (e.state == State.DONE) remember(e, true, seen, copies);
            }
            if (e.state == State.DONE) done++;
        }
        return done;
    }

    /** The next runs have to know this file, and where its copy is. */
    private static void remember(Entry e, boolean copy, Seen seen, Copies copies) {
        String from = Saved.source(e.from), to = Saved.source(e.to);
        FileItem was = FileItem.file(Saved.path(e.from), e.size, e.time);
        seen.add(from, was);
        if (!copy) return;
        long mark = seen.mark(from, was), before = copies.put(from, was.path, mark, to, Saved.path(e.to), e.size, e.modified);
        // If the file goes back to the version whose copy this one has replaced, it is copied again.
        if (before != mark) seen.remove(before);
    }

    /** Puts a new copy in the place of the older one. After a stop there are some seconds left for that, because half of it is worse. */
    private void end(Entry e, Spot original, Spot beside, Spot place, Log.Writer log, Copies copies, Stop stop) throws IOException {
        StopSwitch late = new StopSwitch();
        Runnable end = () -> soon(late);
        stop.onStop(end);
        try {
            new Exchange(jobs.get(), copies, clock.getAsLong()).end(e, original, beside, place, late);
        } catch (StoppedException x) {
            throw x;
        } catch (IOException x) {
            if (Planner.isAway(x)) throw x;
            e.why = x.getMessage();
        } finally {
            stop.forget(end);
            log.tell(Collections.singletonList(e));
        }
    }

    /** The last run ended before all files were where they belong, or the app did. Does what is left and writes down the rest. */
    private void finish(Rule r, Ends ends, Health health, Stop stop) throws IOException {
        Run run = health.open.isEmpty() ? null : store.log.read(health.open);
        if (run != null) {
            Seen seen = store.seen(r);
            Copies copies = store.copies(r);
            Folders there = new Folders(stop);
            try (Log.Writer log = store.log.more(run)) {
                for (Entry e : run.entries) {
                    // If somebody has given the rule other places since then, the old ones may not even be there any more.
                    if (!Saved.source(e.from).equals(Saved.source(r.from)) || !Saved.source(e.to).equals(Saved.source(r.target()))) continue;
                    Spot from = ends.spot(e.from), to = ends.spot(e.to);
                    if (e.isOpen()) {
                        try {
                            settle(e, run.act != Rule.Act.COPY, from.source, to.source, there);
                        } catch (StoppedException x) {
                            throw x;
                        } catch (IOException x) {
                            if (Planner.isAway(x)) throw x;
                            e.why = LOST + " " + x.getMessage();
                        }
                        log.tell(Collections.singletonList(e));
                    }
                    if (e.waits()) end(e, from, to, ends.spot(e.instead), log, copies, stop);
                    // With another target it is another rule, which hasn't taken the file yet.
                    if (e.state == State.DONE && run.act == r.act && Saved.isIn(r.target(), e.to)) remember(e, !r.moves(), seen, copies);
                }
            } finally {
                seen.save();
                copies.save();
                store.log.store(run, run.byHand);
            }
        }
        // What didn't work now won't work the next time either.
        health.open = "";
    }

    /** Nobody has said what became of this file, so it looks where it is. */
    private static void settle(Entry e, boolean moved, FileSource from, FileSource to, Folders there) throws IOException {
        if (e.state == State.DONE) return;
        FileItem now = there.find(to, Saved.path(e.to));
        if (e.state == State.STAYED) {
            // When a connection breaks at the very end, the copy can be there although nobody has heard of it.
            if (now != null && Planner.same(now, e.size, e.time)) e.state = State.DONE;
            else e.to = e.instead;
            return;
        }
        FileItem old = there.find(from, Saved.path(e.from));
        // A file that is still at its old place hasn't moved. And something else with its size isn't a copy of it.
        boolean ours = moved ? old == null : !to.can().contains(Can.SET_TIME) || Math.abs(now == null ? 0 : now.modified - e.time) <= 2000;
        if (now != null && now.size == e.size && ours) {
            e.state = State.DONE;
            e.modified = now.modified;
        } else if (old != null) {
            e.state = State.STAYED;
            e.why = "The run ended before its turn.";
            if (!e.instead.isEmpty()) e.to = e.instead;
        } else {
            e.why = LOST;
        }
    }

    /** After a stop, there are some seconds to look at what has happened. */
    private static void soon(StopSwitch s) {
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(5000);
            } catch (InterruptedException e) {
                return;
            }
            s.stop();
        }, "thorfiles-rules-stop");
        t.setDaemon(true);
        t.start();
    }

    /** What is where files went to. A folder that many of them went to is read once as a whole. */
    private static final class Folders {
        private final Map<String, Integer> asked = new HashMap<>();
        private final Map<String, Map<String, FileItem>> read = new HashMap<>();
        private final Stop stop;

        Folders(Stop stop) {
            this.stop = stop;
        }

        FileItem find(FileSource s, String path) throws IOException {
            String folder = FilePath.parent(path), key = Spot.save(s.id(), folder);
            Map<String, FileItem> in = read.get(key);
            if (in == null) {
                if (asked.merge(key, 1, Integer::sum) < 4) return s.stat(path, stop);
                Map<String, FileItem> found = new HashMap<>();
                try {
                    s.list(folder, i -> found.put(i.name, i), stop);
                } catch (SourceException e) {
                    if (e.kind != Kind.NOT_FOUND) throw e;
                }
                read.put(key, in = found);
            }
            return in.get(FilePath.name(path));
        }
    }

    // Taking back

    /**
     * Sends back what a run has moved, or puts its copies into the trash and brings back the older ones that they have
     * replaced. What has changed since then stays where it is, and the rule doesn't take the files again that are back.
     */
    Run undo(String id, Jobs.Progress p, Stop stop) throws IOException {
        begin(stop);
        try (Ends ends = new Ends()) {
            Run run = store.log.read(id);
            if (run == null) throw new SourceException(Kind.NOT_FOUND, "This run isn't in the log any more.");
            List<Entry> all = new ArrayList<>();
            long total = 0, bytes = 0, files = 0;
            for (Entry e : run.entries) {
                if (e.state == State.STAYED || e.state == State.BACK && e.trashed.isEmpty()) continue;
                all.add(0, e);
                total += e.size;
            }
            p.total(total, all.size());
            Rule r = store.rule(run.rule);
            Seen seen = r == null ? null : store.seen(r);
            Copies copies = r == null ? null : store.copies(r);
            try (Log.Writer log = store.log.more(run)) {
                for (int i = 0; i < all.size(); i += GROUP) {
                    stop.check();
                    List<Entry> now = all.subList(i, Math.min(all.size(), i + GROUP));
                    try {
                        back(now, run.act != Rule.Act.COPY, ends, seen, copies, new Part(p, bytes, files), stop);
                    } finally {
                        log.tell(now);
                    }
                    for (Entry e : now) bytes += e.size;
                    files += now.size();
                    p.done(bytes, files);
                }
                for (int i = run.made.size() - 1; i >= 0; i--) tidy(ends.spot(run.made.get(i)), stop);
            } finally {
                try {
                    if (seen != null) seen.save();
                    if (copies != null) copies.save();
                } finally {
                    store.log.store(run, true);
                    store.changed();
                }
            }
            return run;
        } finally {
            one.unlock();
        }
    }

    /** A folder that the rule has made and that is empty now goes as well. */
    private static void tidy(Spot folder, Stop stop) throws StoppedException {
        try {
            FileItem there = folder.source.stat(folder.path, stop);
            boolean[] any = {there == null || !there.folder};
            if (!any[0]) folder.source.list(folder.path, i -> any[0] = true, stop);
            if (any[0]) return;
            folder.source.delete(folder.path, stop);
            Events.changed(folder.source.id(), FilePath.parent(folder.path));
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            // An empty folder is left behind, which costs nothing.
        }
    }

    private void back(List<Entry> entries, boolean moved, Ends ends, Seen seen, Copies copies, Jobs.Progress p, Stop stop) throws IOException {
        List<Entry> older = new ArrayList<>();
        List<Jobs.Step> steps = new ArrayList<>();
        Map<Jobs.Step, Entry> of = new IdentityHashMap<>();
        Folders there = new Folders(stop);
        for (Entry e : entries) {
            Spot at = ends.spot(e.to), old = ends.spot(e.from);
            if (e.state == State.ON_ITS_WAY) settle(e, moved, old.source, at.source, there);
            if (e.state == State.BACK) older.add(e);
            if (e.state != State.DONE) continue;
            FileItem now = there.find(at.source, at.path), before = there.find(old.source, old.path);
            // The original of a copy has to be the same version, or the copy is the only one that is left.
            boolean here = before != null && before.size == e.size && (moved || Math.abs(before.modified - e.time) <= 2000);
            e.why = "";
            // The app may have ended before it could write this down. So the files that are back are marked here as well.
            if (seen != null && here && (now == null || !moved)) seen.add(old.source.id(), before);
            if (now == null && (moved ? here : !e.trashed.isEmpty())) {
                e.state = State.BACK;
                older.add(e);
            } else if (now == null) e.why = "It isn't there any more.";
            else if (now.size != e.size || Math.abs(now.modified - e.modified) > 2000) e.why = "It has changed since then.";
            else if (!moved && !here) e.why = "The original has changed or gone, so this copy stays.";
            else {
                Jobs.Step s = new Jobs.Step(at, now, moved ? old : null);
                steps.add(s);
                of.put(s, e);
            }
        }
        Folders after = new Folders(stop);
        for (Jobs.Done d : steps.isEmpty() ? Collections.<Jobs.Done>emptyList() : jobs.get().quietly(steps, true, true, p, stop)) {
            Entry e = of.get(d.step);
            if (e == null) continue;
            e.why = d.why == null ? "" : d.why;
            // For a file that went into the trash there can be something to say as well.
            if (d.at == null && d.why != null && (moved || after.find(d.step.from.source, d.step.from.path) != null)) continue;
            e.state = State.BACK;
            older.add(e);
            FileItem now = seen == null || !moved || d.at == null ? null : after.find(d.at.source, d.at.path);
            if (now != null) seen.add(d.at.source.id(), now);
        }
        for (Entry e : older) if (!e.instead.isEmpty()) bringBack(e, ends.spot(e.instead), copies, stop);
    }

    /** The new copy has gone, so the one from before gets its place back. */
    private void bringBack(Entry e, Spot place, Copies copies, Stop stop) throws IOException {
        if (e.trashed.isEmpty()) {
            // Only the place's own app can do it, or the app has ended before it could write down how.
            if (place.source.stat(place.path, stop) == null) e.why = "The copy from before is still in the trash.";
            return;
        }
        try {
            jobs.get().restore(e.trashed, stop);
            e.trashed = e.why = "";
            FileItem back = place.source.stat(place.path, stop);
            if (copies != null && back != null) copies.put(Saved.source(e.from), Saved.path(e.from), 0, place.source.id(), place.path, back.size, back.modified);
        } catch (SourceException x) {
            if (Planner.isAway(x)) throw x;
            boolean gone = x.kind == Kind.NOT_FOUND;
            e.why = gone ? "The copy from before isn't in the trash any more." : "The copy from before is still in the trash." + (x.kind == Kind.UNSUPPORTED ? "" : " " + x.getMessage());
            if (gone) e.trashed = "";
        }
    }

    /** The file or folder went to a private place, so nothing says any more that it was here. Waits for a rule that runs. */
    void forget(String source, String path) throws IOException {
        one.lock();
        try {
            String spot = Spot.save(source, path);
            store.log.forget(spot);
            for (Rule r : store.rules()) {
                boolean from = Saved.isIn(spot, r.from), to = Saved.isIn(spot, r.to);
                if (!from && !to) continue;
                if (from) r.from = "";
                if (to) r.to = "";
                r.on = false;
                store.save(r);
            }
        } finally {
            one.unlock();
        }
        store.changed();
    }
}
