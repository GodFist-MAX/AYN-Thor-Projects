package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;

import java.io.IOException;
import java.util.function.Function;

/**
 * What can come in the way of every kind of work, at every moment: a full disk, a card that is pulled, a connection that
 * drops, a lock, a stop and a pause. No file may be lost or half written, and the work can be finished or taken back.
 */
public final class TroubleTest {
    private static String when(Cases.Case c, String what, int point, int way) {
        return c.name + ", " + what + " at point " + point + " of " + c.points + ", way " + way;
    }

    // A full disk

    private static void full(Cases.Case c, int room, int way) throws Exception {
        String when = c.name + ", room for " + room + " bytes, way " + way;
        World w = c.world();
        // Without one and without room for it, nothing could be replaced, and the user is asked something else.
        w.a.folder("/.thorfiles/trash");
        w.b.folder("/.thorfiles/trash");
        w.room(room);
        Function<Question, Choice> user = w.user;
        w.all = way == 1;
        w.user = q -> {
            if (q.kind == Question.Kind.ROOM) return way == 3 ? Choice.STOP : Choice.GO_ON;
            if (q.kind != Question.Kind.FULL) return user.apply(q);
            Check.that(q.first != null && q.source != null, when + ": says what doesn't fit");
            if (way != 2) return way == 1 ? Choice.SKIP : Choice.STOP;
            w.room(1 << 20);
            return Choice.RETRY;
        };
        Job job = w.finish(c.start(w));
        boolean asked = w.asked.stream().anyMatch(q -> q.kind == Question.Kind.FULL || way == 3 && q.kind == Question.Kind.ROOM);
        c.whole(w, when);
        if (!asked || way == 2) {
            Check.same(Job.State.DONE, job.state(), when);
            c.as(c.after, w, when);
        } else if (way != 1) {
            Check.same(Job.State.STOPPED, job.state(), when);
        } else {
            Check.that(job.failed() > 0 && job.state().ended(), when + World.story(w));
            // A folder in a place with its own trash stays as a whole when something in it didn't fit.
            for (Problem p : job.problems()) {
                Check.that(p.why == Problem.Why.NO_SPACE || p.why == Problem.Why.NOT_WHOLE || p.why.note(), when + World.story(w));
            }
            Check.same(1L, w.asked.stream().filter(q -> q.kind == Question.Kind.FULL).count(), when + ": asked once");
            w.room(1 << 20);
            Job again = w.finish(w.ops.retry(job));
            Check.that(again.state() == Job.State.DONE && again.failed() == 0 && !job.canRetry(), when + World.story(w));
            c.as(c.after, w, when + " and a second try");
        }
        c.takeBack(w, when + " and undo");
        w.close();
    }

    @Test(seconds = 300)
    public void fullDisk() throws Exception {
        int[] rooms = {0, 1, 2, 3, 4, 5, 8, 9, 20, 40, 100, 262_143, 262_144, 300_000, 524_288, 599_999, 600_000, 600_001, 600_002,
                    600_003, 600_005, 600_006, 600_007, 600_010, 600_011, 600_012, 600_020, 600_040, 600_100, 900_000};
        for (Cases.Case c : Cases.copying()) Lab.each(rooms.length * 4, i -> full(c, rooms[i / 4], i % 4));
    }

    // A card that is pulled, a server that doesn't answer any more

    private static void away(Cases.Case c, boolean first, int point, int way) throws Exception {
        String when = when(c, (first ? "the first" : "the second") + " place goes away", point, way);
        World w = c.world();
        MemorySource s = first ? w.a : w.b;
        if (way == 1 || way == 2) w.ops.options.patience = -1;
        w.script.at(point, () -> s.offline = true);
        Job job = c.start(w);
        w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
        boolean gone;
        synchronized (w.ops) {
            gone = job.state() != Job.State.DONE;
        }
        if (way == 3) job.stop();
        if (way == 4) {
            w.kill();
            w.restart();
        }
        if (way == 3 || way == 4) w.rest();
        s.offline = false;
        w.ops.poke();
        w.rest();
        c.whole(w, when);
        if (way == 0) Check.same(Job.State.DONE, job.state(), when);
        if (way == 1 && gone) {
            Check.same(Job.State.INTERRUPTED, job.state(), when + World.story(w));
            w.ops.goOn(job);
            w.rest();
        }
        if (way == 0 || way == 1) c.as(c.after, w, when);
        if (way == 4) {
            for (Job j : w.ops.jobs()) {
                if (!j.canGoOn()) continue;
                w.finish(w.ops.undo(j) == null ? j : j);
                w.ops.leaveIt(j);
                w.rest();
            }
        }
        if (c.canUndo) c.takeBack(w, when + " and undo");
        w.close();
    }

    private static void away(Cases.Case c) throws Exception {
        boolean both = c.name.contains("another") || c.name.equals("copy") || c.name.equals("copy over old files");
        Lab.each(c.points * 5, i -> {
            away(c, true, i / 5 + 1, i % 5);
            if (both) away(c, false, i / 5 + 1, i % 5);
        });
    }

    @Test(seconds = 300)
    public void pulledCardWhileCopying() throws Exception {
        away(Cases.copy());
        away(Cases.copyOverOldFiles());
    }

    @Test(seconds = 300)
    public void pulledCardWhileCopyingInItself() throws Exception {
        away(Cases.copyBesideOldFiles());
        away(Cases.copyByThePlaceItself());
    }

    @Test(seconds = 300)
    public void pulledCardWhileMovingToAnother() throws Exception {
        away(Cases.moveToAnotherPlace());
        away(Cases.moveToAnotherPlaceOverOldFiles());
    }

    @Test(seconds = 300)
    public void pulledCardWhileMovingInItself() throws Exception {
        away(Cases.moveOnOneDisk());
        away(Cases.moveOnOneDiskOverOldFiles());
    }

    @Test(seconds = 300)
    public void lostCloudWhileMoving() throws Exception {
        away(Cases.moveToAPlaceThatChecks());
    }

    @Test(seconds = 300)
    public void pulledCardWithATrashOfItsOwn() throws Exception {
        away(Cases.trashOfThePlaceItself());
        away(Cases.copyOverOldFilesIntoTheirTrash());
        away(Cases.moveOverOldFilesIntoTheirTrash());
    }

    @Test(seconds = 300)
    public void pulledCardWhileMovingOutOfItsOwnTrash() throws Exception {
        away(Cases.moveOutOfAPlaceWithItsOwnTrash());
        away(Cases.moveOutOfAPlaceThatGivesNothingBack());
    }

    @Test(seconds = 300)
    public void pulledCardWhileDoingAnythingElse() throws Exception {
        away(Cases.renameInACircle());
        away(Cases.trash());
        away(Cases.deleteForGood());
        away(Cases.newFolder());
        away(Cases.newFile());
    }

    // A card that fails in odd ways for a moment, before Android knows that somebody has pulled it

    /** What the device makes of it: a fault, no idea, and after the first error Linux lets a card only be read. */
    private static final IOException[] ODD = {
            new SourceException(SourceException.Kind.DAMAGED, "a fault"), new IOException("something else"),
            new SourceException(SourceException.Kind.DENIED, "it can only be read", new IOException("/storage/x: Read-only file system"))};

    private static void failing(Cases.Case c, boolean first, int point, int way) throws Exception {
        String when = when(c, (first ? "the first" : "the second") + " place fails and goes away", point, way);
        World w = c.world();
        MemorySource s = first ? w.a : w.b;
        w.ops.options.watch = 20_000;
        w.script.at(point, () -> s.fault = ODD[way]);
        w.script.at(point + 1 + 5 * way, () -> s.offline = s.fault != null);
        Job job = c.start(w);
        w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
        s.fault = null;
        s.offline = false;
        w.ops.poke();
        w.rest();
        c.whole(w, when);
        Check.same(Job.State.DONE, job.state(), when + World.story(w));
        Check.same(0, job.failed(), when + World.story(w));
        c.as(c.after, w, when);
        if (c.canUndo) c.takeBack(w, when + " and undo");
        w.close();
    }

    @Test(seconds = 300)
    public void failingCard() throws Exception {
        for (Cases.Case c : Cases.all()) {
            boolean both = c.name.contains("another") || c.name.equals("copy") || c.name.equals("copy over old files");
            Lab.each(c.points * ODD.length, i -> {
                failing(c, true, i / ODD.length + 1, i % ODD.length);
                if (both) failing(c, false, i / ODD.length + 1, i % ODD.length);
            });
        }
    }

    /** It only goes away after the job has given up. What is left half done is cleaned up as soon as the card is back. */
    private static void failingLonger(Cases.Case c, boolean first, int point) throws Exception {
        String when = when(c, (first ? "the first" : "the second") + " place fails until the job is over", point, 0);
        World w = c.world();
        MemorySource s = first ? w.a : w.b;
        w.script.at(point, () -> s.fault = ODD[0]);
        Job job = w.finish(c.start(w));
        s.offline = true;
        w.ops.poke();
        w.rest();
        s.fault = null;
        s.offline = false;
        w.ops.poke();
        w.rest();
        c.whole(w, when);
        Check.that(job.state().ended(), when + World.story(w));
        if (c.canUndo) c.takeBack(w, when + " and undo");
        w.close();
    }

    @Test(seconds = 300)
    public void brokenCard() throws Exception {
        for (Cases.Case c : Cases.all()) {
            boolean both = c.name.contains("another") || c.name.equals("copy") || c.name.equals("copy over old files");
            Lab.each(c.points, i -> {
                failingLonger(c, true, i + 1);
                if (both) failingLonger(c, false, i + 1);
            });
        }
    }

    /** A card with a few bad files is watched once, not for each of them. */
    @Test
    public void badFilesDontTakeLong() throws Exception {
        World w = new World();
        w.ops.options.watch = 200;
        w.a.bad = SourceException.Kind.DAMAGED;
        for (int i = 0; i < 12; i++) {
            w.a.file("/in/" + i, "content " + i, 1000);
            if (i % 2 == 0) w.a.unreadable.add("/in/" + i);
        }
        w.b.folder("/out");
        long start = System.nanoTime();
        Job job = w.finish(w.ops.copy(w.a.id(), Cases.list("/in"), w.b.id(), "/out"));
        long ms = (System.nanoTime() - start) / 1_000_000;
        Check.same(Job.State.DONE, job.state(), World.story(w));
        Check.same(6, job.failed(), World.story(w));
        Check.that(ms >= 200 && ms < 900, "six bad files took " + ms + " ms");
        w.close();
    }

    // A place that is locked in the middle of the work

    @Test(seconds = 300)
    public void lockedPlace() throws Exception {
        for (Cases.Case c : Cases.all()) {
            // Every other point, each in two ways.
            Lab.each((c.points + 1) / 2 * 2, i -> locked(c, i / 2 * 2 + 1, i % 2));
        }
    }

    private static void locked(Cases.Case c, int point, int way) throws Exception {
        String when = when(c, "a lock", point, way);
        World w = c.world();
        Function<Question, Choice> user = w.user;
        w.user = q -> {
            if (q.kind != Question.Kind.UNLOCK) return user.apply(q);
            Check.same(w.a.id(), q.source, when);
            Check.same(SourceException.Kind.LOCKED, SourceException.kind(q.cause));
            w.a.closed = null;
            return way == 0 ? Choice.RETRY : Choice.STOP;
        };
        w.script.at(point, () -> w.a.closed = SourceException.Kind.LOCKED);
        Job job = w.finish(c.start(w));
        w.a.closed = null;
        w.ops.poke();
        w.rest();
        c.whole(w, when);
        if (way == 0) {
            Check.same(Job.State.DONE, job.state(), when);
            c.as(c.after, w, when);
        }
        if (c.canUndo) c.takeBack(w, when + " and undo");
        w.close();
    }

    // What the user does

    @Test(seconds = 300)
    public void stopped() throws Exception {
        for (Cases.Case c : Cases.all()) {
            Lab.each(c.points, i -> {
                String when = when(c, "a stop", i + 1, 0);
                World w = c.world();
                w.script.at(i + 1, () -> w.ops.jobs().get(0).stop());
                Job job = w.finish(c.start(w));
                Check.that(job.state() == Job.State.STOPPED || job.state() == Job.State.DONE, when + ": " + job);
                c.whole(w, when);
                if (c.canUndo) c.takeBack(w, when + " and undo");
                w.close();
            });
        }
    }

    /** One after the other, because it looks at how soon the work rests. */
    @Test(seconds = 300)
    public void paused() throws Exception {
        for (Cases.Case c : Cases.all()) {
            for (int point = 1; point <= c.points; point += 3) {
                String when = when(c, "a pause", point, 0);
                World w = c.world();
                w.script.at(point, () -> w.ops.jobs().get(0).pause());
                Job job = c.start(w);
                int before;
                do {
                    before = w.script.points();
                    Thread.sleep(2);
                } while (before != w.script.points() || before < point);
                if (job.alive) {
                    Check.same(Job.State.PAUSED, job.state(), when);
                    Check.that(before < point + 40, when + ": went on for " + (before - point) + " points");
                    job.resume();
                }
                w.rest();
                Check.same(Job.State.DONE, job.state(), when);
                c.as(c.after, w, when);
                w.close();
            }
        }
    }
}
