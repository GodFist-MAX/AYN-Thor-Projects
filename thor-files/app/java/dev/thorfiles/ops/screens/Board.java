package dev.thorfiles.ops.screens;

import android.os.SystemClock;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Life;
import dev.thorfiles.app.Pane;
import dev.thorfiles.app.Sign;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ops.Choice;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Phrases;
import dev.thorfiles.ops.Question;
import dev.thorfiles.ui.Ask;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Overlay;
import dev.thorfiles.ui.Say;
import dev.thorfiles.ui.Work;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Follows the jobs for the user, whatever the app shows: one line while something runs, the questions, and a word about
 * what came of it. On the main thread, except for {@link #job}.
 */
final class Board implements Ops.Listener, Life {
    /** What is done sooner than this needs no line, and what took longer than that is worth a notification. */
    private static final long SOON = 700, LONG = 15_000;
    private static final long TICK = 250, SLOW_TICK = 1000;

    private final Ops ops;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<Job> over = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean coming = new AtomicBoolean();
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    /** When each running job was first seen here. */
    private final Map<Long, Long> since = new HashMap<>();
    private final Map<Long, Graph.Speeds> speeds = new HashMap<>();
    /** Questions that the user has put off, and interrupted jobs that were looked at. */
    private final Set<Question> later = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Long> seen = new HashSet<>();
    private final Runnable tick = this::look;
    private Sign sign;
    /** What the line shows at the moment. Its icon can't change, so another icon needs another line. */
    private Icon icon;
    /** The job whose question is on the screen, the question, and its box, which is null while a part asks for a password. */
    private Job asking;
    private Question question;
    private Overlay box;
    /** Is undone as soon as it has stopped. */
    private Job takeBack;

    Board(Ops ops) {
        this.ops = ops;
    }

    Ops ops() {
        return ops;
    }

    @Override
    public void job(Job j) {
        if (j.quiet()) return;
        if (j.state().active()) running.add(j.id);
        else if (running.remove(j.id)) over.add(j);
        look();
    }

    @Override
    public void front() {
        Notes.clear();
        look();
    }

    @Override
    public void back() {
        look();
    }

    /** Runs after each look at the jobs, a few times a second while one is running. */
    Closeable watch(Runnable r) {
        watchers.add(r);
        return () -> watchers.remove(r);
    }

    /** How fast this job was in the last minute, or null. */
    Graph.Speeds speeds(Job j) {
        return speeds.get(j.id);
    }

    /** Soon, and once for all news that come together. From any thread. */
    void look() {
        if (coming.compareAndSet(false, true)) Work.later(0, this::lookNow);
    }

    private void lookNow() {
        coming.set(false);
        Work.never(tick);
        List<Job> active = new ArrayList<>(), broken = new ArrayList<>();
        for (Job j : ops.jobs()) {
            if (j.quiet()) continue;
            if (j.state().active()) active.add(0, j);
            else if (j.state() == Job.State.INTERRUPTED && !seen.contains(j.id)) broken.add(j);
        }
        for (Job j; (j = over.poll()) != null; ) over(j);
        long now = SystemClock.elapsedRealtime();
        boolean old = false, moving = false;
        for (Job j : active) {
            since.putIfAbsent(j.id, now);
            boolean young = now - since.get(j.id) < SOON;
            old |= !young;
            moving |= young || j.state() == Job.State.RUNNING || j.state() == Job.State.COUNTING;
            if (j.state() == Job.State.RUNNING) speeds.computeIfAbsent(j.id, id -> new Graph.Speeds()).add(now, j.progress().bytesPerSecond);
        }
        ask(active);
        line(active, broken, now);
        JobService.follow(active, old || !Deck.shows());
        if (old && Deck.shows()) Notes.offer();
        for (Runnable r : watchers) r.run();
        if (moving) Work.later(Deck.shows() ? TICK : SLOW_TICK, tick);
    }

    // The line.

    private void line(List<Job> active, List<Job> broken, long now) {
        Job shown = null;
        int questions = 0, lines = 0;
        for (Job j : active) {
            if (j.question() != null && later.contains(j.question())) questions++;
            if (now - since.get(j.id) < SOON) continue;
            lines++;
            if (shown == null || rank(j) < rank(shown)) shown = j;
        }
        if (Tasks.shows() || questions == 0 && shown == null && broken.isEmpty()) {
            if (sign != null) sign.hide();
            sign = null;
        } else if (questions > 0) {
            put(Icons.HELP, questions == 1 ? "1 question is waiting for you" : questions + " questions are waiting for you", -1, true, null);
        } else if (shown != null) {
            Job j = shown;
            String more = lines > 1 ? " · and " + (lines - 1) + " more" : "";
            put(Looks.icon(j), Phrases.line(j) + more, j.progress().part, j.state() == Job.State.OFFLINE, lines == 1 ? j::stop : null);
        } else {
            put(Icons.WARNING, broken.size() == 1 ? "A task was interrupted" : broken.size() + " tasks were interrupted", -1, true, null);
        }
    }

    private static int rank(Job j) {
        switch (j.state()) {
            case RUNNING: return 0;
            case COUNTING: return 1;
            case OFFLINE: return 2;
            case PAUSED: return 4;
            default: return 3;
        }
    }

    private void put(Icon i, String text, double part, boolean warning, Runnable stop) {
        boolean fresh = sign == null || icon != i;
        if (fresh) {
            if (sign != null) sign.hide();
            sign = new Sign(i, this::tapped);
            icon = i;
        }
        sign.text(text).part(part).warning(warning).onStop(stop);
        if (fresh) sign.show();
    }

    private void tapped() {
        for (Job j : ops.jobs()) {
            Question q = j.question();
            if (q == null || !later.contains(q)) continue;
            show(j, q);
            return;
        }
        Tasks.open(null);
    }

    /** The user has seen that these were interrupted. */
    void seen(List<Job> jobs) {
        boolean news = false;
        for (Job j : jobs) if (j.state() == Job.State.INTERRUPTED) news |= seen.add(j.id);
        if (news) look();
    }

    // The questions.

    private void ask(List<Job> active) {
        if (question != null) {
            if (asking.question() == question) return;
            Overlay old = box;
            question = null;
            box = null;
            if (old != null) old.close();
        }
        for (Job j : active) {
            Question q = j.question();
            if (q == null || later.contains(q)) continue;
            show(j, q);
            return;
        }
    }

    /** Shows the question of a job, also one that the user has put off. */
    void show(Job j, Question q) {
        if (question != null) return;
        later.remove(q);
        asking = j;
        question = q;
        if (!Deck.shows()) Notes.question(j);
        SourceException locked = q.kind == Question.Kind.UNLOCK && q.cause instanceof SourceException ? (SourceException) q.cause : null;
        if (locked != null) {
            try {
                FileSource s = Sources.get(q.source);
                if (Deck.canSolve(s, locked)) {
                    Deck.solve(s, locked, ok -> {
                        if (ok) answer(j, q, Choice.RETRY, false);
                        else if (question == q) box(j, q);
                    });
                    return;
                }
            } catch (IOException e) {
                // The box says what is wrong.
            }
        }
        box(j, q);
    }

    private void box(Job j, Question q) {
        box = q.kind == Question.Kind.EXISTS ? new ConflictBox(this, j, q) : Questions.box(this, j, q);
        box.show();
    }

    void answer(Job j, Question q, Choice c, boolean all) {
        if (question == q) question = null;
        later.remove(q);
        j.answer(q, c, all);
        look();
    }

    /** The box is gone. If that was no answer, the job waits, and the line says so. */
    void gone(Job j, Question q) {
        if (question == q) {
            question = null;
            box = null;
        }
        if (j.question() == q) later.add(q);
        look();
    }

    // The end.

    private void over(Job j) {
        Long from = since.remove(j.id);
        speeds.remove(j.id);
        if (takeBack == j) {
            takeBack = null;
            if (ops.undo(j) != null) return;
        }
        String text = Phrases.end(j);
        if (text == null) return;
        boolean trouble = j.failed() > 0 || j.notes() > 0 || j.state() == Job.State.INTERRUPTED;
        if (!trouble && (j.kind == Job.Kind.WORK || focus(j) || Tasks.shows())) return;
        if (!Deck.shows()) {
            if (trouble || from != null && SystemClock.elapsedRealtime() - from > LONG) Notes.over(j, text);
        } else if (trouble) {
            Say.it(text, "Show", () -> Tasks.open(j));
        } else if (j.canUndo()) {
            Say.it(text, j.kind == Job.Kind.UNDO && !j.redo() ? "Redo" : "Undo", () -> ops.undo(j));
        } else {
            Say.it(text);
        }
    }

    /** What was made or got a new name has the focus in its pane. True if nothing else has to be said about it. */
    private static boolean focus(Job j) {
        boolean made = j.kind == Job.Kind.NEW_FOLDER || j.kind == Job.Kind.NEW_FILE;
        if (!Deck.shows() || j.firstTarget() == null || !made && (j.kind != Job.Kind.RENAME || j.count() != 1)) return false;
        for (Pane p : Arrays.asList(Deck.front(), Deck.other())) {
            Spot at = p.spot();
            if (at == null || !at.source.id().equals(j.toSource()) || at.path.equals(j.firstTarget()) || !FilePath.isIn(j.firstTarget(), at.path)) continue;
            String item = j.firstTarget();
            while (!at.path.equals(FilePath.parent(item))) item = FilePath.parent(item);
            p.go(at, item);
            return made;
        }
        return false;
    }

    // Taking back.

    /** Takes back what the user did last. If that is still going on, it has to end first. */
    void undo() {
        Job last = ops.undoable();
        for (Job j : ops.jobs()) {
            if (j.quiet() || j.kind == Job.Kind.UNDO || !j.state().active()) continue;
            if (last != null && last.id > j.id) break;
            new Ask("It is still running").icon(Icons.UNDO).text(Phrases.title(j) + ". It can stop now and take back what it has done so far.")
                    .main("Stop and take back", () -> {
                        takeBack = j;
                        j.stop();
                    }).cancel("Let it run").show();
            return;
        }
        if (last == null) Say.it("There is nothing to undo.");
        else ops.undo(last);
    }

    void redo() {
        Job last = ops.redoable();
        if (last == null) Say.it("There is nothing to do again.");
        else ops.undo(last);
    }
}
