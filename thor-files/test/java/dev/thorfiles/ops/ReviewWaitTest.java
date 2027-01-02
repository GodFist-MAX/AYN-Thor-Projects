package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Written for the review: jobs that wait for a place, and go on when it is back. */
public final class ReviewWaitTest {
    private static final long TIME = 1_000_000;

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private static boolean ends(World w, Job job, long ms) throws Exception {
        long end = System.nanoTime() + ms * 1_000_000;
        while (System.nanoTime() < end) {
            synchronized (w.ops) {
                if (!job.alive) return true;
            }
            Thread.sleep(5);
        }
        return false;
    }

    /**
     * A card with a bad spot, or a server that falls over one file: each time that this file is read, the place is gone, and
     * a moment later it is back.
     */
    @Test
    public void oneFileAlwaysBreaksTheConnection() throws Exception {
        World w = new World();
        w.ops.options.firstWait = 10;
        w.a.bad = SourceException.Kind.OFFLINE;
        for (int i = 0; i < 5; i++) w.a.file("/in/" + i, "content " + i, TIME);
        w.a.unreadable.add("/in/2");
        w.b.folder("/out");
        Job job = w.ops.copy(w.a.id(), list("/in"), w.b.id(), "/out");
        boolean over = ends(w, job, 5000);
        String story = "after 5 s, which are 500 times the first pause: " + World.story(w) + " " + w.tree();
        if (!over) job.stop();
        w.rest();
        w.close();
        Check.that(over, story);
        Check.same(1, job.failed(), story);
    }

    /** While a card is being pulled out, the device lists what it can't look at without size and date, folders as well. */
    @Test
    public void aFolderThatCouldNotBeLookedAt() throws Exception {
        World w = new World();
        w.ops.options.firstWait = 10;
        w.a.file("/in/a", "a", TIME).file("/in/sub/b", "b", TIME).file("/in/sub/deep/c", "c", TIME);
        w.b.folder("/out");
        w.a.unseen.add("/in/sub");
        Job job = w.ops.copy(w.a.id(), list("/in"), w.b.id(), "/out");
        w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
        w.a.unseen.clear();
        w.a.offline = false;
        w.ops.poke();
        w.rest();
        Check.that(w.b.has("/out/in/sub/b") && w.b.has("/out/in/sub/deep/c"), World.story(w) + " " + w.tree());
        Check.same(0, job.failed(), World.story(w));
        w.close();
    }

    /** FAT32 leaves out the names that it can't read, without an error. The card is gone a moment later. */
    @Test
    public void aFolderThatCameOutShort() throws Exception {
        List<String> silent = new ArrayList<>();
        for (int p = 1; p <= 8; p++) {
            World w = new World();
            w.ops.options.firstWait = 10;
            for (int i = 0; i < 6; i++) w.a.file("/in/" + i, "content " + i, TIME);
            w.b.folder("/out");
            w.script.at(p, () -> {
                for (int i = 3; i < 6; i++) w.a.remove("/in/" + i);
            });
            w.script.at(p + 1, () -> {
                for (int i = 3; i < 6; i++) w.a.file("/in/" + i, "content " + i, TIME);
                w.a.offline = true;
            });
            Job job = w.ops.copy(w.a.id(), list("/in"), w.b.id(), "/out");
            w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
            w.a.offline = false;
            w.ops.poke();
            w.rest();
            int there = 0;
            for (int i = 0; i < 6; i++) if (w.b.has("/out/in/" + i)) there++;
            if (there < 6 && job.failed() == 0) silent.add(there + " of 6 files and " + job.state() + ", short at " + p);
            w.close();
        }
        Check.same(Collections.emptyList(), silent, "copies that miss files without a word");
    }
}
