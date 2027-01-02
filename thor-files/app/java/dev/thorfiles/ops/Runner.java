package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.ArrayDeque;

/** Works through a plan, several small files at once where that helps, and deals with what goes wrong on the way. */
final class Runner extends Steps {
    /**
     * Files up to this size are copied several at a time: on a server each one waits for answers, on a disk for the
     * moment when it is really written. Bigger ones at once would only make the head of a card jump back and forth.
     */
    private static final long SMALL_FAR = 4 << 20, SMALL_HERE = 256 << 10;
    /** After so many failures in a row, something bigger is wrong. */
    private static final int STREAK = 25;
    /** A place that is broken but stays is watched only this often, in nanoseconds. */
    private static final long WATCH_EVERY = 60_000_000_000L;

    /** One thread at a time deals with what stops them all. The others notice by this number that it is solved. */
    private final Object trouble = new Object();
    private volatile int solved;
    private Choice full, locked;
    private int streak, patience = STREAK;
    /** Since when a place was watched in vain, or 0. */
    private long stayed;
    private long small = SMALL_HERE;

    Runner(Job job, Access access, Ground ground, History history, Ops ops) {
        super(job, access, ground, history, ops);
    }

    /** A place stayed away for so long that the job waits for the user from now on. */
    static final class GaveUp extends IOException {
        GaveUp(IOException cause) {
            super(cause.getMessage(), cause);
        }
    }

    /** Whether nothing ever stood in the way. */
    boolean smooth() {
        return solved == 0;
    }

    void run() throws IOException {
        progress.reset();
        progress.phase(Progress.Phase.WORKING);
        for (int i = 0; i < access.count(); i++) if (access.get(i).can().contains(Can.FAR)) small = SMALL_FAR;
        try (Plan.Reader in = job.plan.new Reader(); Crew crew = new Crew("thorfiles-job-" + job.id, ops.options.threads)) {
            ArrayDeque<OpenFolder> open = new ArrayDeque<>();
            for (Entry e; (e = in.next()) != null; ) {
                halt.rest();
                int i = in.index();
                OpenFolder up = open.peek();
                if (e.act == Entry.Act.END) {
                    OpenFolder f = open.pop();
                    f.end = i;
                    if (!e.remove) f.keep();
                    done(f);
                } else if (history.done(i)) {
                    count(e);
                    if (e.opens()) skip(in);
                } else if (e.opens()) {
                    OpenFolder f = enter(i, e, up);
                    if (f == null) skip(in);
                    else open.push(f);
                } else {
                    if (up != null) up.begin();
                    // An undo has no folders around its steps, only their order. What goes as a whole waits for its contents.
                    if (e.act == Entry.Act.GIVE || up == null && !e.copies()) crew.finish();
                    Entry item = e;
                    crew.take(e.copies() && e.size <= small, () -> {
                        if (!attempt(i, item, up, () -> step(i, item, up)) && up != null) up.keep();
                        count(item);
                        done(up);
                    });
                }
            }
            crew.finish();
        }
    }

    private void skip(Plan.Reader in) throws IOException {
        int items = in.items;
        long bytes = in.bytes, checks = in.checks;
        in.leaveFolder();
        progress.done(in.items - items, in.bytes - bytes, in.checks - checks);
    }

    private OpenFolder enter(int i, Entry e, OpenFolder up) throws IOException {
        OpenFolder[] f = {null};
        attempt(i, e, up, () -> f[0] = open(i, e, up));
        if (f[0] == null && up != null) up.keep();
        if (f[0] != null && up != null) up.begin();
        count(e);
        return f[0];
    }

    /** One thing in this folder is done, and with the last one the folder itself, and so on upwards. */
    private void done(OpenFolder f) throws IOException {
        for (; f != null && f.done(); f = f.up) {
            OpenFolder now = f;
            attempt(f.end, f.e, f.up, () -> leave(now));
        }
    }

    // When something goes wrong

    private interface Step {
        void run() throws IOException;
    }

    /**
     * Does one step until it works or has to be given up, and leaves nothing half done either way. What stands in the way
     * of the whole job is waited for or asked about. Returns false if it was given up.
     */
    private boolean attempt(int i, Entry e, OpenFolder up, Step step) throws IOException {
        try {
            return tried(i, e, up, step);
        } finally {
            untake();
        }
    }

    private boolean tried(int i, Entry e, OpenFolder up, Step step) throws IOException {
        IOException reason = null;
        boolean clean = history.begun(i);
        while (true) {
            int seen = solved;
            boolean cleaning = false;
            try {
                halt.rest();
                if (clean) {
                    cleaning = true;
                    settle(history.open(i));
                    if (reason != null && !history.done(i)) back(history.open(i));
                    cleaning = clean = false;
                    if (history.done(i)) {
                        // It had happened although the place said that it had not.
                        if (e.from != null) ops.changed(access.get(e.a), FilePath.parent(e.from));
                        if (e.to != null) ops.changed(access.get(e.b), up == null ? FilePath.parent(e.to) : up.path);
                        return true;
                    }
                }
                if (reason != null) break;
                step.run();
                synchronized (trouble) {
                    streak = 0;
                }
                return true;
            } catch (IOException | RuntimeException x) {
                if (x instanceof StoppedException || halt.stopped()) throw new StoppedException();
                IOException y = x instanceof IOException ? (IOException) x : new IOException(x.toString(), x);
                if (Problem.odd(y) && leaves(seen)) y = new SourceException(SourceException.Kind.OFFLINE, y.getMessage(), y);
                clean = true;
                history.open(i).refused = !Problem.unknown(y);
                if (Problem.blocks(Problem.why(y)) && solve(y, e, seen)) continue;
                if (reason == null) reason = y;
                if (cleaning) break;
            }
        }
        log(new Record(Record.Type.FAILED, i).last());
        String to = e.to == null ? null : up == null ? e.to : FilePath.join(up.path, FilePath.name(e.to));
        tell(Problem.why(reason), e, to, Problem.detail(reason));
        failed(Problem.why(reason));
        return false;
    }

    private void failed(Problem.Why why) throws IOException {
        synchronized (trouble) {
            // The user has already said that these are to be left out.
            if (why == Problem.Why.NO_SPACE && full == Choice.SKIP) return;
            if ((why == Problem.Why.LOCKED || why == Problem.Why.SIGN_IN) && locked == Choice.SKIP) return;
            if (++streak < patience) return;
            Question q = new Question(Question.Kind.FAILING, Choice.GO_ON, Choice.STOP);
            q.count = streak;
            streak = 0;
            patience *= 2;
            ask(q);
        }
    }

    /** While it waits for an answer, other jobs can go on. */
    private Job.Answer ask(Question q) throws IOException {
        ops.exit(job);
        Job.Answer a = job.ask(q);
        ops.enter(job);
        return a;
    }

    /** For what stops the work before it begins. Returns normally when it is worth another try. */
    void solve(IOException x) throws IOException {
        if (x instanceof StoppedException || halt.stopped()) throw new StoppedException();
        Problem.Why why = Problem.why(x);
        if (why == Problem.Why.NO_SPACE || !Problem.blocks(why) || !solve(x, null, solved)) throw x;
    }

    /** Returns whether it is worth another try. */
    private boolean solve(IOException x, Entry e, int seen) throws IOException {
        synchronized (trouble) {
            if (solved != seen) return true;
            boolean good;
            switch (Problem.why(x)) {
                case OFFLINE: waitFor(x); good = true; break;
                case LOCKED: case SIGN_IN: good = unlock(x, e); break;
                default: good = room(e);
            }
            if (good) solved++;
            return good;
        }
    }

    /** Waits until all places of the job can be reached again. */
    private void waitFor(IOException x) throws IOException {
        long since = System.currentTimeMillis(), wait = ops.options.firstWait;
        Job.State before = job.plainState();
        ops.exit(job);
        job.state(Job.State.OFFLINE);
        access.idle(true);
        try {
            do {
                if (job.quiet() || System.currentTimeMillis() - since > ops.options.patience) throw new GaveUp(x);
                halt.sleep(wait);
                halt.rest();
                wait = Math.min(wait * 2, 60_000);
                access.close();
            } while (!there());
        } finally {
            access.idle(false);
        }
        progress.restart();
        job.state(before);
        ops.enter(job);
    }

    /** Whether one of the places goes away right after it failed. What happened before that says nothing about the file then. */
    private boolean leaves(int seen) throws IOException {
        synchronized (trouble) {
            if (solved != seen) return true;
            if (stayed != 0 && System.nanoTime() - stayed < WATCH_EVERY) return false;
            long end = System.nanoTime() + ops.options.watch * 1_000_000;
            while (there()) {
                if (System.nanoTime() > end) {
                    stayed = System.nanoTime();
                    return false;
                }
                halt.sleep(Math.max(1, ops.options.watch / 20));
            }
            return true;
        }
    }

    private boolean there() throws IOException {
        try {
            for (int i = 0; i < access.count(); i++) stat(access.get(i), "/");
            return true;
        } catch (IOException x) {
            halt.rest();
            return Problem.why(x) != Problem.Why.OFFLINE;
        }
    }

    private boolean unlock(IOException x, Entry e) throws IOException {
        if (locked == Choice.SKIP) return false;
        Question q = e == null ? new Question(Question.Kind.UNLOCK, Choice.RETRY, Choice.STOP)
                : new Question(Question.Kind.UNLOCK, Choice.RETRY, Choice.SKIP, Choice.STOP);
        q.cause = x;
        q.source = job.order.sources.get(e == null || e.from == null ? 0 : e.a);
        // A place that is locked as a whole says so for its top folder as well. An archive can have single locked files.
        for (int i = 0; i < access.count(); i++) {
            try {
                stat(access.get(i), "/");
            } catch (IOException y) {
                halt.rest();
                if (Problem.why(y) == Problem.why(x)) q.source = job.order.sources.get(i);
            }
        }
        Job.Answer a = ask(q);
        if (a.choice == Choice.SKIP && a.all) locked = Choice.SKIP;
        return a.choice == Choice.RETRY;
    }

    private boolean room(Entry e) throws IOException {
        if (full == Choice.SKIP) return false;
        Question q = new Question(Question.Kind.FULL, Choice.RETRY, Choice.SKIP, Choice.STOP);
        int at = e.to == null ? e.a : e.b;
        q.source = job.order.sources.get(at);
        q.folder = FilePath.parent(e.to == null ? e.from : e.to);
        q.first = e.from == null ? e.to : e.from;
        q.need = e.copies() ? e.size : 0;
        Space space = Reach.space(access.get(at), access.get(at).volume(q.folder), halt);
        q.free = space == null ? -1 : space.free;
        Job.Answer a = ask(q);
        if (a.choice == Choice.SKIP && a.all) full = Choice.SKIP;
        return a.choice == Choice.RETRY;
    }
}
