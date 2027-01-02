package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Stop;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/** Found in the review: nothing is gone, but something is not what the job says, and the user doesn't hear about it. */
public final class ReviewSilentTest {
    private static List<String> list(String... paths) {
        return Arrays.asList(paths);
    }

    private static String problems(Job job) {
        TreeSet<String> all = new TreeSet<>();
        for (Problem p : job.problems()) all.add(p.why.name());
        return all.toString();
    }

    /** A file that another app writes to all the time, such as the save file of a game that runs on the other screen. */
    @Test
    public void copiedWhileItChanges() throws Exception {
        World w = new World();
        int size = 3_000_000;
        w.a.file("/in/game.sav", new byte[size], 50_000);
        for (int i = 1; i < 200; i++) {
            int now = i;
            w.script.at(i, () -> {
                Arrays.fill(w.a.data("/in/game.sav"), (byte) now);
                w.a.time("/in/game.sav", 50_000 + now * 4000L);
            });
        }
        Job job = w.finish(w.ops.copy(w.a.id(), list("/in/game.sav"), w.b.id(), "/out"));
        if (w.b.has("/out/game.sav")) {
            byte[] copy = w.b.data("/out/game.sav");
            TreeSet<Integer> parts = new TreeSet<>();
            for (byte x : copy) parts.add((int) x);
            Check.that(copy.length == size && parts.size() == 1 || !job.problems().isEmpty(),
                    "the copy is a mix of the states " + parts + ", the job is " + job.state() + ", and it tells " + problems(job));
        }
        w.close();
    }

    /** A rule that leaves a file where it is when its name is taken. Somebody takes the name after the plan was made. */
    @Test
    public void takenAfterThePlan() throws Exception {
        for (boolean move : new boolean[] {false, true}) {
            for (int point = 1; ; point++) {
                World w = new World();
                w.a.file("/in/x.txt", "the rule's", 50_000);
                w.b.folder("/out");
                w.script.at(point, () -> {
                    if (w.a.has("/in/x.txt") && !w.b.has("/out/x.txt")) w.b.file("/out/x.txt", "somebody's", 60_000);
                });
                FileItem item = new FileItem("/in/x.txt", false, false, 10, 50_000);
                Way way = Way.of(w.a.id(), "/in/x.txt").like(item).to(w.b.id(), "/out/x.txt");
                w.finish(w.ops.quietly(move ? Job.Kind.MOVE : Job.Kind.COPY, Collections.singletonList(way), Choice.SKIP));
                Check.that(!w.b.has("/out/x (1).txt"), (move ? "move" : "copy") + ", taken at point " + point
                        + ": it was to stay where it is, and got another name: " + w.files());
                boolean over = w.script.points() < point;
                w.close();
                if (over) break;
            }
        }
    }

    /** A rule whose target is the folder that it takes the files from. */
    @Test
    public void ontoItself() throws Exception {
        World w = new World();
        w.a.file("/in/x.txt", "x", 50_000);
        for (int run = 0; run < 3; run++) {
            FileItem item = w.a.stat("/in/x.txt", Stop.NEVER);
            w.finish(w.ops.quietly(Job.Kind.COPY, Collections.singletonList(Way.of(w.a.id(), "/in/x.txt").like(item).to(w.a.id(), "/in/x.txt")), Choice.SKIP));
        }
        Check.that(w.files().equals("a/in/x.txt=x"), "after three runs: " + w.files());
        w.close();
    }

    /** The app ends while it replaces a file for good, by one that has the same size and time, as save files often have. */
    @Test
    public void replacedByOneThatLooksTheSame() throws Exception {
        for (boolean move : new boolean[] {false, true}) {
            for (int point = 1; ; point++) {
                World w = new World();
                w.a.file("/in/x.sav", "new", 50_000);
                w.b.cannot(Can.MOVE).file("/out/x.sav", "old", 50_000);
                w.user = q -> q.choices.contains(Choice.REPLACE) ? Choice.REPLACE : Choice.GO_ON;
                w.crashAt(point);
                if (move) w.ops.move(w.a.id(), list("/in/x.sav"), w.b.id(), "/out");
                else w.ops.copy(w.a.id(), list("/in/x.sav"), w.b.id(), "/out");
                w.rest();
                boolean over = !w.script.dead();
                if (!over) {
                    w.restart();
                    for (Job j : w.ops.jobs()) if (j.canGoOn()) w.ops.goOn(j);
                    w.rest();
                }
                boolean known = w.ops.jobs().stream().anyMatch(j -> j.state() == Job.State.DONE);
                Check.that(!known || w.files().contains("b/out/x.sav=new"), (move ? "move" : "copy") + ", the app ended at " + point
                        + ": the job is done, and the old file is still there: " + w.files() + World.story(w));
                w.close();
                if (over) break;
            }
        }
    }

    /** The app ends while a file moves. Before it starts again, somebody gives the original another name. */
    @Test
    public void emptyOneLeftBehind() throws Exception {
        for (boolean trash : new boolean[] {false, true}) {
            for (int point = 1; ; point++) {
                World w = new World();
                w.a.file("/in/x.txt", "content", 50_000).folder("/out");
                w.crashAt(point);
                if (trash) w.ops.trash(w.a.id(), list("/in/x.txt"));
                else w.ops.move(w.a.id(), list("/in/x.txt"), w.a.id(), "/out");
                w.rest();
                if (!w.script.dead()) {
                    w.close();
                    break;
                }
                if (w.a.has("/in/x.txt")) {
                    w.a.remove("/in/x.txt");
                    w.a.file("/in/other.txt", "content", 50_000);
                }
                w.restart();
                for (Job j : w.ops.jobs()) if (j.canGoOn()) w.ops.goOn(j);
                w.rest();
                String all = w.files() + " " + w.bin();
                boolean told = w.ops.jobs().stream().anyMatch(j -> !j.problems().isEmpty());
                Check.that(told || !all.contains("x.txt=,") && !all.matches(".*x\\.txt=( .*)?"), (trash ? "trash" : "move") + ", the app ended at " + point
                        + ": an empty file stands for the moved one: " + all + World.story(w));
                w.close();
            }
        }
    }
}
