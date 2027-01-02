package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceContract;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * The app ends at every single point of every kind of work: before and after each thing that it does to a place. After the
 * next start, nothing may be lost or half done, and the work can go on, be undone, or stay as it is.
 */
public final class CrashTest {
    private interface Setup {
        void make(World w);
    }

    private interface Action {
        Job start(World w);
    }

    private static final byte[] BIG = SourceContract.bytes(600_000, 7), OTHER = SourceContract.bytes(300_000, 8);

    /** A folder with everything in it that is special in some way. */
    private static void tree(World w) {
        w.a.file("/in/one.txt", "one", 1_000_000).file("/in/big.bin", BIG, 2_000_000).file("/in/empty", "", 3_000_000)
                .folder("/in/nothing").file("/in/sub/two.txt", "two", 4_000_000).file("/in/sub/deep/three.txt", "three", 5_000_000)
                .file("/other.txt", "other", 6_000_000).folder("/out");
        w.b.folder("/out");
    }

    /** The same, and some of it is at the target already. */
    private static void full(World w, MemorySource target) {
        tree(w);
        target.file("/out/in/one.txt", "old one", 7_000_000).file("/out/in/sub/two.txt", OTHER, 8_000_000)
                .file("/out/in/sub/mine.txt", "mine", 9_000_000).file("/out/other.txt", "old other", 9_500_000);
    }

    private static Choice replace(Question q) {
        return q.kind != Question.Kind.EXISTS ? Choice.GO_ON : q.coming.item.folder && q.there.item.folder ? Choice.MERGE : Choice.REPLACE;
    }

    private static Choice both(Question q) {
        return q.kind != Question.Kind.EXISTS ? Choice.GO_ON : q.coming.item.folder && q.there.item.folder ? Choice.MERGE : Choice.KEEP_BOTH;
    }

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    /** What is true at any time after a start: each file is as it was before or as it will be, and nothing is missing. */
    private static void whole(World w, Map<String, String> before, Map<String, String> after, TreeSet<String> contents, String when) {
        Check.same(Collections.emptyList(), w.parts(), when + ": unfinished files");
        for (Map.Entry<String, String> e : w.tree().entrySet()) {
            String path = e.getKey(), now = e.getValue();
            if (now.equals(before.get(path)) || now.equals(after.get(path))) continue;
            boolean aside = FilePath.name(path).contains(" (") && (before.containsValue(now) || after.containsValue(now));
            Check.that(aside, when + ": " + path + " is " + now);
        }
        TreeSet<String> missing = new TreeSet<>(contents);
        missing.removeAll(w.contents());
        Check.that(missing.isEmpty(), when + ": lost " + missing);
    }

    private static final class Run {
        Map<String, String> before, after;
        TreeSet<String> contents;
        int points;
    }

    private static World world(Setup setup) {
        World w = new World();
        setup.make(w);
        return w;
    }

    private static Run plain(Setup setup, Action action, boolean canUndo) throws Exception {
        World w = world(setup);
        Run r = new Run();
        r.before = w.tree();
        TreeSet<String> had = w.contents();
        Job job = w.finish(action.start(w));
        Check.same(Job.State.DONE, job.state(), "the work without a crash " + job.problems().stream().map(p -> p.why + " " + p.path).collect(Collectors.toList()));
        Check.same(0, job.failed(), "failures");
        r.points = w.script.points();
        r.after = w.tree();
        // What is deleted for good is the only thing that may be gone.
        r.contents = w.contents();
        r.contents.retainAll(had);
        if (canUndo) Check.same(had, r.contents, "what is still there");
        Check.same(Collections.emptyList(), w.parts());
        Check.same(canUndo, job.canUndo(), "can be undone");
        if (canUndo) {
            Job undo = w.finish(w.ops.undo(job));
            Check.same(Job.State.DONE, undo.state());
            Check.same(r.before, w.tree(), "after the undo");
            Check.that(w.binIsClean(), "nothing stays in the trash");
            Job redo = w.finish(w.ops.undo(undo));
            Check.same(Job.State.DONE, redo.state());
            Check.same(r.after, w.tree(), "after the undo of the undo" + World.story(undo) + World.story(redo));
            w.finish(w.ops.undo(redo));
            Check.same(r.before, w.tree(), "after the third undo");
        }
        w.close();
        return r;
    }

    private static void everywhere(Setup setup, Action action) throws Exception {
        everywhere(setup, action, true);
    }

    private static void everywhere(Setup setup, Action action, boolean canUndo) throws Exception {
        Run r = plain(setup, action, canUndo);
        for (int point = 1; point <= r.points; point++) {
            for (int end = 0; end < 3; end++) {
                String when = "after a crash at point " + point + " of " + r.points;
                World w = world(setup);
                w.crashAt(point);
                action.start(w);
                w.rest();
                Check.that(w.script.dead(), "the crash came");
                w.restart();
                whole(w, r.before, r.after, r.contents, when + w.ops.jobs().stream().map(World::story).collect(Collectors.joining()));
                if (w.ops.jobs().isEmpty()) {
                    Check.same(r.before, w.tree(), when + ", nothing had begun");
                    w.close();
                    continue;
                }
                Job job = w.ops.jobs().get(0);
                if (end == 0 && job.canGoOn()) {
                    w.ops.goOn(job);
                    w.rest();
                    Check.same(Job.State.DONE, job.state(), when + " and going on");
                    Check.same(r.after, w.tree(), when + " and going on");
                    whole(w, r.before, r.after, r.contents, when + " and going on");
                }
                if (end == 1 && job.state() == Job.State.INTERRUPTED) {
                    w.ops.leaveIt(job);
                    w.rest();
                    Check.same(Job.State.STOPPED, job.state(), when + " and leaving it");
                    whole(w, r.before, r.after, r.contents, when + " and leaving it");
                }
                if (canUndo && job.canUndo()) {
                    Job undo = w.finish(w.ops.undo(job));
                    Check.same(Job.State.DONE, undo.state(), when + " and undo" + World.story(job) + World.story(undo));
                }
                if (canUndo) {
                    Check.same(r.before, w.tree(), when + " and undo, " + end);
                    Check.that(w.binIsClean(), when + " and undo, " + end + ": something stays in the trash"
                            + w.ops.jobs().stream().map(World::story).collect(Collectors.joining()));
                }
                w.close();
            }
        }
    }

    /** The app ends again and again, also while it cleans up and while it undoes. */
    private static void again(Setup setup, Action action, int rounds) throws Exception {
        Run r = plain(setup, action, true);
        for (int seed = 0; seed < rounds; seed++) {
            Random random = new Random(seed);
            World w = world(setup);
            w.crashAt(1 + random.nextInt(r.points));
            action.start(w);
            w.rest();
            StringBuilder story = new StringBuilder("seed " + seed);
            boolean undoing = false;
            for (int n = 0; n < 6; n++) {
                w.reopen();
                w.crashAt(1 + random.nextInt(r.points));
                w.rest();
                if (!w.script.dead() && !w.ops.jobs().isEmpty()) {
                    Job last = w.ops.jobs().get(0);
                    if (last.state() == Job.State.INTERRUPTED && random.nextInt(3) > 0) {
                        story.append(", go on with ").append(last.kind);
                        w.ops.goOn(last);
                    } else if (last.canUndo()) {
                        story.append(", undo ").append(last.kind);
                        w.ops.undo(last);
                        undoing = true;
                    }
                    w.rest();
                }
                story.append(w.script.dead() ? ", crash" : ", quiet");
                if (!w.script.dead()) break;
            }
            if (w.script.dead()) w.restart();
            w.crashAt(-1);
            whole(w, r.before, r.after, r.contents, story.toString());
            // Whatever the story was, everything can be taken back.
            for (int n = 0; n < 20 && w.ops.undoable() != null; n++) {
                Job last = w.ops.undoable();
                w.finish(w.ops.undo(last));
            }
            for (Job j : w.ops.jobs()) {
                if (j.kind != Job.Kind.UNDO || j.state() == Job.State.DONE) continue;
                story.append(", finish ").append(j);
                if (j.state() == Job.State.INTERRUPTED) w.ops.goOn(j);
                else w.ops.retry(j);
                w.rest();
            }
            Check.same(r.before, w.tree(), story + (undoing ? "" : " (no undo)") + w.ops.jobs().stream().map(World::story).collect(Collectors.joining()));
            w.close();
        }
    }

    // Each kind of work

    @Test(seconds = 300)
    public void copy() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.copy(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void copyOverOldFiles() throws Exception {
        everywhere(w -> {
            full(w, w.b);
            w.user = CrashTest::replace;
        }, w -> w.ops.copy(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void copyBesideOldFiles() throws Exception {
        everywhere(w -> {
            full(w, w.a);
            w.user = CrashTest::both;
        }, w -> w.ops.copy(w.a.id(), list("/in", "/other.txt"), w.a.id(), "/out"));
    }

    @Test(seconds = 300)
    public void copyByThePlaceItself() throws Exception {
        everywhere(w -> {
            full(w, w.a);
            w.a.can(Can.COPY_INSIDE);
            w.user = CrashTest::replace;
        }, w -> w.ops.copy(w.a.id(), list("/in", "/other.txt"), w.a.id(), "/out"));
    }

    @Test(seconds = 300)
    public void moveOnOneDisk() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.a.id(), "/out"));
    }

    @Test(seconds = 300)
    public void moveOnOneDiskOverOldFiles() throws Exception {
        everywhere(w -> {
            full(w, w.a);
            w.user = CrashTest::replace;
        }, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.a.id(), "/out"));
    }

    @Test(seconds = 300)
    public void moveToAnotherPlace() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void moveToAnotherPlaceOverOldFiles() throws Exception {
        everywhere(w -> {
            full(w, w.b);
            w.user = CrashTest::replace;
        }, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"));
    }

    @Test(seconds = 300)
    public void renameInACircle() throws Exception {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("/r/1.txt", "/r/2.txt");
        names.put("/r/2.txt", "/r/3.txt");
        names.put("/r/3.txt", "/r/1.txt");
        names.put("/r/case", "/r/CASE");
        everywhere(w -> {
            w.a.noCase = true;
            w.a.file("/r/1.txt", "1", 1000).file("/r/2.txt", "2", 2000).file("/r/3.txt", "3", 3000).file("/r/case/x", "x", 4000);
        }, w -> w.ops.rename(w.a.id(), names));
    }

    @Test(seconds = 300)
    public void trash() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.trash(w.a.id(), list("/in", "/other.txt")));
    }

    @Test(seconds = 300)
    public void deleteForGood() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.delete(w.a.id(), list("/in"), true), false);
    }

    @Test(seconds = 300)
    public void newThings() throws Exception {
        everywhere(CrashTest::tree, w -> w.ops.newFolder(w.a.id(), "/in/x/y/z"));
        everywhere(CrashTest::tree, w -> w.ops.newFile(w.a.id(), "/in/x/new.txt"));
    }

    @Test(seconds = 300)
    public void againAndAgain() throws Exception {
        again(w -> {
            full(w, w.b);
            w.user = CrashTest::replace;
        }, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"), 400);
        again(w -> {
            full(w, w.a);
            w.user = CrashTest::replace;
        }, w -> w.ops.move(w.a.id(), list("/in", "/other.txt"), w.a.id(), "/out"), 400);
        again(w -> {
            full(w, w.b);
            w.user = CrashTest::replace;
        }, w -> w.ops.copy(w.a.id(), list("/in", "/other.txt"), w.b.id(), "/out"), 400);
    }
}
