package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Space;

import java.io.IOException;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Asks everything that a plan leaves open, before the work begins. The answers go into the job's log, so that they still count after a restart. */
final class Asker {
    private final Job job;
    private final Access access;
    private final Ground ground;
    private final History history;
    private final Map<String, Boolean> trash = new HashMap<>();
    private final Map<String, Space> spaces = new HashMap<>();
    /** Whether the job sends any bytes through the app. */
    private boolean copies;

    Asker(Job job, Access access, Ground ground, History history) {
        this.job = job;
        this.access = access;
        this.ground = ground;
        this.history = history;
    }

    void ask() throws IOException {
        conflicts();
        room();
        if (!history.started()) forever();
    }

    boolean copies() {
        return copies;
    }

    private void log(Record r) throws IOException {
        job.log.add(r);
        history.add(r);
    }

    private boolean trash(int source, String path) throws IOException {
        FileSource s = access.get(source);
        String folder = FilePath.parent(path), key = source + folder;
        Boolean known = trash.get(key);
        if (known == null) {
            known = ground.trash(s, folder, job.halt);
            trash.put(key, known);
        }
        return known;
    }

    private void conflicts() throws IOException {
        Map<History.Sort, Integer> left = new EnumMap<>(History.Sort.class);
        try (Plan.Reader in = job.plan.new Reader()) {
            for (Entry e; (e = in.next()) != null; ) if (e.conflict()) left.merge(History.Sort.of(e), 1, Integer::sum);
        }
        if (left.isEmpty()) return;
        try (Plan.Reader in = job.plan.new Reader()) {
            for (Entry e; (e = in.next()) != null; ) {
                job.halt.rest();
                if (!e.conflict()) continue;
                History.Sort sort = History.Sort.of(e);
                int more = left.merge(sort, -1, Integer::sum);
                Choice c = history.choice(in.index(), e);
                if (c == null) {
                    Question q = question(e, sort, more);
                    Job.Answer a = job.ask(q);
                    c = a.choice;
                    log(a.all ? History.rule(sort, c, q.forever) : History.choice(in.index(), c, q.forever));
                }
                if (e.opens() && c != Choice.MERGE) {
                    // Nothing in this folder meets the one that is there, so there is nothing more to ask about it.
                    for (int open = 1; open > 0; ) {
                        e = in.next();
                        if (e.opens()) open++;
                        else if (e.act == Entry.Act.END) open--;
                        if (e.conflict()) left.merge(History.Sort.of(e), -1, Integer::sum);
                    }
                }
            }
        }
    }

    private Question question(Entry e, History.Sort sort, int more) throws IOException {
        boolean trash = trash(e.b, e.to);
        Question q;
        switch (sort) {
            case FILES:
                q = new Question(Question.Kind.EXISTS, Choice.REPLACE, Choice.KEEP_BOTH, Choice.SKIP, Choice.NEWER, Choice.DIFFERENT, Choice.STOP);
                break;
            case FOLDERS:
                // A whole folder is never replaced where it can't be brought back.
                q = trash ? new Question(Question.Kind.EXISTS, Choice.MERGE, Choice.KEEP_BOTH, Choice.SKIP, Choice.REPLACE, Choice.STOP)
                        : new Question(Question.Kind.EXISTS, Choice.MERGE, Choice.KEEP_BOTH, Choice.SKIP, Choice.STOP);
                break;
            default:
                q = trash ? new Question(Question.Kind.EXISTS, Choice.KEEP_BOTH, Choice.SKIP, Choice.REPLACE, Choice.STOP)
                        : new Question(Question.Kind.EXISTS, Choice.KEEP_BOTH, Choice.SKIP, Choice.STOP);
        }
        q.coming = new Question.Side(job.order.sources.get(e.a), new FileItem(e.from, e.folder, false, e.size, e.modified));
        q.there = new Question.Side(job.order.sources.get(e.b), new FileItem(e.to, e.thereFolder, false, e.thereSize, e.thereModified));
        q.more = more;
        boolean theirs = trash && ground.theirs(access.get(e.b), e.to, e.thereFolder);
        q.forever = !trash || theirs;
        q.why = theirs ? Question.Why.OWN_TRASH : trash ? null : Question.Why.NO_TRASH;
        q.source = job.order.sources.get(e.b);
        q.folder = FilePath.parent(e.to);
        return q;
    }

    /** What goes to one volume. */
    private static final class Load {
        int source;
        String folder;
        Space space;
        long need, biggest;
        int tooBig;
        String first;
    }

    private void room() throws IOException {
        Map<String, Load> loads = new LinkedHashMap<>();
        try (Plan.Reader in = job.plan.new Reader()) {
            for (Entry e; (e = in.next()) != null; ) {
                job.halt.rest();
                Choice c = e.conflict() ? history.choice(in.index(), e) : null;
                boolean done = history.done(in.index());
                if (e.opens() && (c == Choice.SKIP || done)) {
                    in.leaveFolder();
                    continue;
                }
                if (!e.copies() || done) continue;
                copies = true;
                if (c != null && History.settle(c, e.size, e.modified, e.thereSize, e.thereModified) == Choice.SKIP) continue;
                FileSource b = access.get(e.b);
                String folder = FilePath.parent(e.to), volume = b.volume(folder);
                Load l = loads.get(e.b + volume);
                if (l == null) {
                    l = new Load();
                    l.source = e.b;
                    l.folder = volume;
                    l.space = Reach.space(b, volume, job.halt);
                    loads.put(e.b + volume, l);
                }
                if (l.space != null && l.space.biggestFile >= 0 && e.size > l.space.biggestFile) {
                    l.tooBig++;
                    if (l.first == null) l.first = e.from;
                    continue;
                }
                l.biggest = Math.max(l.biggest, e.size);
                // Each original makes room before the next one comes, if both places are on the same disk.
                if (e.act == Entry.Act.CARRY && sameDisk(access.get(e.a), e.from, l.space)) l.need = l.biggest;
                else l.need += Math.max(0, e.size);
            }
        }
        for (Load l : loads.values()) {
            if (l.space == null) continue;
            if (l.tooBig > 0) {
                Question q = new Question(Question.Kind.TOO_BIG, Choice.GO_ON, Choice.STOP);
                q.count = l.tooBig;
                q.first = l.first;
                q.free = l.space.biggestFile;
                ask(q, l);
            }
            if (l.need > l.space.free) {
                Question q = new Question(Question.Kind.ROOM, Choice.GO_ON, Choice.STOP);
                q.need = l.need;
                q.free = l.space.free;
                ask(q, l);
            }
        }
    }

    private void ask(Question q, Load l) throws IOException {
        q.source = job.order.sources.get(l.source);
        q.folder = l.folder;
        job.ask(q);
    }

    private boolean sameDisk(FileSource a, String path, Space there) throws IOException {
        if (there == null) return false;
        String key = a.id() + "\n" + a.volume(path);
        if (!spaces.containsKey(key)) spaces.put(key, Reach.space(a, a.volume(path), job.halt));
        Space here = spaces.get(key);
        return here != null && here.total == there.total && Math.abs(here.free - there.free) < 64 << 20;
    }

    /** What can't be undone is said before it starts. */
    private void forever() throws IOException {
        if (job.order.confirmed) return;
        Question q = new Question(Question.Kind.FOREVER, Choice.GO_ON, Choice.STOP);
        try (Plan.Reader in = job.plan.new Reader()) {
            for (Entry e; (e = in.next()) != null; ) {
                boolean final_ = e.root && job.kind == Job.Kind.MOVE && e.a != e.b
                        && Ground.secret(access.get(e.b)) && !Ground.secret(access.get(e.a));
                boolean gone = e.root && (e.act == Entry.Act.DELETE || e.act == Entry.Act.FOLDER && e.to == null || e.act == Entry.Act.DROP && e.remove);
                boolean theirs = e.root && (e.act == Entry.Act.TRASH || e.act == Entry.Act.DROP && !e.remove)
                        && ground.theirs(access.get(e.a), e.from, e.folder);
                if (!final_ && !gone && !theirs) continue;
                q.count++;
                if (q.first != null) continue;
                q.first = e.from;
                q.source = job.order.sources.get(e.a);
                q.folder = FilePath.parent(e.from);
                q.why = final_ ? Question.Why.INTO_PRIVATE : theirs ? Question.Why.OWN_TRASH : Trash.holds(e.from) ? Question.Why.IN_TRASH
                        : job.kind == Job.Kind.DELETE ? Question.Why.ASKED : Question.Why.NO_TRASH;
            }
        }
        if (q.count == 0) return;
        job.forGood = q.why != Question.Why.INTO_PRIVATE && q.why != Question.Why.OWN_TRASH;
        job.ask(q);
    }
}
