package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Written for the review: the comparison before something goes for good, and the watch over a place that may be leaving. */
public final class ReviewStopTest {
    private static final long TIME = 1_000_000;

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    /** Nothing was interrupted here, so a stop can take the copy back at once. Reading a film of 30 GB twice takes many minutes. */
    @Test
    public void aStopReadsNothing() throws Exception {
        World one = new World();
        one.a.file("/in/film", "the film", TIME);
        one.b.folder("/out");
        one.finish(one.ops.move(one.a.id(), list("/in/film"), one.b.id(), "/out"));
        int points = one.script.points();
        one.close();
        Map<Integer, Integer> read = new TreeMap<>();
        for (int p = 1; p <= points; p++) {
            World w = new World();
            w.a.file("/in/film", "the film", TIME);
            w.b.folder("/out");
            Job[] job = new Job[1];
            int[] before = {0};
            w.script.at(p, () -> {
                before[0] = w.a.taken.get() + w.b.taken.get();
                if (job[0] == null) job[0] = w.ops.jobs().get(0);
                job[0].stop();
            });
            job[0] = w.ops.move(w.a.id(), list("/in/film"), w.b.id(), "/out");
            w.rest();
            int more = w.a.taken.get() + w.b.taken.get() - before[0];
            if (more > 8) read.put(p, more);
            w.close();
        }
        // From the moment when the copy has its name until that is in the log, which are five short calls, nobody can know
        // whether it is the copy. After that, both are known to be the same.
        Check.that(read.size() <= 5, "a stop at these points of " + points + " reads both files of 8 bytes once more: " + read);
    }

    @Test
    public void anotherPlaceIsAway() throws Exception {
        World w = new World();
        w.a.file("/in/x", "x", TIME).file("/in/y", "y", TIME);
        w.b.folder("/out");
        w.b.tellsDisks = false;
        w.b.disks.add("/out");
        Job copy = w.finish(w.ops.copy(w.a.id(), list("/in/x", "/in/y"), w.b.id(), "/out"));
        w.a.offline = true;
        w.ops.options.patience = 2000;
        Job undo = w.ops.undo(copy);
        long began = System.nanoTime();
        w.rest();
        long ms = (System.nanoTime() - began) / 1_000_000;
        Check.same(Job.State.FAILED, undo.state(), "after " + ms + " ms: " + w.files() + World.story(w));
        w.close();
    }

    /** While a big copy is compared, somebody writes to it. */
    @Test
    public void writtenToWhileItIsCompared() throws Exception {
        List<String> lost = new ArrayList<>();
        int moments = 0;
        for (boolean trash : new boolean[] {true, false}) {
            World one = world(trash);
            Job first = one.finish(one.ops.copy(one.a.id(), list("/in/x"), one.b.id(), "/out"));
            one.script.revive();
            one.finish(one.ops.undo(first));
            int points = one.script.points();
            one.close();
            for (int p = 1; p <= points; p++) {
                World w = world(trash);
                Job copy = w.finish(w.ops.copy(w.a.id(), list("/in/x"), w.b.id(), "/out"));
                w.script.revive();
                boolean[] there = {false};
                w.script.at(p, () -> {
                    there[0] = w.b.has("/out/x");
                    if (there[0]) w.b.file("/out/x", "played on with it", TIME + 60_000);
                });
                w.ops.undo(copy);
                w.rest();
                moments++;
                if (there[0] && !(w.files() + w.bin()).contains("played on")) lost.add((trash ? "with" : "without") + " a trash at " + p + " of " + points);
                w.close();
            }
        }
        // Between the last look and the deletion itself there is always one moment left, with a trash and without.
        Check.that(lost.size() <= 2, "what was written to the copy is gone: " + lost + " of " + moments + " moments");
    }

    private static World world(boolean trash) {
        World w = new World();
        w.a.file("/in/x", "the content", TIME);
        w.b.folder("/out");
        if (!trash) w.b.cannot(Can.MOVE);
        return w;
    }

    /** The copy can't be read any more, and the user wants to be rid of it. */
    @Test
    public void aCopyThatCannotBeRead() throws Exception {
        World w = world(true);
        Job copy = w.finish(w.ops.copy(w.a.id(), list("/in/x"), w.b.id(), "/out"));
        w.b.unreadable.add("/out/x");
        Job undo = w.finish(w.ops.undo(copy));
        Check.that(!w.b.has("/out/x"), undo.state() + " " + Phrases.end(undo) + ": " + w.files() + " trash " + w.bin());
        w.close();
    }

    /** A bigger copy went to the trash with the undo, and the trash was emptied. Redo could copy it once more. */
    @Test
    public void redoAfterTheTrashWasEmptied() throws Exception {
        World w = world(true);
        w.compared(3);
        Job copy = w.finish(w.ops.copy(w.a.id(), list("/in/x"), w.b.id(), "/out"));
        Job undo = w.finish(w.ops.undo(copy));
        w.ops.expire(Trash.list(w.b, "/", dev.thorfiles.fs.Stop.NEVER));
        w.rest();
        Job redo = w.finish(w.ops.undo(undo));
        Check.that(w.b.has("/out/x"), redo.state() + " " + Phrases.end(redo) + ": " + w.files() + " trash " + w.bin());
        w.close();
    }

    /** A card is pulled out soon after one damaged file. */
    @Test
    public void pulledSoonAfterADamagedFile() throws Exception {
        for (boolean first : new boolean[] {false, true}) {
            Map<String, Integer> ends = new TreeMap<>();
            for (int p = 20; p < 140; p++) {
                World w = new World();
                w.ops.options.watch = 30;
                for (int n = 0; n < 6; n++) w.a.file("/in/" + n, "content " + n, TIME);
                w.b.folder("/out");
                if (first) w.b.broken.add("none");
                int pull = p;
                Runnable pulled = () -> {
                    w.a.closed = SourceException.Kind.DAMAGED;
                    new Thread(() -> {
                        try {
                            Thread.sleep(10);
                            w.a.offline = true;
                            w.a.closed = null;
                            Thread.sleep(30);
                            w.a.offline = false;
                            w.ops.poke();
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                    }).start();
                };
                if (first) {
                    // For a moment, one file can't be read, and the card stays.
                    w.script.at(15, () -> {
                        w.a.closed = SourceException.Kind.DAMAGED;
                        new Thread(() -> {
                            try {
                                Thread.sleep(60);
                            } catch (InterruptedException e) {
                                throw new IllegalStateException(e);
                            }
                            w.a.closed = null;
                        }).start();
                    });
                }
                w.script.at(pull, pulled);
                Job j = w.ops.move(w.a.id(), list("/in/0", "/in/1", "/in/2", "/in/3", "/in/4", "/in/5"), w.b.id(), "/out");
                w.rest();
                int both = 0, empty = 0;
                for (int n = 0; n < 6; n++) {
                    if (w.a.has("/in/" + n) && w.b.has("/out/" + n)) both++;
                    if (w.b.has("/out/" + n) && w.b.data("/out/" + n).length == 0) empty++;
                }
                ends.merge(j.state() + ", failed " + j.failed() + ", twice " + both + ", empty " + empty + ", hidden " + w.parts().size(), 1, Integer::sum);
                w.close();
            }
            System.out.println(first ? "pulled soon after a damaged file" : "pulled");
            ends.forEach((k, v) -> System.out.println("   " + v + "x " + k));
        }
    }
}
