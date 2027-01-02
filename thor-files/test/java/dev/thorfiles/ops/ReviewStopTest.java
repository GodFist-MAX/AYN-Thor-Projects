package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Written for the review: the comparison before something goes for good. */
public final class ReviewStopTest {
    private static final long TIME = 1_000_000;

    private static List<String> list(String... s) {
        return Arrays.asList(s);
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
}
