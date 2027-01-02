package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What a job does once a place that was away is back, or after the app was. */
public final class BackAgainTest {
    private static final long TIME = 1_000_000;

    private static Job copy(World w) {
        return w.ops.copy(w.a.id(), Collections.singletonList("/in"), w.b.id(), "/out");
    }

    private static List<String> told(Job job) {
        List<String> all = new ArrayList<>();
        for (Problem p : job.problems()) all.add(p.why + " " + p.path);
        return all;
    }

    private static World world() {
        World w = new World();
        w.a.file("/in/1", "one", TIME).file("/in/2", "two", TIME).file("/in/sub/3", "three", TIME);
        w.b.folder("/out");
        return w;
    }

    /** The card is away from the moment in which the first copy is there until all of this has happened. */
    private static Job away(World w, Runnable meanwhile) throws Exception {
        boolean[] over = {false};
        for (int p = 1; p < 200; p++) {
            w.script.at(p, () -> {
                if (over[0] || !w.b.has("/out/in/1")) return;
                over[0] = true;
                w.a.offline = true;
            });
        }
        Job job = copy(w);
        w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
        Check.same(Job.State.OFFLINE, job.state());
        meanwhile.run();
        w.a.offline = false;
        w.ops.poke();
        return w.finish(job);
    }

    @Test
    public void whatIsNewIsTold() throws Exception {
        World w = world();
        w.b.file("/out/in/theirs", "theirs", TIME); // The folders become one.
        Job job = away(w, () -> w.a.file("/in/new", "new", TIME).file("/in/sub/deep/4", "four", TIME));
        Check.same("[NOT_LISTED /in/new, NOT_LISTED /in/sub/deep]", sorted(told(job)), World.story(job));
        Check.same(Job.State.DONE, job.state());
        Job again = w.finish(w.ops.retry(job));
        Check.same("[]", told(again).toString());
        Check.same("b/out/in/1=one, b/out/in/2=two, b/out/in/new=new, b/out/in/sub/3=three, b/out/in/sub/deep/4=four, b/out/in/theirs=theirs",
                w.files().substring(w.files().indexOf("b/out")), World.story(w));
        w.close();
    }

    private static String sorted(List<String> all) {
        Collections.sort(all);
        return all.toString();
    }

    @Test
    public void nothingWasAway() throws Exception {
        World w = world();
        boolean[] over = {false};
        for (int p = 1; p < 200; p++) {
            w.script.at(p, () -> {
                if (over[0] || !w.b.has("/out/in")) return;
                over[0] = true;
                w.a.file("/in/new", "new", TIME);
            });
        }
        Job job = w.finish(copy(w));
        Check.that(over[0], "never new");
        Check.same("[]", told(job).toString());
        w.close();
    }

    /** All that could be copied is there, so the job is over. It only can't say whether that was all. */
    @Test
    public void theFolderCantBeListedAnyMore() throws Exception {
        World w = world();
        w.a.bad = SourceException.Kind.DENIED;
        Job job = away(w, () -> w.a.unreadable.add("/in/sub"));
        Check.same("[DENIED /in/sub]", told(job).toString(), World.story(job));
        Check.same(Job.State.DONE, job.state());
        w.close();
    }

    @Test
    public void theFolderIsGone() throws Exception {
        World w = world();
        Job job = away(w, () -> {
            w.a.remove("/in/sub/3");
            w.a.remove("/in/sub");
        });
        Check.same("[NOT_FOUND /in/sub/3]", told(job).toString(), World.story(job));
        w.close();
    }

    /** A server sends the whole list or says that it couldn't, and each list takes time. */
    @Test
    public void aServerIsNotAskedAgain() throws Exception {
        World w = world();
        w.a.can(Can.FAR);
        Job job = away(w, () -> w.a.file("/in/new", "new", TIME));
        Check.same("[]", told(job).toString(), World.story(job));
        w.close();
    }

    /** The app ends at any point, and something new comes before it goes on. Nothing is told twice, and nothing is missed. */
    @Test
    public void afterACrash() throws Exception {
        World first = world();
        first.finish(copy(first));
        int points = first.script.points();
        first.close();
        int began = 0;
        for (int p = 1; p <= points; p++) {
            World w = world();
            w.crashAt(p);
            Job job = copy(w);
            w.rest();
            w.restart();
            w.a.file("/in/sub/new", "new", TIME);
            Job now = w.ops.job(job.id);
            if (now != null && now.canGoOn()) {
                w.ops.goOn(now);
                w.rest();
                boolean there = w.b.has("/out/in/sub/new");
                Check.same(there ? "[]" : "[NOT_LISTED /in/sub/new]", told(now).toString(), "ended at " + p + World.story(now));
                if (!there) began++;
            }
            w.close();
        }
        Check.that(began > 5, "only " + began);
    }

    /** A file that came back by itself needs its card. What was only copied doesn't, so that is first done without it. */
    @Test
    public void undoWaitsForTheOriginals() throws Exception {
        for (String stuck : new String[] {"/in/1", "/in/2"}) {
            World w = new World();
            w.a.file("/in/1", "one", TIME).file("/in/2", "two", TIME);
            w.b.folder("/out");
            w.a.stuck.add(stuck);
            Job job = w.finish(w.ops.move(w.a.id(), Collections.singletonList("/in"), w.b.id(), "/out"));
            Check.same("[ORIGINAL_STAYS " + stuck + "]", told(job).toString(), World.story(job));
            w.a.offline = true;
            Job undo = w.ops.undo(job);
            w.until(() -> undo.state() == Job.State.OFFLINE || !undo.alive);
            Check.same(Job.State.OFFLINE, undo.state(), stuck + World.story(undo));
            w.a.offline = false;
            w.ops.poke();
            w.rest();
            Check.same(Job.State.DONE, undo.state());
            Check.same(0, undo.failed(), stuck + World.story(undo));
            Check.same("a/in/1=one, a/in/2=two, b/out/", w.files(), stuck + World.story(undo));
            w.close();
        }
    }
}
