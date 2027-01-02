package dev.thorfiles.ops;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.StoppedException;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One piece of work in the queue: what the user asked for, how far it is, and what it wants to know. */
public final class Job {
    /** On disk by its number, also from earlier versions. So a new one only goes at the end. */
    public enum Kind {
        COPY, MOVE, RENAME, NEW_FOLDER, NEW_FILE,
        /** To the trash, or for good where there is none. */
        TRASH,
        /** For good. */
        DELETE,
        /** Out of the trash. */
        RESTORE,
        UNDO,
        /** Work of another part of the app, such as making an archive. */
        WORK
    }

    /** On disk by its number, also from earlier versions. So a new one only goes at the end. */
    public enum State {
        /** An earlier job is working on the same files. */
        QUEUED,
        COUNTING,
        /** Waits for the answer to question(). */
        ASKING,
        /** Everything is clear. It starts when the jobs before it are done. */
        WAITING,
        RUNNING,
        PAUSED,
        /** A place can't be reached. The job tries again by itself until it can. */
        OFFLINE,
        /** The app ended in the middle of it, or a place stayed away. Nothing is lost. It can go on, be undone, or stay as it is. */
        INTERRUPTED,
        DONE,
        STOPPED,
        /** It could not do anything at all. */
        FAILED;

        public boolean active() {
            return ordinal() <= OFFLINE.ordinal();
        }

        public boolean ended() {
            return ordinal() > INTERRUPTED.ordinal();
        }
    }

    private static final int PROBLEMS = 500;
    private static final String SUMMARY = "summary";

    public final long id;
    public final Kind kind;
    final Order order;

    private final boolean secret;

    final Halt halt = new Halt();
    final Progress progress = new Progress();
    final Claims claims;
    /** Held by whoever works on it: its own thread, one that cleans up after a crash, or the one that undoes it. */
    final Object lock = new Object();
    /** Where its files are, or null if nothing of it may be written down. */
    File home;
    Plan plan = new Plan(null);
    Log log = new Log(null);

    private final Ops ops;
    /** The places that it works with at the moment, or null. */
    private Access access;
    private State state = State.QUEUED;
    private Question question;
    private Answer answer;
    private final List<Problem> problems = new ArrayList<>();
    private int problemCount, noteCount;
    private long ended;
    /** Whether it changed anything that can be taken back, and the job that did so. */
    private boolean effects;
    private long undoneBy, retriedBy;

    // These belong to the queue.
    /** When its turn is, whether a thread works on it, and whether that still waits for jobs with the same files. */
    long turn;
    boolean alive, queued;
    /** Whether it sends bytes, so that it waits for the others that do, and whether the user wants it to run next to them. */
    boolean lane, now;
    /** Something unfinished still lies in a place that is away, and when the last look at it was, counted in pokes. */
    boolean untidy;
    long poked;
    /** Whether it did anything at all. */
    boolean worked;
    /** How many things are in a trash now because they were to go, and how many copies it has deleted for good. */
    volatile int binned, erased;
    /** The user wants it to go on as soon as it is cleaned up. */
    boolean wanted;
    /** Nobody may see it any more once it is over. */
    boolean forget;
    /** WORK: it waits for something that it has asked for, and that waits for other jobs in turn. */
    boolean idle;
    /** TRASH: some of it can't go into a trash, and the user was asked about that. */
    volatile boolean forGood;

    static final class Answer {
        final Choice choice;
        final boolean all;

        Answer(Choice choice, boolean all) {
            this.choice = choice;
            this.all = all;
        }
    }

    Job(long id, Order order, boolean secret, Ops ops) {
        this.id = id;
        this.order = order;
        this.secret = secret;
        this.ops = ops;
        kind = order.kind;
        claims = Claims.of(order);
    }

    /** From now on it is kept in this folder. */
    void keepIn(File home) {
        this.home = home;
        plan = new Plan(new File(home, "plan"));
        log = new Log(new File(home, "log"));
    }

    // What the screen shows.

    public synchronized State state() {
        return halt.paused() && state.active() && state != State.ASKING ? State.PAUSED : state;
    }

    /** It was told to stop, and still takes away what it has begun. */
    public boolean stopping() {
        return halt.stopped() && plainState().active();
    }

    public Progress.Now progress() {
        return progress.now();
    }

    /** What the user has to answer, or null. */
    public synchronized Question question() {
        return question;
    }

    /** Whether it works with a private place. Then none of its names may be written down or show in a notification. */
    public boolean secret() {
        return secret;
    }

    /** The ids of the places that it works with. */
    public List<String> sources() {
        return Collections.unmodifiableList(order.sources);
    }

    /** When it was asked for. */
    public long created() {
        return order.created;
    }

    /** WORK: what it is called. */
    public String title() {
        return order.title;
    }

    /** UNDO: the job that it takes back. */
    public long undoes() {
        return order.undoes;
    }

    /** UNDO: it takes back an undo, so that the work is done again. */
    public boolean redo() {
        return order.redo;
    }

    /** UNDO: what the work was that it takes back or does again. Otherwise its own kind. */
    public Kind of() {
        return order.of == null ? kind : order.of;
    }

    /** How many things were picked. */
    public int count() {
        return order.items.size();
    }

    private Order.Item item() {
        return order.items.isEmpty() ? null : order.items.get(0);
    }

    /** The path of the first thing that was picked, or that is made. */
    public String first() {
        Order.Item i = item();
        return i == null ? null : i.from != null ? i.from : i.to;
    }

    /** The id of the source that it takes from, or null. */
    public String fromSource() {
        Order.Item i = item();
        return i == null || i.from == null ? null : order.sources.get(i.a);
    }

    /** The id of the source that it puts into, or null. */
    public String toSource() {
        Order.Item i = item();
        return i == null || i.to == null ? null : order.sources.get(i.b);
    }

    /** The folder that the first thing goes into, or null. */
    public String toFolder() {
        Order.Item i = item();
        return i == null || i.to == null ? null : i.into ? i.to : FilePath.parent(i.to);
    }

    /** The path that the first thing gets, or null. */
    public String firstTarget() {
        Order.Item i = item();
        return i == null || i.to == null ? null : i.target();
    }

    public synchronized List<Problem> problems() {
        return new ArrayList<>(problems);
    }

    /** How many items did not work out. problems() has the first few hundred of them. */
    public synchronized int failed() {
        return problemCount;
    }

    /** How many items have something to say although they worked out. */
    public synchronized int notes() {
        return noteCount;
    }

    public synchronized long ended() {
        return ended;
    }

    /** Whether nobody was asked anything, and nobody needs to hear about it. */
    public boolean quiet() {
        return order.fixed != null;
    }

    /** Whether undo can take it back, or what it has done so far. An undo that isn't complete has to be completed first. */
    public synchronized boolean canUndo() {
        boolean complete = kind != Kind.UNDO || order.redo || state == State.DONE && retriedBy == 0;
        return effects && complete && undoneBy == 0 && kind != Kind.DELETE && kind != Kind.WORK && !state.active();
    }

    public synchronized boolean undone() {
        return undoneBy != 0;
    }

    /** Whether the rest can still be done after an interruption. */
    public synchronized boolean canGoOn() {
        return state == State.INTERRUPTED && kind != Kind.WORK;
    }

    /** Whether what did not work out can be tried once more. */
    public synchronized boolean canRetry() {
        return retriedBy == 0 && hasRest();
    }

    /** Another job has tried once more what did not work out here. */
    public synchronized boolean retried() {
        return retriedBy != 0;
    }

    private boolean hasRest() {
        return problemCount > 0 && state.ended() && kind != Kind.WORK || kind == Kind.UNDO && state == State.STOPPED;
    }

    // What the user does.

    public void pause() {
        synchronized (this) {
            if (!state.active() || halt.paused()) return;
            halt.pause(true);
            if (access != null) access.idle(true);
        }
        ops.wake();
        ops.tell(this);
    }

    public void resume() {
        synchronized (this) {
            if (!halt.paused()) return;
            progress.restart();
            if (access != null) access.idle(false);
            halt.pause(false);
        }
        ops.wake();
        ops.tell(this);
    }

    /** Ends it after the current step. What is done stays done and can be undone. */
    public void stop() {
        if (!plainState().active()) return;
        halt.stop();
        synchronized (this) {
            notifyAll();
        }
        ops.wake();
    }

    /** Tries a place again that can't be reached, without waiting for the next try. */
    public void retryNow() {
        halt.wake();
    }

    /** Runs next to the other jobs instead of after them. */
    public void startNow() {
        now = true;
        ops.wake();
    }

    /** Answers a question. An answer to an older question is ignored, so a second tap does no harm. */
    public void answer(Question q, Choice choice, boolean forAll) {
        synchronized (this) {
            if (q != question || !q.choices.contains(choice)) return;
            question = null;
            answer = new Answer(choice, forAll);
            notifyAll();
        }
        ops.tell(this);
    }

    // What the engine does.

    synchronized void access(Access now) {
        access = now;
        if (now != null && halt.paused()) now.idle(true);
    }

    /** What it is doing, also while it is paused. */
    synchronized State plainState() {
        return state;
    }

    /** Without telling anybody yet. */
    synchronized void plainState(State s) {
        state = s;
    }

    void state(State s) {
        synchronized (this) {
            if (state == s) return;
            state = s;
        }
        ops.tell(this);
    }

    Answer ask(Question q) throws IOException {
        if (quiet()) return answerAlone(q);
        State before;
        Access held;
        synchronized (this) {
            before = state;
            question = q;
            answer = null;
            state = State.ASKING;
            held = access;
        }
        if (held != null) held.idle(true);
        ops.tell(this);
        try {
            synchronized (this) {
                while (answer == null && !halt.stopped()) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        halt.stop();
                    }
                }
                question = null;
                if (answer == null || answer.choice == Choice.STOP) {
                    halt.stop();
                    throw new StoppedException();
                }
                return answer;
            }
        } finally {
            if (held != null) held.idle(false);
            progress.restart();
            state(before);
        }
    }

    /** Without anybody there to ask, the careful answer counts, and the job says at the end what it could not do. */
    private Answer answerAlone(Question q) throws IOException {
        switch (q.kind) {
            case EXISTS: return new Answer(q.choices.contains(order.fixed) ? order.fixed : Choice.SKIP, true);
            case TOO_BIG: case FAILING: return new Answer(Choice.GO_ON, true);
            case ROOM: case FULL: throw new Problem.Trouble(Problem.Why.NO_SPACE);
            case UNLOCK: throw q.cause;
            case FOREVER: throw new Problem.Trouble(Problem.Why.UNSUPPORTED);
            default: throw new IllegalStateException(q.kind.name());
        }
    }

    synchronized void problem(Problem p) {
        if (!p.why.note()) problemCount++;
        else if (p.why != Problem.Why.UNREAD) noteCount++;
        if (problems.size() < PROBLEMS) problems.add(p);
    }

    Problem problem(Problem.Why why, int a, String path, int b, String to, String detail) {
        Problem p = new Problem(why, order.sources.get(a), path, to == null ? null : order.sources.get(b), to, detail);
        problem(p);
        return p;
    }

    synchronized void clearProblems() {
        problems.clear();
        problemCount = noteCount = 0;
    }

    /** What it has done, as its log says, and whether that can be taken back. */
    synchronized void did(History h, boolean undo) {
        effects = undo;
        worked = h.worked();
        binned = h.binned();
        erased = h.erased();
    }

    synchronized boolean effects() {
        return effects;
    }

    synchronized void undoneBy(long job) {
        undoneBy = job;
    }

    synchronized void retriedBy(long job) {
        retriedBy = job;
    }

    // How it is kept.

    /** What is left of a job when it is over, so that a start doesn't have to read every log. */
    void writeSummary(State end) throws IOException {
        Progress.Now p = progress.now();
        List<Problem> list;
        int bad, notes;
        boolean effects;
        synchronized (this) {
            if (ended == 0) ended = System.currentTimeMillis();
            list = new ArrayList<>(problems);
            bad = problemCount;
            notes = noteCount;
            effects = this.effects;
        }
        if (home == null) return;
        SmallFile.write(new File(home, SUMMARY), out -> {
            out.writeByte(end.ordinal());
            out.writeLong(ended);
            out.writeBoolean(effects);
            out.writeBoolean(worked);
            out.writeBoolean(untidy);
            out.writeInt(binned);
            out.writeInt(erased);
            out.writeInt(p.items);
            out.writeInt(p.allItems);
            out.writeLong(p.bytes);
            out.writeLong(p.allBytes);
            out.writeInt(bad);
            out.writeInt(notes);
            out.writeInt(list.size());
            for (Problem q : list) {
                out.writeUTF(q.why.name());
                SmallFile.text(out, q.source);
                SmallFile.text(out, q.path);
                SmallFile.text(out, q.toSource);
                SmallFile.text(out, q.to);
                SmallFile.text(out, q.detail);
            }
        });
    }

    boolean summed() {
        return home != null && new File(home, SUMMARY).exists();
    }

    /** What is left of a job from before. A summary only saves time: if it can't be read, the log says the same. */
    void read() throws IOException {
        try {
            readSummary();
        } catch (IOException | RuntimeException e) {
            readLog();
        }
    }

    private synchronized void readLog() throws IOException {
        if (kind == Kind.WORK) throw new IOException("only its summary knows what came of it");
        History h = History.of(this);
        state = h.ended() ? State.STOPPED : problemCount > 0 && !h.worked() ? State.FAILED : State.DONE;
        ended = new File(home, SUMMARY).lastModified();
        untidy = !h.unfinished().isEmpty();
        did(h, h.effects());
    }

    private synchronized void readSummary() throws IOException {
        try (DataInputStream in = SmallFile.read(new File(home, SUMMARY))) {
            State end = State.values()[in.readUnsignedByte()];
            if (!end.ended()) throw new IOException("a summary of a job that hasn't ended");
            long at = in.readLong();
            boolean effects = in.readBoolean(), worked = in.readBoolean(), untidy = in.readBoolean();
            int binned = in.readInt(), erased = in.readInt(), items = in.readInt(), allItems = in.readInt();
            long bytes = in.readLong(), allBytes = in.readLong();
            int bad = in.readInt(), notes = in.readInt();
            List<Problem> all = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) {
                all.add(new Problem(Problem.named(in.readUTF()), SmallFile.text(in), SmallFile.text(in), SmallFile.text(in),
                        SmallFile.text(in), SmallFile.text(in)));
            }
            state = end;
            ended = at;
            this.effects = effects;
            this.worked = worked;
            this.untidy = untidy;
            this.binned = binned;
            this.erased = erased;
            progress.total(allItems, allBytes, 0);
            progress.done(items, bytes, 0);
            progress.phase(Progress.Phase.ENDING);
            clearProblems();
            problems.addAll(all);
            problemCount = bad;
            noteCount = notes;
        }
    }

    @Override
    public String toString() {
        return kind + " " + id + " " + state() + " " + first();
    }
}
