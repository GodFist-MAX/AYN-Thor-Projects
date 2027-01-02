package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Stop;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Files never go for good if nobody has said so, or if they are not what the user saw any more. */
public final class ReviewForGoodTest {
    private static List<String> list(String... paths) {
        return Arrays.asList(paths);
    }

    private static boolean said(World w, String path) {
        return w.asked.stream().anyMatch(q -> q.kind == Question.Kind.FOREVER
                || q.kind == Question.Kind.EXISTS && q.forever && q.there.item.path.equals(path));
    }

    private static boolean gone(World w, String content) {
        return !w.contents().contains(content);
    }

    /** A rule puts nothing away where there is no trash. "Try again" then does it for good, and doesn't ask either. */
    @Test
    public void triedAgainAfterARule() throws Exception {
        World w = new World();
        w.a.file("/in/x.txt", "the only copy", 50_000);
        w.room(0);
        w.user = q -> Choice.STOP;
        FileItem item = w.a.stat("/in/x.txt", Stop.NEVER);
        Job job = w.finish(w.ops.quietly(Job.Kind.TRASH, Collections.singletonList(Way.of(w.a.id(), "/in/x.txt").like(item)), Choice.SKIP));
        Check.that(!gone(w, "the only copy"), "already gone" + World.story(w));
        Check.that(job.canRetry(), "nothing to try again" + World.story(w));
        w.finish(w.ops.retry(job));
        Check.that(!gone(w, "the only copy") || said(w, "/in/x.txt"), "deleted for good, and nobody was asked" + World.story(w));
        w.close();
    }

    /** "Replace" for all the others, said about a file that goes to the trash, and one of the others is on a disk without one. */
    @Test
    public void replacedForAllTheOthers() throws Exception {
        World w = new World();
        w.a.file("/in/a.txt", "new a", 60_000).file("/in/sub/b.txt", "new b", 60_000);
        w.b.can(Can.FAR);
        w.b.file("/out/in/a.txt", "old a", 50_000).file("/out/in/sub/b.txt", "old b", 50_000);
        w.b.disks.add("/out/in/sub");
        w.b.tellsDisks = false;
        w.all = true;
        w.user = q -> q.choices.contains(Choice.MERGE) ? Choice.MERGE : q.forever ? Choice.KEEP_BOTH : Choice.REPLACE;
        w.finish(w.ops.copy(w.a.id(), list("/in"), w.b.id(), "/out"));
        Check.that(!gone(w, "old a"), "the first one is gone" + World.story(w));
        Check.that(!gone(w, "old b") || said(w, "/out/in/sub/b.txt"), "replaced for good, and the question spoke of the trash: " + w.files() + World.story(w));
        w.close();
    }

    /**
     * The user deletes a file for good. Before its turn comes, somebody writes something else into it. Nothing helps in the
     * moment between the last look and the deletion, which is one point.
     */
    @Test
    public void changedBeforeItIsDeleted() throws Exception {
        int his = 0;
        List<Integer> bad = new ArrayList<>();
        for (int point = 1; ; point++) {
            World w = new World();
            w.a.file("/in/a.txt", "old a", 50_000).file("/in/b.txt", "old b", 50_000);
            boolean[] wrote = {false};
            w.script.at(point, () -> {
                if (w.a.has("/in/a.txt") || !w.a.has("/in/b.txt")) return;
                w.a.file("/in/b.txt", "written in between", 90_000);
                wrote[0] = true;
            });
            w.finish(w.ops.delete(w.a.id(), list("/in/a.txt", "/in/b.txt"), true));
            boolean over = w.script.points() < point;
            if (wrote[0]) his++;
            if (wrote[0] && gone(w, "written in between")) bad.add(point);
            w.close();
            if (over) break;
        }
        Check.that(his > 0, "nobody wrote anything");
        Check.that(bad.size() <= 1, "what was written is gone at " + bad.size() + " of " + his + " points: " + bad);
    }

    /** An interrupted deletion goes on much later, and by then the file has another content. */
    @Test
    public void changedBeforeItGoesOn() throws Exception {
        for (int point = 1; ; point++) {
            World w = new World();
            w.a.file("/in/a.txt", "old a", 50_000).file("/in/b.txt", "old b", 50_000);
            w.crashAt(point);
            w.ops.delete(w.a.id(), list("/in/a.txt", "/in/b.txt"), true);
            w.rest();
            if (!w.script.dead()) {
                w.close();
                break;
            }
            boolean half = !w.a.has("/in/a.txt") && w.a.has("/in/b.txt");
            w.restart();
            if (half) {
                w.a.file("/in/b.txt", "written days later", 90_000);
                for (Job j : w.ops.jobs()) if (j.canGoOn()) w.ops.goOn(j);
                w.rest();
                Check.that(!gone(w, "written days later"), "what was written days later is gone, without a question" + World.story(w));
            }
            w.close();
        }
    }

    /** "Replace", for good, and while the new file is on its way, somebody changes the old one. */
    @Test
    public void changedBeforeItIsReplaced() throws Exception {
        for (boolean move : new boolean[] {false, true}) {
            int his = 0;
            List<Integer> bad = new ArrayList<>();
            for (int point = 1; ; point++) {
                World w = new World();
                w.a.file("/in/x.txt", "new", 60_000);
                w.b.cannot(Can.MOVE).file("/out/x.txt", "old", 50_000);
                w.user = q -> q.choices.contains(Choice.REPLACE) ? Choice.REPLACE : Choice.GO_ON;
                boolean[] wrote = {false};
                w.script.at(point, () -> {
                    if (w.asked.isEmpty() || !"old".equals(text(w, "/out/x.txt"))) return;
                    w.b.file("/out/x.txt", "changed in between", 90_000);
                    wrote[0] = true;
                });
                if (move) w.ops.move(w.a.id(), list("/in/x.txt"), w.b.id(), "/out");
                else w.ops.copy(w.a.id(), list("/in/x.txt"), w.b.id(), "/out");
                w.rest();
                boolean over = w.script.points() < point;
                if (wrote[0]) his++;
                if (wrote[0] && gone(w, "changed in between")) bad.add(point);
                w.close();
                if (over) break;
            }
            Check.that(his > 0, "nobody wrote anything");
            // The last look, and then the copy gets its name.
            Check.that(bad.size() <= 3, (move ? "move" : "copy") + ": what was written is gone at " + bad.size() + " of " + his + " points: " + bad);
        }
    }

    private static String text(World w, String path) {
        return w.b.has(path) ? new String(w.b.data(path)) : null;
    }
}
