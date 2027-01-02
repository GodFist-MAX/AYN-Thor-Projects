package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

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
        Way quiet = Way.of(a, "/f0").to(b, "/f0");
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
        List<Way> ways = new ArrayList<>();
        for (String n : list("1", "2", "3", "4")) ways.add(Way.of(a, "/" + n).to(b, "/sub/" + n).like(file(w.a, "/" + n)));
        w.a.file("/3", "changed", 9000);
        w.a.unreadable.add("/4");
        Job skip = done(w.ops.quietly(Job.Kind.MOVE, ways, Choice.SKIP));
        Check.same(Arrays.asList("/1 -> /sub/1 null", "/2 -> null null", "/3 -> null CHANGED", "/4 -> null DENIED"),
                w.ops.results(skip).stream().map(QueueTest::show).collect(Collectors.toList()));
        Check.same(0, w.asked.size());
        Job both = done(w.ops.quietly(Job.Kind.MOVE, ways.subList(1, 2), Choice.KEEP_BOTH));
        Check.same(Collections.singletonList("/2 -> /sub/2 (1) null"), w.ops.results(both).stream().map(QueueTest::show).collect(Collectors.toList()));
        w.a.offline = true;
        Job away = w.finish(w.ops.quietly(Job.Kind.COPY, ways.subList(3, 4), Choice.SKIP));
        Check.same(Job.State.FAILED, away.state());
        Check.same(Collections.singletonList("/4 -> null OFFLINE"), w.ops.results(away).stream().map(QueueTest::show).collect(Collectors.toList()));
        w.close();
    }

    private Way into(String path) {
        FileItem i = w.a.has(path) ? file(w.a, path) : new FileItem(path, false, false, 1, 1);
        return Way.of(a, path).like(i);
    }

    private static List<String> say(List<Ops.Result> all) {
        return all.stream().map(r -> (r.done ? "+" : "-") + (r.to != null && Trash.holds(r.to) ? r.path + " -> trash " + r.why : show(r)))
                .collect(Collectors.toList());
    }

    @Test
    public void quietlyIntoTheTrash() throws Exception {
        for (int way = 0; way < 4; way++) {
            w.a.file("/1", "one", 1000).file("/2", "two", 2000).file("/sub/3", "three", 3000).file("/4", "four", 4000);
            List<Way> ways = Arrays.asList(into("/1"), into("/2"), into("/sub/3"), into("/gone"), into("/4").to(b, "/new/4"));
            w.a.file("/2", "changed", 9000);
            if (way == 1) w.a.cannot(Can.MOVE);
            if (way > 1) w.a.can(Can.TRASH, Can.MOVE).tellsNotes = way == 2;
            List<Long> bytes = Collections.synchronizedList(new ArrayList<>());
            List<Integer> items = Collections.synchronizedList(new ArrayList<>());
            List<Ops.Result> all = w.ops.quietly(ways, true, Choice.SKIP, (n, k) -> {
                bytes.add(n);
                items.add(k);
            }, Stop.NEVER);
            List<List<String>> wanted = Arrays.asList(
                    Arrays.asList("+/1 -> trash null", "-/2 -> null CHANGED", "+/sub/3 -> trash null", "-/gone -> null ALREADY_GONE", "+/4 -> /new/4 null"),
                    Arrays.asList("-/1 -> null NO_TRASH", "-/2 -> null CHANGED", "-/sub/3 -> null NO_TRASH", "-/gone -> null ALREADY_GONE", "+/4 -> /new/4 null"),
                    // Only the place itself knows where it puts them.
                    Arrays.asList("+/1 -> null null", "-/2 -> null CHANGED", "+/sub/3 -> null null", "-/gone -> null ALREADY_GONE", "+/4 -> /new/4 null"),
                    Arrays.asList("+/1 -> null OWN_TRASH", "-/2 -> null CHANGED", "+/sub/3 -> null OWN_TRASH", "-/gone -> null ALREADY_GONE", "+/4 -> /new/4 null"));
            Check.same(wanted.get(way), say(all), "way " + way);
            Check.same(0, w.asked.size(), "nobody is asked");
            Check.same(way == 1, w.a.has("/1"));
            Check.that(w.a.has("/2") && !w.a.has("/4") && w.b.has("/new/4"), w.files());
            Check.that(w.ops.jobs().isEmpty() && w.ops.undoable() == null, "whoever asked for it takes it back");
            Check.same(0L, bytes.get(0), "each call counts from the start");
            Check.same(4L, bytes.get(bytes.size() - 1));
            Check.same(5, items.get(items.size() - 1));
            for (int i = 1; i < items.size(); i++) Check.that(items.get(i) >= items.get(i - 1) && bytes.get(i) >= bytes.get(i - 1), items + " " + bytes);
            for (String p : list("/1", "/2", "/sub/3", "/4")) if (w.a.has(p)) w.a.remove(p);
            w.b.remove("/new/4");
        }
        w.close();
    }

    @Test
    public void quietWorkTwiceForTheSameFile() throws Exception {
        w.a.file("/f", "f", 1000);
        List<Way> ways = Arrays.asList(into("/f").to(b, "/1"), into("/f").to(b, "/2"), into("/f"));
        Check.same(Arrays.asList("+/f -> /1 null", "+/f -> /2 null", "+/f -> trash null"), say(w.ops.quietly(ways, false, Choice.SKIP, (n, k) -> { }, Stop.NEVER)));
        Check.same("b/1=f, b/2=f", w.files());
        w.close();
    }

    /** A rule runs as one job, and lets this queue move its files. */
    @Test
    public void quietWorkInsideAnotherJob() throws Exception {
        for (int i = 0; i < 30; i++) w.a.file("/in/" + i, "file " + i, 1000);
        w.a.file("/big", BIG, 1000);
        w.b.folder("/out").folder("/beside");
        List<String> said = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch begun = new CountDownLatch(1), go = new CountDownLatch(1);
        Job rule = w.ops.work("Sorting", Collections.singletonList(new Spot(w.a, "/")), Collections.singletonList(new Spot(w.b, "/out")), r -> {
            begun.countDown();
            await(go);
            for (int i = 0; i < 30; i += 10) {
                List<Way> ways = new ArrayList<>();
                for (int k = i; k < i + 10; k++) ways.add(k % 2 == 0 ? into("/in/" + k).to(b, "/out/" + k) : into("/in/" + k));
                for (Ops.Result x : w.ops.quietly(ways, true, Choice.SKIP, (n, k) -> { }, r.stop())) said.add((x.done ? "+" : "-") + x.path);
            }
        });
        begun.await();
        // This one works with the same files and waits for the rule, which has the only turn.
        Job later = w.ops.copy(a, list("/big"), b, "/beside");
        w.until(() -> later.state() == Job.State.QUEUED);
        Thread.sleep(20);
        go.countDown();
        w.rest();
        Check.same(Job.State.DONE, rule.state(), World.story(rule));
        Check.same(Job.State.DONE, later.state());
        Check.same(30, said.size());
        Check.that(said.stream().allMatch(s -> s.startsWith("+")), said.toString());
        Check.that(w.b.has("/out/28") && !w.a.has("/in/28") && !w.a.has("/in/29") && !w.b.has("/out/29"), w.files());
        Check.same(Arrays.asList(Job.Kind.COPY, Job.Kind.WORK), w.ops.jobs().stream().map(j -> j.kind).collect(Collectors.toList()));
        w.close();
    }

    private static void await(CountDownLatch l) {
        try {
            l.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A job that came before the rule still has the file, and needs the only turn to finish with it. */
    @Test
    public void quietWorkBehindAnEarlierJob() throws Exception {
        w.a.file("/in/f", BIG, 1000).file("/in/g", "g", 1000);
        w.b.folder("/out").folder("/sorted");
        List<Ops.Result> said = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch go = new CountDownLatch(1);
        Gate gate = new Gate(1);
        Job earlier = w.ops.copy(a, list("/in"), b, "/out");
        gate.reached.await();
        // It says nothing about the files that it is going to need, as a rule that finds them one by one.
        Job rule = w.ops.work("Sorting", Collections.emptyList(), Collections.emptyList(), r -> {
            await(go);
            said.addAll(w.ops.quietly(Arrays.asList(into("/in/f").to(b, "/sorted/f"), into("/in/g")), true, Choice.SKIP, (n, k) -> { }, r.stop()));
        });
        w.until(() -> rule.state() == Job.State.RUNNING);
        gate.open.countDown();
        w.until(() -> earlier.state() == Job.State.WAITING);
        go.countDown();
        w.rest();
        Check.same(Job.State.DONE, earlier.state(), World.story(earlier));
        Check.same(Job.State.DONE, rule.state(), World.story(rule));
        Check.same(Arrays.asList("+/in/f -> /sorted/f null", "+/in/g -> trash null"), say(said));
        Check.that(w.b.has("/out/in/f") && w.b.has("/out/in/g") && w.b.has("/sorted/f") && !w.a.has("/in/f") && !w.a.has("/in/g"), w.files());
        w.close();
    }

    @Test
    public void quietWorkPausesAndStopsWithItsJob() throws Exception {
        for (int way = 0; way < 4; way++) {
            int how = way;
            World w = new World();
            w.a.file("/f", BIG, 1000).file("/g", "g", 1000);
            w.b.folder("/out");
            StopSwitch stop = new StopSwitch();
            boolean[] thrown = {false};
            CountDownLatch reached = new CountDownLatch(1), open = new CountDownLatch(1);
            w.script.at(12, () -> {
                reached.countDown();
                await(open);
            });
            List<Way> ways = Arrays.asList(Way.of(w.a.id(), "/f").to(w.b.id(), "/out/f"), Way.of(w.a.id(), "/g").to(w.b.id(), "/out/g"));
            Job rule = w.ops.work("Sorting", Collections.emptyList(), Collections.emptyList(), r -> {
                try {
                    w.ops.quietly(ways, true, Choice.SKIP, (n, k) -> { }, how == 2 ? stop : r.stop());
                } catch (StoppedException e) {
                    thrown[0] = true;
                    throw e;
                }
            });
            reached.await();
            Job inner = w.ops.jobs().get(0);
            Check.that(inner.quiet() && inner != rule, inner.toString());
            if (way == 0) rule.pause();
            if (way == 1) rule.stop();
            if (way == 2) stop.stop();
            if (way == 3) inner.stop();
            if (way == 0) w.until(() -> inner.state() == Job.State.PAUSED);
            open.countDown();
            if (way == 0) {
                Thread.sleep(20);
                Check.same(Job.State.PAUSED, rule.state());
                Check.that(!w.b.has("/out/g"), "nothing goes on during a pause");
                rule.resume();
            }
            w.rest();
            Check.same(way == 0 ? Job.State.DONE : Job.State.STOPPED, rule.state(), "way " + way + World.story(w));
            Check.same(way != 0, thrown[0], "way " + way);
            Check.that(w.parts().isEmpty() && w.a.has("/f") != w.b.has("/out/f") && w.a.has("/g") != w.b.has("/out/g"), "way " + way + ": " + w.files());
            Check.same(way == 0, w.b.has("/out/g"), "way " + way);
            Check.same(1, w.ops.jobs().size(), "way " + way + ": nothing of the quiet work is left in the list");
            w.close();
        }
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
    public void theNumbersGoOnAfterARestart() throws Exception {
        for (int i = 0; i < 20; i++) w.a.file("/in/" + i, new byte[10_000], 1000);
        w.b.folder("/out");
        Gate gate = new Gate(150);
        w.ops.copy(a, list("/in"), b, "/out");
        gate.reached.await();
        w.kill();
        gate.open.countDown();
        w.restart();
        Job job = w.ops.jobs().get(0);
        Check.same(Job.State.INTERRUPTED, job.state());
        w.ops.goOn(job);
        Progress.Now p = done(job).progress();
        Check.same(21, p.allItems);
        Check.same(21, p.items);
        Check.same(200_000L, p.allBytes);
        Check.same(200_000L, p.bytes);
        w.close();
    }

    @Test
    public void expireDeletesWithoutAWord() throws Exception {
        w.a.file("/in/old", "old", 1000).file("/in/new", "new", 2000);
        done(w.ops.trash(a, list("/in/old")));
        done(w.ops.trash(a, list("/in/new")));
        List<Trash.Item> all = Trash.list(w.a, "/", Stop.NEVER);
        Check.same(2, all.size());
        all.removeIf(i -> !i.item.name.equals("old"));
        Job job = done(w.ops.expire(all));
        Check.that(job.quiet() && w.ops.undoable().kind == Job.Kind.TRASH, "nobody hears of it");
        Check.same("[new]", Trash.list(w.a, "/", Stop.NEVER).stream().map(i -> i.item.name).collect(Collectors.toList()).toString());
        // What came into its place in the meantime isn't old.
        List<Trash.Item> rest = Trash.list(w.a, "/", Stop.NEVER);
        w.a.file(rest.get(0).item.path, "newer", 3000);
        w.ops.expire(rest);
        w.rest();
        Check.same(1, Trash.list(w.a, "/", Stop.NEVER).size());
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
