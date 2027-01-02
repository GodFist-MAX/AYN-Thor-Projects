package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plans how to take back what a job has done: its log from the end to the start, each step turned around. */
final class Undo {
    private final Job job;
    private final Plan.Writer out;
    /** Steps that were taken back already, and copies whose original was deleted, went to the trash of its place, or went there in its folder. */
    private final BitSet voided = new BitSet(), gone = new BitSet(), carried = new BitSet(), given = new BitSet();
    /** The folders that went to the trash of their place as a whole, or came back from there. */
    private final Set<String> roots;
    /** What an earlier try has made and could not take back, because this one had put something into it. */
    private final Set<String> made;
    /** All folders that something was copied from, by the folder that it went to. */
    private final Map<String, Record> folders;
    /** The entry after the last folder that goes as a whole again. */
    private int next;
    /** The times of folders come last, because everything that goes into a folder changes its time. */
    private final List<Entry> times;

    private Undo(Job job, Plan.Writer out, List<Entry> times, Set<String> roots, Map<String, Record> folders, Set<String> made) {
        this.job = job;
        this.out = out;
        this.times = times;
        this.roots = roots;
        this.folders = folders;
        this.made = made;
    }

    /** The logs belong together, from the newest to the oldest. "before" are earlier tries that were taken back already. */
    static void plan(Job job, List<Log> done, List<Job> before) throws IOException {
        job.progress.phase(Progress.Phase.COUNTING);
        job.progress.total(0, 0, 0);
        job.clearProblems();
        List<Entry> times = new ArrayList<>();
        Set<String> roots = new HashSet<>(), made = new HashSet<>();
        Map<String, Record> folders = new LinkedHashMap<>();
        for (Job j : before) j.log.read(r -> {
            if (r.type == Record.Type.MADE && r.code == 1) made.add(j.order.sources.get(r.b) + "\n" + r.to);
        });
        try (Plan.Writer w = job.plan.new Writer()) {
            Undo u = null;
            if (done.size() > 1) for (int i = done.size() - 1; i >= 0; i--) done.get(i).read(new Undo(job, w, times, roots, folders, made)::first);
            for (Log l : done) {
                u = new Undo(job, w, times, roots, folders, made);
                l.readBack(u::first, u::turn);
            }
            for (Entry e : times) u.add(e);
            w.finish();
        }
    }

    private void add(Entry e) throws IOException {
        job.halt.rest();
        out.add(e);
        job.progress.counted(1, e.bytes(), e.checked());
    }

    private void first(Record r) {
        if (r.type == Record.Type.MADE && r.from != null) folders.put(r.b + r.to, r);
        if (r.code != Record.GIVEN) return;
        if (r.type == Record.Type.TRASHED) roots.add(r.a + r.from);
        if (r.type == Record.Type.RESTORED) roots.add(r.b + r.to);
    }

    private void folder(Entry make, long modified) throws IOException {
        add(make);
        Entry t = new Entry(Entry.Act.TIME).to(make.b, make.to);
        t.modified = modified;
        times.add(t);
    }

    private boolean given(int source, String path) {
        for (String p = path; p != null; p = FilePath.parent(p)) if (roots.contains(source + p)) return true;
        return false;
    }

    private void turn(Record r) throws IOException {
        if (r.type == Record.Type.VOID) voided.set(r.entry);
        if (r.entry >= 0 && voided.get(r.entry)) return;
        switch (r.type) {
            case GONE:
                if (r.text == null) {
                    gone.set(r.entry);
                    break;
                }
                carried.set(r.entry);
                add(back(new Entry(Entry.Act.RESTORE).to(r.a, r.from).code(Record.CARRIED), r));
                break;
            case CHECKED:
                if ((r.code & Record.EARLIER) == 0) given.set(r.entry);
                else if (given(r.a, r.from)) add(same(r));
                break;
            case WROTE: {
                int code = given.get(r.entry) ? Record.GIVEN : carried.get(r.entry) ? Record.CARRIED : Record.ITEM;
                if (gone.get(r.entry)) {
                    // What an undo has brought back to a place with its own trash leaves it with its folder again.
                    Entry.Act again = r.code == Record.GIVEN ? Entry.Act.BRING : Entry.Act.CARRY;
                    add(new Entry(again).from(r.b, r.to).to(r.a, r.from).times(r.size, r.modified, r.before));
                } else if (given(r.b, r.to)) {
                    add(new Entry(Entry.Act.SAME).from(r.b, r.to).to(r.a, r.from).times(r.size, r.before, r.modified));
                } else {
                    add(new Entry(Entry.Act.UNCOPY).from(r.a, r.from).to(r.b, r.to).times(r.size, r.modified, r.before).code(code));
                }
                break;
            }
            case MOVED:
                // What came out of the trash goes there again, but not into the place that it had: that may be gone.
                if (r.code == Record.ITEM && Trash.holds(r.from)) add(new Entry(Entry.Act.TRASH).from(r.b, r.to));
                else add(back(new Entry(Entry.Act.MOVE).from(r.b, r.to).to(r.code == Record.ITEM ? r.a : r.b, r.from), r));
                break;
            case TRASHED:
                if (r.code == Record.GIVEN) {
                    add(back(new Entry(Entry.Act.RESTORE).from(r.b, r.to).to(r.a, r.from).code(r.code), r));
                    // If it can't come back, all of it is made from the copy. Its empty folders are only in the log.
                    for (Record f : folders.values()) {
                        if (f.a == r.a && FilePath.isIn(r.from, f.from)) folder(new Entry(Entry.Act.MAKE).to(f.a, f.from), f.modified);
                    }
                } else if (r.text != null) {
                    add(back(new Entry(Entry.Act.RESTORE).from(r.b, r.to).to(r.a, r.from), r));
                }
                break;
            case RESTORED:
                if (r.code == Record.ITEM) add(new Entry(Entry.Act.TRASH).from(r.b, r.to));
                if (r.code != Record.GIVEN) break;
                Entry give = new Entry(Entry.Act.GIVE).from(r.b, r.to).to(r.a, r.from);
                give.remove = true;
                give.before = next;
                add(give);
                next = out.count();
                break;
            case MADE: {
                boolean ours = r.code == 1 || made.contains(job.order.sources.get(r.b) + "\n" + r.to);
                if (ours && !given(r.b, r.to)) add(new Entry(Entry.Act.UNMAKE).from(r.b, r.to).to(r.a, r.from).times(-1, -1, r.modified));
                break;
            }
            case REMOVED:
                if (r.code == 1) folder(new Entry(Entry.Act.MAKE).from(r.b, r.to).to(r.a, r.from).times(-1, -1, r.before), r.modified);
                break;
            case UNCOPIED: {
                Entry.Act again = r.code == Record.GIVEN ? Entry.Act.BRING : r.code == Record.CARRIED ? Entry.Act.CARRY : Entry.Act.COPY;
                add(r.from == null ? new Entry(Entry.Act.EMPTY).to(r.b, r.to) : new Entry(again).from(r.a, r.from).to(r.b, r.to));
                break;
            }
            default: break;
        }
    }

    private static Entry back(Entry e, Record r) {
        e.note = r.text;
        return e;
    }

    private static Entry same(Record r) {
        return new Entry(Entry.Act.SAME).from(r.a, r.from).to(r.b, r.to).times(r.size, r.modified, r.before).code(r.code & ~Record.EARLIER);
    }

    /** Plans what an earlier undo did not get through with. */
    static void rest(Job job, Job old) throws IOException {
        job.progress.phase(Progress.Phase.COUNTING);
        job.progress.total(0, 0, 0);
        job.clearProblems();
        BitSet done = new BitSet(), removed = new BitSet();
        old.log.read(r -> {
            if (r.last && r.type != Record.Type.FAILED) done.set(r.entry);
            if (r.type == Record.Type.REMOVED) removed.set(r.entry);
        });
        // The folders that are still to go as a whole, by the entry with which their contents begin.
        Map<Long, Entry> gives = new HashMap<>();
        try (Plan.Reader in = old.plan.new Reader()) {
            for (Entry e; (e = in.next()) != null; ) if (e.act == Entry.Act.GIVE && !done.get(in.index())) gives.put(e.before, e);
        }
        try (Plan.Writer w = job.plan.new Writer(); Plan.Reader in = old.plan.new Reader()) {
            Undo u = new Undo(job, w, new ArrayList<>(), new HashSet<>(), new HashMap<>(), new HashSet<>());
            for (Entry e; (e = in.next()) != null; ) {
                Entry give = gives.get((long) in.index());
                if (give != null) {
                    give.before = w.count();
                    old.log.read(r -> {
                        if (r.type == Record.Type.CHECKED && r.a == give.a && FilePath.isIn(give.from, r.from)) u.add(same(r));
                    });
                }
                if (done.get(in.index()) && e.act == Entry.Act.GIVE) continue;
                if (e.act == Entry.Act.GIVE) e.before = gives.get(e.before).before;
                // Folders that still had something in them become empty now, and those that get something lose their time.
                boolean again = e.act == Entry.Act.UNMAKE ? !removed.get(in.index()) : e.act == Entry.Act.TIME;
                if (again || !done.get(in.index())) u.add(e);
            }
            w.finish();
        }
    }
}
