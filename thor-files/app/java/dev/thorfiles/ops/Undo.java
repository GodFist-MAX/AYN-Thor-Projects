package dev.thorfiles.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Plans how to take back what a job has done: its log from the end to the start, each step turned around. */
final class Undo {
    private final Job job;
    private final Plan.Writer out;
    /** Steps that were taken back already, and copies whose original was deleted. */
    private final Set<Integer> voided = new HashSet<>(), gone = new HashSet<>();
    /** The times of folders come last, because everything that goes into a folder changes its time. */
    private final List<Entry> times;

    private Undo(Job job, Plan.Writer out, List<Entry> times) {
        this.job = job;
        this.out = out;
        this.times = times;
    }

    /** The logs belong together, from the newest to the oldest. */
    static void plan(Job job, List<Log> done) throws IOException {
        job.progress.phase(Progress.Phase.COUNTING);
        job.progress.total(0, 0, 0);
        job.clearProblems();
        List<Entry> times = new ArrayList<>();
        try (Plan.Writer w = job.plan.new Writer()) {
            for (Log l : done) l.readBack(new Undo(job, w, times)::turn);
            Undo last = new Undo(job, w, times);
            for (Entry e : times) last.add(e);
            w.finish();
        }
    }

    private void add(Entry e) throws IOException {
        job.halt.rest();
        out.add(e);
        long size = e.copies() ? Math.max(0, e.size) : 0;
        job.progress.counted(1, size, e.act == Entry.Act.CARRY ? size : 0);
    }

    private void turn(Record r) throws IOException {
        if (r.type == Record.Type.VOID) voided.add(r.entry);
        if (voided.contains(r.entry)) return;
        switch (r.type) {
            case GONE: gone.add(r.entry); break;
            case WROTE: {
                boolean moved = gone.contains(r.entry);
                Entry e = new Entry(moved ? Entry.Act.CARRY : Entry.Act.UNCOPY);
                if (moved) e.from(r.b, r.to).to(r.a, r.from);
                else e.from(r.a, r.from).to(r.b, r.to);
                e.size = r.size;
                e.modified = r.modified;
                e.before = r.before;
                add(e);
                break;
            }
            case MOVED:
                // What came out of the trash goes there again, but not into the place that it had: that may be gone.
                if (r.code == Record.ITEM && Trash.holds(r.from)) add(new Entry(Entry.Act.TRASH).from(r.b, r.to));
                else add(new Entry(Entry.Act.MOVE).from(r.b, r.to).to(r.code == Record.ITEM ? r.a : r.b, r.from));
                break;
            case TRASHED:
                if (r.text == null) break;
                Entry back = new Entry(Entry.Act.RESTORE).to(r.a, r.from);
                back.note = r.text;
                add(back);
                break;
            case RESTORED: add(new Entry(Entry.Act.TRASH).from(r.b, r.to)); break;
            case MADE:
                if (r.code == 1) add(new Entry(Entry.Act.UNMAKE).from(r.b, r.to));
                break;
            case REMOVED:
                if (r.code != 1) break;
                add(new Entry(Entry.Act.MAKE).to(r.a, r.from));
                Entry t = new Entry(Entry.Act.TIME).to(r.a, r.from);
                t.modified = r.modified;
                times.add(t);
                break;
            case UNCOPIED:
                add(r.from == null ? new Entry(Entry.Act.EMPTY).to(r.b, r.to) : new Entry(Entry.Act.COPY).from(r.a, r.from).to(r.b, r.to));
                break;
            default: break;
        }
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
        try (Plan.Writer w = job.plan.new Writer(); Plan.Reader in = old.plan.new Reader()) {
            Undo u = new Undo(job, w, new ArrayList<>());
            for (Entry e; (e = in.next()) != null; ) {
                // Folders that still had something in them become empty now, and those that get something lose their time.
                boolean again = e.act == Entry.Act.UNMAKE ? !removed.get(in.index()) : e.act == Entry.Act.TIME;
                if (again || !done.get(in.index())) u.add(e);
            }
            w.finish();
        }
    }
}
