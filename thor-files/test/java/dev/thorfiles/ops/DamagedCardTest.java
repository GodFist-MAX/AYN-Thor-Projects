package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A FAT32 card with bad spots. Linux leaves names that it can't read out of a folder's list and says nothing. Then it deletes
 * the folder with them, as if it were empty.
 */
public final class DamagedCardTest {
    private static final long TIME = 1_000_000;

    /** One file can't be read, and the card doesn't show another one any more. */
    private static World world() {
        World w = new World();
        w.a.bad = w.b.bad = SourceException.Kind.DAMAGED;
        w.a.file("/Photos/a/1", "one", TIME).file("/Photos/b/2", "two", TIME).file("/Photos/c/3", "three", TIME)
                .file("/Photos/c/4", "four", TIME).file("/Photos/d/deep/5", "five", TIME);
        w.a.unreadable.add("/Photos/b/2");
        w.a.hidden.add("/Photos/c/4");
        w.b.folder("/out");
        return w;
    }

    private static Job move(World w) {
        return w.ops.move(w.a.id(), Collections.singletonList("/Photos"), w.b.id(), "/out");
    }

    private static List<String> told(Job job) {
        List<String> all = new ArrayList<>();
        for (Problem p : job.problems()) all.add(p.why + " " + p.path);
        return all;
    }

    private static final String MOVED = "a/Photos/b/2=two, a/Photos/c/4=four, a/Photos/d/deep/, "
            + "b/out/Photos/a/1=one, b/out/Photos/b/, b/out/Photos/c/3=three, b/out/Photos/d/deep/5=five";

    @Test
    public void itsFoldersStay() throws Exception {
        World w = world();
        Job job = w.finish(move(w));
        Check.same(MOVED, w.files(), World.story(job));
        Check.same("[DAMAGED /Photos/b/2, FOLDERS_STAY null]", told(job).toString());
        Check.same(1, job.failed());
        w.close();
    }

    @Test
    public void alsoAfterACrash() throws Exception {
        World first = world();
        first.finish(move(first));
        int points = first.script.points();
        first.close();
        for (int p = 1; p <= points; p++) {
            World w = world();
            w.crashAt(p);
            Job job = move(w);
            w.rest();
            w.restart();
            Job now = w.ops.job(job.id);
            if (now == null) {
                w.close();
                continue; // Nothing of it was on disk yet.
            }
            w.ops.goOn(now);
            w.rest();
            Check.same(MOVED, w.files(), "ended at " + p + World.story(now));
            Check.same("[DAMAGED /Photos/b/2, FOLDERS_STAY null]", told(now).toString(), "ended at " + p + World.story(now));
            w.close();
        }
    }

    /** The second try knows what the first one has found out. */
    @Test
    public void alsoWhenItIsTriedAgain() throws Exception {
        World w = world();
        Job job = w.finish(move(w));
        w.a.unreadable.clear();
        Job again = w.finish(w.ops.retry(job));
        Check.same("a/Photos/b/, a/Photos/c/4=four, a/Photos/d/deep/, b/out/Photos/a/1=one, b/out/Photos/b/2=two, b/out/Photos/c/3=three, "
                + "b/out/Photos/d/deep/5=five", w.files(), World.story(w));
        Check.same("[FOLDERS_STAY null]", told(again).toString());
        w.close();
    }

    @Test
    public void aFolderThatCantBeListed() throws Exception {
        World w = world();
        w.a.unreadable.add("/Photos/b");
        Job job = w.finish(move(w));
        Check.same("a/Photos/a/, a/Photos/b/2=two, a/Photos/c/4=four, a/Photos/d/deep/, b/out/Photos/a/1=one, b/out/Photos/c/3=three, "
                + "b/out/Photos/d/deep/5=five", w.files(), World.story(job));
        Check.same("[DAMAGED /Photos/b, FOLDERS_STAY null]", told(job).toString());
        w.close();
    }

    /** What is left in a folder is told, whatever else is wrong with its card. */
    @Test
    public void somethingNewInIt() throws Exception {
        World w = world();
        w.a.hidden.clear();
        Job job = move(w);
        w.finish(job);
        Check.that(!told(job).contains("NOT_EMPTY /Photos/c"), World.story(job));
        w.close();

        World x = world();
        int point = 0;
        for (boolean found = false; !found; ) {
            x.close();
            x = world();
            World y = x;
            y.script.at(++point, () -> {
                if (y.b.has("/out/Photos/c") && y.a.has("/Photos/c/3")) y.a.file("/Photos/c/new", "new", TIME);
            });
            job = y.finish(move(y));
            found = y.a.has("/Photos/c/new");
            if (found) Check.that(told(job).contains("NOT_EMPTY /Photos/c"), World.story(job));
        }
        x.close();
    }

    /** The damage is where the copies go. The originals lie on another card, and their folders can go. */
    @Test
    public void theOtherCardIsDamaged() throws Exception {
        World w = world();
        w.a.hidden.clear();
        w.a.unreadable.clear();
        w.b.unreadable.add("/out/Photos/b/2");
        Job job = w.finish(move(w));
        Check.same("a/Photos/b/2=two, b/out/Photos/a/1=one, b/out/Photos/b/, b/out/Photos/c/3=three, b/out/Photos/c/4=four, "
                + "b/out/Photos/d/deep/5=five", w.files(), World.story(job));
        // Nobody can compare the copy any more, so it is in the trash there.
        Check.same("[two]", w.bin().toString());
        Check.same("[NOT_SAME /out/Photos/b/2, DAMAGED /Photos/b/2]", told(job).toString());
        Check.that(!job.untidy, World.story(job));

        w.b.unreadable.clear();
        w.b.hidden.add("/out/Photos/c/theirs");
        w.b.file("/out/Photos/c/theirs", "theirs", TIME);
        Job undo = w.finish(w.ops.undo(job));
        Check.same("a/Photos/a/1=one, a/Photos/b/2=two, a/Photos/c/3=three, a/Photos/c/4=four, a/Photos/d/deep/5=five, "
                + "b/out/Photos/a/, b/out/Photos/b/, b/out/Photos/c/theirs=theirs, b/out/Photos/d/deep/", w.files(), World.story(w));
        Check.same("[FOLDERS_STAY null]", told(undo).toString());
        w.close();
    }

    @Test
    public void deletedOnPurpose() throws Exception {
        World w = world();
        w.finish(move(w));
        w.finish(w.ops.delete(w.a.id(), Collections.singletonList("/Photos"), true));
        Check.that(!w.a.has("/Photos"), w.files() + World.story(w));
        w.close();
    }

    @Test
    public void saysWhichPlace() {
        String said = Phrases.why(new Problem(Problem.Why.FOLDERS_STAY, "nobody", null, "nobody", null, null));
        Check.same("The place has damaged spots. Its folders stay, because they may hold files that it no longer shows. Copying from there is safer than moving.", said);
    }
}
