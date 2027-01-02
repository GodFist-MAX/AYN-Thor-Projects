package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Something else happens to the copy or to the original while a move to another place waits between its two halves, after
 * the app has ended or while a card is away. The content has to be somewhere in the end.
 */
public final class ReviewMoveTest {
    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private interface Meanwhile {
        void happens(World w);
    }

    private static World world(boolean check) {
        World w = new World();
        w.ops.options.checkContent = check;
        w.a.file("/in/save.srm", "my save", 1_000_000);
        w.b.folder("/out");
        return w;
    }

    private static int points(boolean check) throws Exception {
        World w = world(check);
        w.finish(w.ops.move(w.a.id(), list("/in/save.srm"), w.b.id(), "/out"));
        Check.same("b/out/save.srm=my save, a/in/", w.files().replace("a/in/, b/out/save.srm=my save", "b/out/save.srm=my save, a/in/"));
        int n = w.script.points();
        w.close();
        return n;
    }

    /** The place of the original goes away at a point, something happens, it is back, and the job goes on by itself. */
    private static void away(boolean check, Meanwhile what, String say) throws Exception {
        int points = points(check);
        StringBuilder lost = new StringBuilder();
        for (int point = 1; point <= points; point++) {
            World w = world(check);
            w.script.at(point, () -> w.a.offline = true);
            Job job = w.ops.move(w.a.id(), list("/in/save.srm"), w.b.id(), "/out");
            w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
            what.happens(w);
            w.a.offline = false;
            w.ops.poke();
            w.rest();
            if (!w.contents().contains("my save")) lost.append("\nat point ").append(point).append(" of ").append(points).append(": ").append(w.files()).append(World.story(w));
            w.close();
        }
        Check.that(lost.length() == 0, say + lost);
    }

    /** The app ends at a point, starts again, something happens, and the user decides. */
    private static void crash(boolean check, Meanwhile what, boolean goOn, String say) throws Exception {
        int points = points(check);
        StringBuilder lost = new StringBuilder();
        for (int point = 1; point <= points; point++) {
            World w = world(check);
            w.crashAt(point);
            w.ops.move(w.a.id(), list("/in/save.srm"), w.b.id(), "/out");
            w.rest();
            w.restart();
            w.ops.options.checkContent = check;
            if (w.ops.jobs().isEmpty()) {
                w.close();
                continue;
            }
            Job job = w.ops.jobs().get(0);
            what.happens(w);
            if (goOn) w.ops.goOn(job);
            else w.ops.leaveIt(job);
            w.rest();
            if (!w.contents().contains("my save")) lost.append("\nat point ").append(point).append(" of ").append(points).append(": ").append(w.files()).append(World.story(w));
            w.close();
        }
        Check.that(lost.length() == 0, say + lost);
    }

    /** As long as both are there, the user may well delete the copy, for example to begin anew. */
    private static void copyGoes(World w) {
        if (w.a.has("/in/save.srm") && w.b.has("/out/save.srm")) w.b.remove("/out/save.srm");
    }

    /** The same with another file under its name, as from another app that saves there. */
    private static void copyIsReplaced(World w) {
        if (w.a.has("/in/save.srm") && w.b.has("/out/save.srm")) w.b.file("/out/save.srm", "another", 2_000_000);
    }

    /** The copy is there and whole, so the user deletes the original, and the emulator makes a new one. */
    private static void originalIsNew(World w) {
        if (!w.b.has("/out/save.srm") || !"my save".equals(new String(w.b.data("/out/save.srm")))) return;
        w.a.file("/in/save.srm", "new one", 3_000_000);
    }

    @Test(seconds = 120)
    public void theCopyIsDeletedWhileTheCardIsAway() throws Exception {
        away(true, ReviewMoveTest::copyGoes, "The original was deleted although its copy is gone.");
    }

    @Test(seconds = 120)
    public void theCopyIsDeletedWhileTheCardIsAwayWithoutChecks() throws Exception {
        away(false, ReviewMoveTest::copyGoes, "The original was deleted although its copy is gone.");
    }

    @Test(seconds = 120)
    public void theCopyIsReplacedWhileTheCardIsAway() throws Exception {
        away(true, ReviewMoveTest::copyIsReplaced, "The original was deleted although another file is where its copy was.");
    }

    @Test(seconds = 120)
    public void theCopyIsDeletedAfterACrashAndTheMoveGoesOn() throws Exception {
        crash(true, ReviewMoveTest::copyGoes, true, "The original was deleted although its copy is gone.");
    }

    @Test(seconds = 120)
    public void theCopyIsDeletedAfterACrashAndTheMoveGoesOnWithoutChecks() throws Exception {
        crash(false, ReviewMoveTest::copyGoes, true, "The original was deleted although its copy is gone.");
    }

    @Test(seconds = 120)
    public void theOriginalIsNewAfterACrashAndTheMoveIsLeft() throws Exception {
        crash(true, ReviewMoveTest::originalIsNew, false, "The only copy was deleted, although another file has the name of the original.");
    }

    @Test(seconds = 120)
    public void theOriginalIsNewAfterACrashAndTheMoveGoesOn() throws Exception {
        crash(true, ReviewMoveTest::originalIsNew, true, "The only copy was deleted, although another file has the name of the original.");
    }

    /** What a rule began is taken back at the next start, without a word. */
    @Test(seconds = 120)
    public void theOriginalIsNewAfterACrashOfARule() throws Exception {
        StringBuilder lost = new StringBuilder();
        for (int point = 1; point <= 60; point++) {
            World w = world(true);
            w.crashAt(point);
            w.ops.quietly(Job.Kind.MOVE, Collections.singletonList(Way.of(w.a.id(), "/in/save.srm").to(w.b.id(), "/out/save.srm")), Choice.KEEP_BOTH);
            w.rest();
            if (!w.script.dead()) {
                w.close();
                break;
            }
            originalIsNew(w);
            w.restart();
            if (!w.contents().contains("my save")) lost.append("\nat point ").append(point).append(": ").append(w.files()).append(World.story(w));
            w.close();
        }
        Check.that(lost.length() == 0, "The only copy was deleted at the next start, although another file has the name of the original." + lost);
    }
}
