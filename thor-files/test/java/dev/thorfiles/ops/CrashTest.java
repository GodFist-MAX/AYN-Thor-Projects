package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.Random;

/**
 * The app ends at every single point of every kind of work: before and after each thing that it does to a place. After the
 * next start, nothing may be lost or half done, and the work can go on, be undone, or stay as it is.
 */
public final class CrashTest {
    private static void everywhere(Cases.Case c) throws Exception {
        for (int point = 1; point <= c.points; point++) {
            for (int end = 0; end < 3; end++) {
                String when = c.name + ", a crash at point " + point + " of " + c.points;
                World w = c.world();
                w.crashAt(point);
                c.start(w);
                w.rest();
                Check.that(w.script.dead(), "the crash came");
                w.restart();
                c.whole(w, when);
                if (w.ops.jobs().isEmpty()) {
                    c.as(c.before, w, when + ", nothing had begun");
                    w.close();
                    continue;
                }
                Job job = w.ops.jobs().get(0);
                if (end == 0 && job.canGoOn()) {
                    w.ops.goOn(job);
                    w.rest();
                    Check.same(Job.State.DONE, job.state(), when + " and going on");
                    c.as(c.after, w, when + " and going on");
                    c.whole(w, when + " and going on");
                }
                if (end == 1 && job.state() == Job.State.INTERRUPTED) {
                    w.ops.leaveIt(job);
                    w.rest();
                    Check.same(Job.State.STOPPED, job.state(), when + " and leaving it");
                    c.whole(w, when + " and leaving it");
                }
                if (c.canUndo) c.takeBack(w, when + " and undo, " + end);
                w.close();
            }
        }
    }

    /** The app ends again and again, also while it cleans up and while it undoes. */
    private static void again(Cases.Case c, int rounds) throws Exception {
        for (int seed = 0; seed < rounds; seed++) {
            Random random = new Random(seed);
            World w = c.world();
            w.crashAt(1 + random.nextInt(c.points));
            c.start(w);
            w.rest();
            StringBuilder story = new StringBuilder(c.name + ", seed " + seed);
            for (int n = 0; n < 6; n++) {
                w.reopen();
                w.crashAt(1 + random.nextInt(c.points));
                w.rest();
                if (!w.script.dead() && !w.ops.jobs().isEmpty()) {
                    Job last = w.ops.jobs().get(0);
                    if (last.state() == Job.State.INTERRUPTED && random.nextInt(3) > 0) {
                        story.append(", go on with ").append(last.kind);
                        w.ops.goOn(last);
                    } else if (last.canUndo()) {
                        story.append(", undo ").append(last.kind);
                        w.ops.undo(last);
                    }
                    w.rest();
                }
                story.append(w.script.dead() ? ", crash" : ", quiet");
                if (!w.script.dead()) break;
            }
            if (w.script.dead()) w.restart();
            w.crashAt(-1);
            c.whole(w, story.toString());
            // Whatever the story was, everything can be taken back. An undo that did not get to its end comes first.
            for (Job j : w.ops.jobs()) {
                if (j.kind != Job.Kind.UNDO || j.redo() || j.state() == Job.State.DONE) continue;
                story.append(", finish ").append(j);
                if (j.state() == Job.State.INTERRUPTED) w.ops.goOn(j);
                else w.ops.retry(j);
                w.rest();
            }
            c.takeBack(w, story.toString());
            w.close();
        }
    }

    @Test(seconds = 300)
    public void copy() throws Exception {
        everywhere(Cases.copy());
    }

    @Test(seconds = 300)
    public void copyOverOldFiles() throws Exception {
        everywhere(Cases.copyOverOldFiles());
    }

    @Test(seconds = 300)
    public void copyBesideOldFiles() throws Exception {
        everywhere(Cases.copyBesideOldFiles());
    }

    @Test(seconds = 300)
    public void copyByThePlaceItself() throws Exception {
        everywhere(Cases.copyByThePlaceItself());
    }

    @Test(seconds = 300)
    public void moveOnOneDisk() throws Exception {
        everywhere(Cases.moveOnOneDisk());
    }

    @Test(seconds = 300)
    public void moveOnOneDiskOverOldFiles() throws Exception {
        everywhere(Cases.moveOnOneDiskOverOldFiles());
    }

    @Test(seconds = 300)
    public void moveToAnotherPlace() throws Exception {
        everywhere(Cases.moveToAnotherPlace());
    }

    @Test(seconds = 300)
    public void moveToAnotherPlaceOverOldFiles() throws Exception {
        everywhere(Cases.moveToAnotherPlaceOverOldFiles());
    }

    @Test(seconds = 300)
    public void moveToAPlaceThatChecks() throws Exception {
        everywhere(Cases.moveToAPlaceThatChecks());
    }

    @Test(seconds = 300)
    public void trashOfThePlaceItself() throws Exception {
        everywhere(Cases.trashOfThePlaceItself());
        everywhere(Cases.copyOverOldFilesIntoTheirTrash());
        everywhere(Cases.moveOverOldFilesIntoTheirTrash());
    }

    @Test(seconds = 300)
    public void moveOutOfAPlaceWithItsOwnTrash() throws Exception {
        everywhere(Cases.moveOutOfAPlaceWithItsOwnTrash());
    }

    @Test(seconds = 300)
    public void moveOutOfAPlaceThatGivesNothingBack() throws Exception {
        everywhere(Cases.moveOutOfAPlaceThatGivesNothingBack());
    }

    @Test(seconds = 300)
    public void renameInACircle() throws Exception {
        everywhere(Cases.renameInACircle());
    }

    @Test(seconds = 300)
    public void trash() throws Exception {
        everywhere(Cases.trash());
    }

    @Test(seconds = 300)
    public void deleteForGood() throws Exception {
        everywhere(Cases.deleteForGood());
    }

    @Test(seconds = 300)
    public void newThings() throws Exception {
        everywhere(Cases.newFolder());
        everywhere(Cases.newFile());
    }

    @Test(seconds = 300)
    public void againAndAgain() throws Exception {
        again(Cases.moveToAnotherPlaceOverOldFiles(), 400);
        again(Cases.moveOnOneDiskOverOldFiles(), 400);
        again(Cases.copyOverOldFiles(), 400);
        again(Cases.copyOverOldFilesIntoTheirTrash(), 200);
        again(Cases.moveOverOldFilesIntoTheirTrash(), 200);
        again(Cases.moveOutOfAPlaceWithItsOwnTrash(), 400);
        again(Cases.moveOutOfAPlaceThatGivesNothingBack(), 400);
    }
}
