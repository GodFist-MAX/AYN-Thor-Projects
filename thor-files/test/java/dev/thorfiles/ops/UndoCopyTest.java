package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.SourceContract;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Before the undo of a copy deletes it for good, it is compared with its original. What is too big for that goes to the trash
 * unread, and the message says so.
 */
public final class UndoCopyTest {
    private static final long TIME = 1_000_000;
    private static final int LIMIT = 1000;
    private static final byte[] FILM = SourceContract.bytes(5000, 3), OTHER = SourceContract.bytes(5000, 4);
    private static final String GONE = "Undone: the copy of “film.mkv” is gone", BINNED = "Undone: the copy of “film.mkv” is in the trash";

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private static World world() {
        World w = new World();
        w.compared(LIMIT);
        w.a.file("/in/film.mkv", FILM, TIME);
        w.b.folder("/out");
        return w;
    }

    private static Job done(World w, Job job) throws Exception {
        w.finish(job);
        Check.same(Job.State.DONE, job.state(), World.story(job));
        Check.same(0, job.failed(), World.story(job));
        return job;
    }

    private static Job copy(World w, String path) throws Exception {
        return done(w, w.ops.copy(w.a.id(), list(path), w.b.id(), "/out"));
    }

    private static int opened(World w) {
        return w.a.opened.get() + w.b.opened.get();
    }

    private static List<Problem.Why> whys(Job job) {
        return job.problems().stream().map(p -> p.why).collect(Collectors.toList());
    }

    @Test
    public void aBigOneGoesToTheTrashUnread() throws Exception {
        World w = world();
        Map<String, String> before = w.tree();
        Job copy = copy(w, "/in/film.mkv");
        Map<String, String> after = w.tree();
        int read = opened(w);
        Job undo = done(w, w.ops.undo(copy));
        Check.same(read, opened(w), "nobody reads it");
        Check.same(before, w.tree());
        Check.same(1, w.bin().size(), World.story(w));
        Check.same(BINNED, Phrases.end(undo));
        Check.same(list("UNREAD"), whys(undo).stream().map(Enum::name).collect(Collectors.toList()), "the list says why");
        Check.same(0, undo.notes(), "the message has said it, so there is nothing else to look at");
        Job redo = done(w, w.ops.undo(undo));
        Check.same(after, w.tree(), "it comes back from there");
        Check.same(0, w.bin().size());
        Job again = done(w, w.ops.undo(redo));
        Check.same(before, w.tree());
        Check.same(BINNED, Phrases.end(again));
        w.kill();
        w.restart();
        Check.same(BINNED, Phrases.title(w.ops.jobs().get(0)), "also after the next start");
        w.close();
    }

    @Test
    public void aSmallOneIsCompared() throws Exception {
        for (boolean same : new boolean[] {true, false}) {
            World w = world();
            w.compared(FILM.length);
            Job copy = copy(w, "/in/film.mkv");
            if (!same) w.b.file("/out/film.mkv", OTHER, TIME);
            int read = opened(w);
            Job undo = done(w, w.ops.undo(copy));
            Check.same(read + 2, opened(w), "both are read");
            Check.that(!w.b.has("/out/film.mkv"), World.story(w));
            Check.same(same ? 0 : 1, w.bin().size(), World.story(w));
            Check.same(same ? GONE : BINNED + ". There is something to know about it.", Phrases.end(undo));
            Check.same(same ? list() : list("NOT_SAME"), whys(undo).stream().map(Enum::name).collect(Collectors.toList()));
            w.close();
        }
    }

    /** Another app has changed the original, so this copy is the last one of what it was. */
    @Test
    public void theOriginalIsAnotherOneNow() throws Exception {
        for (long time : new long[] {TIME, TIME + 60_000}) {
            World w = world();
            w.compared(FILM.length);
            Job copy = copy(w, "/in/film.mkv");
            w.a.file("/in/film.mkv", OTHER, time);
            Job undo = done(w, w.ops.undo(copy));
            Check.same(Collections.singletonList(Problem.Why.NOT_SAME), whys(undo), World.story(w));
            Check.same(1, w.bin().size(), World.story(w));
            w.close();
        }
    }

    /** Without a trash, there is only the comparison, however long that takes. */
    @Test
    public void whereThereIsNoTrash() throws Exception {
        for (boolean same : new boolean[] {true, false}) for (boolean full : new boolean[] {true, false}) {
            World w = world();
            Map<String, String> before = w.tree();
            Job copy = copy(w, "/in/film.mkv");
            if (!same) w.b.file("/out/film.mkv", OTHER, TIME);
            if (full) w.room(0);
            else w.b.cannot(Can.MOVE);
            Job undo = done(w, w.ops.undo(copy));
            if (same) {
                Check.same(before, w.tree(), World.story(w));
                Check.same(GONE, Phrases.end(undo));
            } else {
                Check.that(Arrays.equals(OTHER, w.b.data("/out/film.mkv")), World.story(w));
                Check.same(Collections.singletonList(Problem.Why.KEPT_CHANGED), whys(undo));
            }
            Check.same(0, w.bin().size(), World.story(w));
            w.close();
        }
    }

    @Test
    public void theMessageCountsThem() throws Exception {
        World w = world();
        w.a.file("/in/two.mkv", OTHER, TIME).file("/in/one.txt", "1", TIME).file("/in/two.txt", "2", TIME);
        Job folder = copy(w, "/in");
        Check.same("Undone: the copy of “in” is gone. 2 copies are in the trash", Phrases.end(done(w, w.ops.undo(folder))));
        Job several = done(w, w.ops.copy(w.a.id(), list("/in/film.mkv", "/in/one.txt"), w.b.id(), "/out"));
        Check.same("Undone: the copies of 2 items are gone. 1 copy is in the trash", Phrases.end(done(w, w.ops.undo(several))));
        Job films = done(w, w.ops.copy(w.a.id(), list("/in/film.mkv", "/in/two.mkv"), w.b.id(), "/out"));
        Check.same("Undone: the copies of 2 items are in the trash", Phrases.end(done(w, w.ops.undo(films))));
        w.close();
    }

    @Test
    public void ofAMove() throws Exception {
        World w = world();
        Map<String, String> before = w.tree();
        Job move = done(w, w.ops.move(w.a.id(), list("/in/film.mkv"), w.b.id(), "/out"));
        Job undo = done(w, w.ops.undo(move));
        Check.same(before, w.tree(), World.story(w));
        // The original was deleted when its copy was whole, so the copy is what moves back.
        Check.same("Undone: “film.mkv” is back", Phrases.end(undo));
        Check.same(0, w.bin().size(), World.story(w));
        w.close();
    }

    /** Here the original comes back from the trash of its place, and the copy is one too many. */
    @Test
    public void ofAMoveOutOfAPlaceWithItsOwnTrash() throws Exception {
        World w = world();
        w.a.can(Can.TRASH);
        Map<String, String> before = w.tree();
        Job move = done(w, w.ops.move(w.a.id(), list("/in/film.mkv"), w.b.id(), "/out"));
        Job undo = done(w, w.ops.undo(move));
        Check.same(before, w.tree(), World.story(w));
        Check.same("Undone: “film.mkv” is back. 1 copy is in the trash", Phrases.end(undo));
        Check.same(1, w.bin().size(), World.story(w));
        w.close();
    }

    /** What came out of a private place is never left in a trash that anybody can look into. */
    @Test
    public void outOfAPrivatePlace() throws Exception {
        World w = world();
        w.a.can(Can.PRIVATE);
        w.user = q -> Choice.GO_ON;
        Map<String, String> before = w.tree();
        Job undo = done(w, w.ops.undo(copy(w, "/in/film.mkv")));
        Check.same(before, w.tree(), World.story(w));
        Check.same(0, w.bin().size(), World.story(w));
        Check.same("Undone: the copy of 1 item is gone", Phrases.end(undo));
        w.close();
    }

    /** The app ends at every point of the undo. Whatever happens then, both films are somewhere, and the message counts right. */
    @Test(seconds = 300)
    public void aCrashWhileItIsTakenBack() throws Exception {
        for (boolean own : new boolean[] {false, true}) {
            World one = crashing(own);
            Job first = copy(one, "/in");
            one.script.revive();
            done(one, one.ops.undo(first));
            int points = one.script.points();
            one.close();
            Lab.each(points, i -> {
                String when = "a crash at point " + (i + 1) + " of " + points + (own ? ", with a trash of its own" : "");
                World w = crashing(own);
                Map<String, String> before = w.tree();
                Job copy = copy(w, "/in");
                w.script.revive();
                w.crashAt(i + 1);
                w.ops.undo(copy);
                w.rest();
                Check.that(w.script.dead(), when);
                w.restart();
                Job last = w.ops.jobs().get(0);
                if (last.kind != Job.Kind.UNDO) last = w.ops.undo(last);
                else if (last.canGoOn()) w.ops.goOn(last);
                w.rest();
                Check.same(Job.State.DONE, last.state(), when + World.story(w));
                Check.same(before, w.tree(), when + World.story(w));
                Check.same(Collections.emptyList(), w.parts(), when);
                Check.same(2, w.bin().size(), when + World.story(w));
                Check.same("Undone: the copy of “in” is gone. 2 copies are in the trash", Phrases.title(last), when + World.story(w));
                w.close();
            });
        }
    }

    private static World crashing(boolean own) {
        World w = world();
        w.a.file("/in/two.mkv", OTHER, TIME).file("/in/one.txt", "1", TIME);
        if (own) w.b.can(Can.TRASH);
        return w;
    }

    /** A move ended between its two halves, and the copy was played on with. It isn't lost, and the user hears where it is. */
    @Test
    public void theCopyOfAnInterruptedMoveWasChanged() throws Exception {
        World one = world();
        done(one, one.ops.move(one.a.id(), list("/in/film.mkv"), one.b.id(), "/out"));
        int points = one.script.points(), told = 0;
        one.close();
        for (int point = 1; point <= points; point++) for (boolean goOn : new boolean[] {true, false}) {
            World w = world();
            w.crashAt(point);
            w.ops.move(w.a.id(), list("/in/film.mkv"), w.b.id(), "/out");
            w.rest();
            w.restart();
            if (w.ops.jobs().isEmpty() || !w.a.has("/in/film.mkv") || !w.b.has("/out/film.mkv") || w.b.data("/out/film.mkv").length == 0) {
                w.close();
                continue;
            }
            w.b.file("/out/film.mkv", OTHER, TIME);
            Job job = w.ops.jobs().get(0);
            if (goOn) w.ops.goOn(job);
            else w.ops.leaveIt(job);
            w.rest();
            String when = "a crash at point " + point + " of " + points + (goOn ? ", and it goes on" : ", and it is left") + World.story(w);
            byte[] now = w.b.has("/out/film.mkv") ? w.b.data("/out/film.mkv") : new byte[0];
            boolean stays = Arrays.equals(OTHER, now);
            Check.that(stays || w.bin().size() == 1, when);
            if (!stays) {
                Check.that(whys(job).contains(Problem.Why.NOT_SAME), when);
                told++;
            }
            w.close();
        }
        Check.that(told >= 2, "it happened " + told + " times");
    }
}
