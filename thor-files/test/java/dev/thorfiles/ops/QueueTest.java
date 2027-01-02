package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

/** Several jobs at once, what is remembered of them, and what other parts of the app let the queue do. */
public final class QueueTest {
    private final World w = new World();
    private final String a = w.a.id(), b = w.b.id();
    private static final byte[] BIG = SourceContract.bytes(600_000, 7);

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private Job done(Job job) throws InterruptedException {
        w.finish(job);
        Check.same(Job.State.DONE, job.state(), World.story(job));
        return job;
    }

    /** Stops the work of a thread at a point until somebody lets it go on. */
    private final class Gate {
        final CountDownLatch reached = new CountDownLatch(1), open = new CountDownLatch(1);

        Gate(int point) {
            w.script.at(w.script.points() + point, () -> {
                reached.countDown();
                try {
                    open.await();
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }

    // Whose turn it is

    @Test
    public void jobsWithTheSameFilesRunOneAfterTheOther() throws Exception {
        w.a.file("/in/f", BIG, 1000);
        w.b.folder("/out");
        Gate gate = new Gate(12);
        Job copy = w.ops.copy(a, list("/in"), b, "/out");
        gate.reached.await();
        Job rename = w.ops.rename(b, Collections.singletonMap("/out/in", "/out/new"));
        Job other = w.ops.newFolder(a, "/other");
        w.until(() -> other.state() == Job.State.DONE);
        Check.same(Job.State.QUEUED, rename.state(), "it needs what the copy makes");
        gate.open.countDown();
        done(copy);
        done(rename);
        Check.same("a/in/f=600000 bytes " + Arrays.hashCode(BIG) + ", a/other/, b/out/new/f=600000 bytes " + Arrays.hashCode(BIG), w.files());
        w.close();
    }

    @Test
    public void longJobsWaitForEachOther() throws Exception {
        w.a.file("/1", BIG, 1000).file("/2", BIG, 1000).file("/3", BIG, 1000).file("/4", "x", 1000);
        w.b.folder("/out1").folder("/out2").folder("/out3");
        Gate gate = new Gate(12);
        Job first = w.ops.copy(a, list("/1"), b, "/out1");
        gate.reached.await();
        Job second = w.ops.copy(a, list("/2"), b, "/out2"), third = w.ops.copy(a, list("/3"), b, "/out3");
        w.until(() -> second.state() == Job.State.WAITING && third.state() == Job.State.WAITING);
        Job trash = w.ops.trash(a, list("/4"));
        w.until(() -> trash.state() == Job.State.DONE);
        third.startNow();
        w.until(() -> third.state() == Job.State.DONE);
        Check.same(Job.State.WAITING, second.state());
        // A paused job lets the next one go first.
        first.pause();
        w.until(() -> second.state() == Job.State.DONE);
        Check.same(Job.State.PAUSED, first.state());
        gate.open.countDown();
        first.resume();
        done(first);
        w.close();
    }

    @Test
    public void aJobThatAsksLetsOthersGoOn() throws Exception {
        w.a.file("/1", BIG, 1000).file("/2", BIG, 1000);
        w.b.folder("/out1").file("/out2/2", "old", 1);
        List<Question> held = Collections.synchronizedList(new ArrayList<>());
        Job[] asking = {null};
        w.user = q -> Choice.NEWER; // Not one of the choices for what is asked here, so it stays open.
        w.ops.listen(new Ops.Listener() {
            @Override
            public void job(Job job) {
                Question q = job.question();
                if (q != null) held.add(q);
            }
        });
        w.b.room = w.b.room - w.b.free() + 700_000;
        asking[0] = w.ops.copy(a, list("/1", "/2"), b, "/out1");
        w.until(() -> asking[0].state() == Job.State.ASKING);
        Check.same(Question.Kind.ROOM, asking[0].question().kind);
        Check.same(1_200_000L, asking[0].question().need);
        Check.same(700_000L, asking[0].question().free);
        Job other = w.ops.copy(a, list("/1"), a, "/beside");
        w.until(() -> !other.alive);
        Check.same(Job.State.DONE, other.state(), World.story(other));
        Question q = asking[0].question();
        asking[0].answer(q, Choice.STOP, false);
        asking[0].answer(q, Choice.GO_ON, false);
        w.rest();
        Check.that(!w.ops.jobs().contains(asking[0]), "stopped before anything happened, so nobody needs to see it");
        w.close();
    }

    // What is remembered

    @Test
    public void undoAfterARestart() throws Exception {
        w.a.file("/in/f", "f", 1000).file("/in/g", "g", 2000);
        w.b.folder("/out");
        Map<String, String> before = w.tree();
        done(w.ops.move(a, list("/in"), b, "/out"));
        Map<String, String> after = w.tree();
        w.kill();
        w.restart();
        Job old = w.ops.undoable();
        Check.same(Job.Kind.MOVE, old.kind);
        Check.same(1, old.count());
        Check.same("/in", old.first());
        Check.same("/out", old.toFolder());
        Job undo = done(w.ops.undo(old));
        Check.same(before, w.tree());
        Check.that(old.undone() && w.ops.undoable() == null, World.story(w));
        w.kill();
        w.restart();
        Check.that(w.ops.job(old.id).undone(), "also after the next restart");
        Job redo = done(w.ops.undo(w.ops.redoable()));
        Check.that(redo.redo() && undo.id != redo.id, redo.toString());
        Check.same(after, w.tree());
        done(w.ops.undo(w.ops.undoable()));
        Check.same(before, w.tree());
        w.close();
    }

    @Test
    public void onlySomeJobsAreRemembered() throws Exception {
        w.ops.options.remembered = 3;
        for (int i = 0; i < 6; i++) done(w.ops.newFolder(a, "/" + i));
        for (int i = 0; i < 2; i++) w.a.file("/f" + i, "x", 1000);
        Pick quiet = Pick.of(a, "/f0").to(b, "/f0");
        Job rule = done(w.ops.quietly(Job.Kind.COPY, Collections.singletonList(quiet), Choice.SKIP));
        Check.same(Arrays.asList("/f0", "/5", "/4", "/3"), w.ops.jobs().stream().map(Job::first).collect(Collectors.toList()));
        Check.same(4, new File(w.home, "jobs").list().length);
        Check.same("/5", w.ops.undoable().first(), "the undo button is for what the user did");
        w.ops.forget(rule);
        Check.same(3, w.ops.jobs().size());
        w.close();
    }

    @Test
    public void whatIsForgottenIsGone() throws Exception {
        w.a.file("/in/secret/f", "f", 1000).file("/in/g", "g", 1000);
        w.b.folder("/out");
        done(w.ops.copy(a, list("/in/secret"), b, "/out"));
        done(w.ops.trash(a, list("/in/g")));
        w.ops.forget(a, "/in/secret/f");
        Check.same(Collections.singletonList("/in/g"), w.ops.jobs().stream().map(Job::first).collect(Collectors.toList()));
        Check.same(1, new File(w.home, "jobs").list().length);
        w.close();
    }

    @Test
    public void anUndoInTwoPartsCountsAsOne() throws Exception {
        w.a.file("/in/f", "f", 1000).file("/in/g", "g", 2000);
        w.b.folder("/out");
        Map<String, String> before = w.tree();
        Job move = done(w.ops.move(a, list("/in"), b, "/out"));
        Map<String, String> after = w.tree();
        w.b.stuck.add("/out/in/g");
        w.b.unreadable.add("/out/in/g");
        Job undo = done(w.ops.undo(move));
        Check.same(1, undo.failed(), World.story(undo));
        Check.that(undo.canRetry() && w.ops.undoable() == null, World.story(w));
        w.b.stuck.clear();
        w.b.unreadable.clear();
        Job rest = done(w.ops.retry(undo));
        Check.same(before, w.tree(), World.story(w));
        Check.same(rest, w.ops.redoable());
        done(w.ops.undo(rest));
        Check.same(after, w.tree(), World.story(w));
        w.close();
    }

    @Test
    public void aSecondTryEmptiesTheFoldersToo() throws Exception {
        w.a.file("/in/deep/f", "f", 1000).file("/in/deep/g", "g", 2000);
        w.b.folder("/out");
        w.a.unreadable.add("/in/deep/g");
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        Check.same(1, job.failed());
        Check.same(0, job.notes(), "one word about it is enough");
        Check.same("a/in/deep/g=g, b/out/in/deep/f=f", w.files());
        w.a.unreadable.clear();
        Job again = done(w.ops.retry(job));
        Check.that(w.asked.isEmpty(), "the folder that the first try made is no conflict");
        Check.same("a/, b/out/in/deep/f=f, b/out/in/deep/g=g".replace("a/, ", ""), w.files());
        Check.that(!job.canRetry() && job.retried(), "only once");
        done(w.ops.undo(again));
        done(w.ops.undo(job));
        Check.same(before, w.tree(), World.story(w));
        w.close();
    }

    // For rules, and for other parts

    private static FileItem file(MemorySource s, String path) {
        return new FileItem(path, false, false, s.data(path).length, s.time(path));
    }

    private static String show(Ops.Result r) {
        return r.path + " -> " + r.to + " " + r.why;
    }

    @Test
    public void quietJobsSayWhatBecameOfEachItem() throws Exception {
        w.a.file("/1", "one", 1000).file("/2", "two", 2000).file("/3", "three", 3000).file("/4", "four", 4000);
        w.b.file("/sub/2", "there", 1);
        List<Pick> picks = new ArrayList<>();
        for (String n : list("1", "2", "3", "4")) picks.add(Pick.of(a, "/" + n).to(b, "/sub/" + n).like(file(w.a, "/" + n)));
        w.a.file("/3", "changed", 9000);
        w.a.unreadable.add("/4");
        Job skip = done(w.ops.quietly(Job.Kind.MOVE, picks, Choice.SKIP));
        Check.same(Arrays.asList("/1 -> /sub/1 null", "/2 -> null null", "/3 -> null CHANGED", "/4 -> null DENIED"),
                w.ops.results(skip).stream().map(QueueTest::show).collect(Collectors.toList()));
        Check.same(0, w.asked.size());
        Job both = done(w.ops.quietly(Job.Kind.MOVE, picks.subList(1, 2), Choice.KEEP_BOTH));
        Check.same(Collections.singletonList("/2 -> /sub/2 (1) null"), w.ops.results(both).stream().map(QueueTest::show).collect(Collectors.toList()));
        w.a.offline = true;
        Job away = w.finish(w.ops.quietly(Job.Kind.COPY, picks.subList(3, 4), Choice.SKIP));
        Check.same(Job.State.FAILED, away.state());
        Check.same(Collections.singletonList("/4 -> null OFFLINE"), w.ops.results(away).stream().map(QueueTest::show).collect(Collectors.toList()));
        w.close();
    }

    @Test
    public void workOfAnotherPart() throws Exception {
        w.a.file("/in/f", "f", 1000);
        CountDownLatch go = new CountDownLatch(1);
        List<String> changed = Collections.synchronizedList(new ArrayList<>());
        w.ops.listen(new Ops.Listener() {
            @Override
            public void changed(String source, String folder) {
                changed.add(source + folder);
            }
        });
        Job pack = w.ops.work("Packing 1 file", Collections.singletonList(new Spot(w.a, "/in")), Collections.singletonList(new Spot(w.b, "/in.zip")), r -> {
            r.total(2, 100);
            r.begin("/in/f", 100);
            r.moved(50);
            r.done(1);
            try {
                go.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            r.rest();
            r.changed(b, "/");
        });
        w.until(() -> pack.progress().items == 1);
        Check.same("Packing 1 file", pack.title());
        Check.same(50L, pack.progress().bytes);
        Job trash = w.ops.trash(a, list("/in"));
        Thread.sleep(20);
        Check.same(Job.State.QUEUED, trash.state(), "the work still reads it");
        go.countDown();
        done(pack);
        done(trash);
        Check.that(changed.contains(b + "/"), changed.toString());
        Check.that(!pack.canUndo() && !pack.canRetry(), "only the part itself could");

        Job bad = w.finish(w.ops.work("Bad", Collections.emptyList(), Collections.emptyList(), r -> {
            throw new SourceException(SourceException.Kind.DAMAGED, "The archive ends too early.");
        }));
        Check.same(Job.State.FAILED, bad.state());
        Check.same("DAMAGED The archive ends too early.", bad.problems().get(0).why + " " + bad.problems().get(0).detail);

        Job stopped = w.ops.work("Endless", Collections.emptyList(), Collections.emptyList(), r -> {
            while (true) {
                r.rest();
                Thread.yield();
            }
        });
        w.until(() -> stopped.state() == Job.State.RUNNING);
        stopped.stop();
        w.rest();
        Check.same(Job.State.STOPPED, stopped.state());
        w.close();
    }

    @Test
    public void theNumbersAreRightAtTheEnd() throws Exception {
        for (int i = 0; i < 20; i++) w.a.file("/in/" + i % 3 + "/" + i, new byte[i * 1000], 1000);
        w.b.folder("/out");
        for (boolean move : new boolean[] {false, true}) {
            Job job = done(move ? w.ops.move(a, list("/in"), b, "/out/second") : w.ops.copy(a, list("/in"), b, "/out"));
            Progress.Now p = job.progress();
            Check.same(190_000L, p.allBytes);
            Check.same(190_000L, p.bytes);
            Check.same(p.allItems, p.items);
            Check.same(1f, p.part);
        }
        w.close();
    }
}
