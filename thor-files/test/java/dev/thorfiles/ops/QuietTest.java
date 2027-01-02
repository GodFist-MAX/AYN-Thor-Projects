package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/** What rules ask the queue for, in the words in which they ask, and what it says to them. */
public final class QuietTest {
    private static final Jobs.Progress NOBODY = new Jobs.Progress() {
        @Override
        public void total(long bytes, long files) {
        }

        @Override
        public void done(long bytes, long files) {
        }

        @Override
        public void now(String what) {
        }
    };

    private static Jobs.Step step(MemorySource from, String path, MemorySource to, String target) throws IOException {
        return new Jobs.Step(new Spot(from, path), from.stat(path, Stop.NEVER), to == null ? null : new Spot(to, target));
    }

    private static Jobs.Done one(World w, Jobs.Step step, boolean move, boolean keepBoth) throws StoppedException {
        return Quiet.quietly(w.ops, Collections.singletonList(step), move, keepBoth, NOBODY, Stop.NEVER).get(0);
    }

    private static Jobs.Done trash(World w, MemorySource s, String path) throws IOException {
        return one(w, step(s, path, null, null), true, false);
    }

    private static String say(Jobs.Done d) {
        return (d.at == null ? null : d.at.path) + ", " + d.why + (d.open ? ", open" : "") + (d.trashed == null ? "" : ", trashed");
    }

    // What is left to say

    @Test
    public void saysWhatIsNotAsItWasPlanned() throws Exception {
        World w = new World();
        w.a.file("/in/a:b.txt", "1", 1000).file("/in/stuck", "2", 2000).file("/in/plain", "3", 3000).file("/in/taken", "4", 4000);
        w.b.fat = true;
        w.b.file("/out/taken", "other", 1);
        w.a.stuck.add("/in/stuck");
        Check.same("/out/a_b.txt, The place doesn't take its name, so it is now “a_b.txt”.", say(one(w, step(w.a, "/in/a:b.txt", w.b, "/out/a:b.txt"), true, false)));
        w.a.file("/in/a:b.txt", "9", 9000);
        Check.same("null, Something with this name is already there.", say(one(w, step(w.a, "/in/a:b.txt", w.b, "/out/a:b.txt"), true, false)));
        Check.same("/out/a_b (1).txt, The place doesn't take its name, so it is now “a_b (1).txt”.", say(one(w, step(w.a, "/in/a:b.txt", w.b, "/out/a:b.txt"), true, true)));
        Check.same("/out/stuck, It was copied, but the original couldn't be deleted. Both are there now.", say(one(w, step(w.a, "/in/stuck", w.b, "/out/stuck"), true, false)));
        Check.same("/out/plain, null", say(one(w, step(w.a, "/in/plain", w.b, "/out/plain"), true, false)));
        Check.same("null, Something with this name is already there.", say(one(w, step(w.a, "/in/taken", w.b, "/out/taken"), true, false)));
        Check.same("/out/taken (1), null", say(one(w, step(w.a, "/in/taken", w.b, "/out/taken"), true, true)));
        Check.same("a/in/stuck=2, b/out/a_b (1).txt=9, b/out/a_b.txt=1, b/out/plain=3, b/out/stuck=2, b/out/taken=other, b/out/taken (1)=4", w.files());
        w.close();
    }

    /** Another job is writing a file at this moment, and its second try for a free name is the one that the rule wants. */
    @Test
    public void staysWhileAnotherJobTakesTheName() throws Exception {
        World w = new World();
        w.a.file("/in/f", new byte[600_000], 1000).file("/other/f (1)", "the rule's", 2000);
        w.b.file("/out/f", "old", 1);
        w.user = q -> Choice.KEEP_BOTH;
        CountDownLatch writes = new CountDownLatch(1), go = new CountDownLatch(1);
        w.script.at(20, () -> {
            writes.countDown();
            await(go);
        });
        Job copy = w.ops.copy(w.a.id(), Collections.singletonList("/in/f"), w.b.id(), "/out");
        writes.await();
        Check.that(w.ops.names.containsValue(copy) && !w.b.has("/out/f (1)"), "it only has the name so far: " + w.ops.names);
        Check.same("null, Something with this name is already there.", say(one(w, step(w.a, "/other/f (1)", w.b, "/out/f (1)"), true, false)));
        Check.same("/out/f (2), null", say(one(w, step(w.a, "/other/f (1)", w.b, "/out/f (1)"), true, true)));
        go.countDown();
        w.rest();
        Check.same(Job.State.DONE, copy.state(), World.story(copy));
        Check.same(600_000, w.b.data("/out/f (1)").length);
        w.close();
    }

    private static void await(CountDownLatch l) {
        try {
            l.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    // Back from the trash

    @Test
    public void bringsBackFromEveryTrash() throws Exception {
        for (boolean own : new boolean[] {false, true}) {
            World w = new World();
            if (own) w.a.can(Can.TRASH);
            w.a.file("/in/f", "f", 1000).file("/in/g", "g", 2000);
            String before = w.tree().toString();
            Jobs.Done f = trash(w, w.a, "/in/f"), g = trash(w, w.a, "/in/g");
            Check.same("null, null, trashed", say(f));
            Check.same("a/in/", w.files());
            w.kill();
            w.restart();
            w.ops.bringBack(f.trashed, Stop.NEVER);
            Check.same("a/in/f=f", w.files());
            // Also from the work of a job.
            Job rule = w.ops.work("Undo", Collections.emptyList(), Collections.singletonList(new Spot(w.a, "/in")), r -> w.ops.bringBack(g.trashed, r.stop()));
            w.rest();
            Check.same(Job.State.DONE, rule.state(), World.story(rule));
            Check.same(before, w.tree().toString());
            Check.same("[]", w.trash() + "", "nothing of it is left in the trash");
            Check.that(w.ops.undoable() == null && w.ops.jobs().size() == 1, World.story(w));
            w.close();
        }
    }

    @Test
    public void saysWhyItStaysInTheTrash() throws Exception {
        for (boolean own : new boolean[] {false, true}) {
            World w = new World();
            if (own) w.a.can(Can.TRASH);
            w.a.file("/in/f", "f", 1000).file("/in/g", "g", 1000);
            String f = trash(w, w.a, "/in/f").trashed, g = trash(w, w.a, "/in/g").trashed;
            w.a.file("/in/f", "new", 9000);
            Check.fails(SourceException.Kind.EXISTS, () -> w.ops.bringBack(f, Stop.NEVER));
            Check.same("a/in/f=new", w.files());
            Check.same("[f, g]", w.bin().toString());
            w.a.offline = true;
            Check.fails(SourceException.Kind.OFFLINE, () -> w.ops.bringBack(f, Stop.NEVER));
            w.a.offline = false;
            w.a.remove("/in/f");
            Sources.drop(w.a.id());
            Check.same("That place isn't there any more.", Check.fails(SourceException.Kind.OFFLINE, () -> w.ops.bringBack(f, Stop.NEVER)).getMessage());
            Sources.put(w.a);
            w.ops.bringBack(f, Stop.NEVER);
            Check.same("a/in/f=f", w.files());
            // It is back, and that is all that whoever asks for it wants.
            w.ops.bringBack(f, Stop.NEVER);
            w.a.file("/in/f", "another", 1000);
            Check.fails(own ? SourceException.Kind.EXISTS : SourceException.Kind.NOT_FOUND, () -> w.ops.bringBack(f, Stop.NEVER));
            w.a.remove("/in/f");
            Check.same("It isn't in the trash any more.", Check.fails(SourceException.Kind.NOT_FOUND, () -> w.ops.bringBack(f, Stop.NEVER)).getMessage());
            for (String odd : Arrays.asList("", "o", "x1:a", "o3:a", "o1:a2:/b1:", "o-1:a", "o99999999999:a", "x" + f.substring(1), "o" + f.substring(1).replace(".thorfiles", "Documents"))) {
                if (!own && odd.equals(f)) continue;
                Check.fails(SourceException.Kind.NOT_FOUND, () -> w.ops.bringBack(odd, Stop.NEVER));
            }
            w.a.remove("/in");
            if (own) {
                SourceException e = Check.fails(SourceException.class, () -> w.ops.bringBack(g, Stop.NEVER));
                Check.that(e.kind != SourceException.Kind.NOT_FOUND, "it is still in the trash: " + e.kind);
                Check.same("The folder that it was in isn't there any more, so it stays in the trash.", e.getMessage());
                w.a.folder("/in");
            }
            w.ops.bringBack(g, Stop.NEVER);
            Check.same("a/in/g=g", w.files());
            w.close();
        }
    }

    @Test
    public void onlyItsOwnAppBringsItBack() throws Exception {
        World w = new World();
        w.a.can(Can.TRASH).tellsNotes = false;
        w.a.file("/f", "f", 1000);
        Check.same("null, It is in the trash of the place itself. Only the place's own app can bring it back.", say(trash(w, w.a, "/f")));
        w.close();
    }

    @Test
    public void aCrashWhileItComesBack() throws Exception {
        for (boolean own : new boolean[] {false, true}) {
            for (int point = 1; ; point++) {
                World w = new World();
                if (own) w.a.can(Can.TRASH);
                w.a.file("/in/f", "f", 1000);
                String f = trash(w, w.a, "/in/f").trashed;
                w.crashAt(w.script.points() + point);
                Thread t = new Thread(() -> {
                    try {
                        w.ops.bringBack(f, Stop.NEVER);
                    } catch (IOException | Script.Crash e) {
                        // The app is gone.
                    }
                });
                t.start();
                while (t.isAlive() && !w.script.dead()) t.join(1);
                boolean over = !w.script.dead();
                if (!over) {
                    w.restart();
                    t.interrupt();
                    w.ops.bringBack(f, Stop.NEVER);
                }
                Check.same("a/in/f=f", w.files(), "own trash: " + own + ", the app ended at " + point);
                Check.same("[]", w.bin().toString());
                w.close();
                if (over) break;
            }
        }
    }

    // A place that goes away in the middle

    /** The place is away from this point on. Returns false if everything was done before. */
    private static boolean cutOff(int way, int point, boolean own) throws Exception {
        World w = new World();
        if (own) w.a.can(Can.TRASH);
        w.a.file("/in/1", "one", 1000).file("/in/2", "two", 2000).file("/in/3", "three", 3000);
        w.b.folder("/out");
        boolean move = way != 1, trash = way == 2;
        String what = (trash ? "trash" : move ? "move" : "copy") + (own ? " with a trash of its own" : "") + ", away from point " + point;
        // Each of the two places can be the one that goes.
        MemorySource gone = trash || point % 2 == 0 ? w.a : w.b;
        List<Jobs.Step> steps = new ArrayList<>();
        for (int i = 1; i <= 3; i++) steps.add(step(w.a, "/in/" + i, trash ? null : w.b, "/out/" + i));
        w.script.at(w.script.points() + (trash ? point : (point + 1) / 2), () -> gone.offline = true);
        List<Jobs.Done> all = Quiet.quietly(w.ops, steps, move, false, NOBODY, Stop.NEVER);
        boolean cut = gone.offline;
        gone.offline = false;
        int open = 0;
        for (Jobs.Done d : all) {
            String path = d.step.from.path, name = FilePath.name(path);
            boolean here = w.a.has(path), there = w.b.has("/out/" + name);
            if (d.open) {
                open++;
                Check.that(d.at == null && d.trashed == null, what + ": " + name + " is open, and " + say(d));
                Check.same("OFFLINE at " + gone.id(), d.why, what);
            } else if (trash) {
                Check.same(!here, d.trashed != null, what + ": " + name + " is " + say(d));
            } else {
                Check.that(here == (d.at == null || !move) && there == (d.at != null), what + ": " + name + " is " + say(d) + ", and the files are " + w.files());
            }
            if (!d.open) Check.same(d.at == null && d.trashed == null ? "OFFLINE at " + gone.id() : null, d.why, what + ": " + name);
        }
        Check.that(open <= 1, what + ": only one is under way at a time");
        w.ops.tidy(Stop.NEVER);
        Check.same("[]", w.parts().toString(), what);
        for (Jobs.Done d : all) {
            String path = d.step.from.path, name = FilePath.name(path), content = Arrays.asList("one", "two", "three").get(name.charAt(0) - '1');
            String now = what + ": " + name + " after it was tidied, with " + w.files() + " and " + w.bin();
            boolean here = w.a.has(path), there = w.b.has("/out/" + name);
            if (there) Check.same(content, new String(w.b.data("/out/" + name), StandardCharsets.UTF_8), now);
            // The original of a move can also go into the trash of its own place, where undo looks for it.
            boolean binned = trash && w.bin().contains(content);
            // A copy that came out whole can stay.
            if (move) Check.same(1, (here ? 1 : 0) + (there ? 1 : 0) + (binned ? 1 : 0), now);
            else Check.that(here && (there == (d.at != null) || d.open), now);
        }
        w.close();
        return cut;
    }

    @Test
    public void leavesNothingHalfDone() throws Exception {
        for (int way = 0; way < 3; way++) {
            for (boolean own : new boolean[] {false, true}) {
                for (int point = 1, over = 0; over < 2; point++) over = cutOff(way, point, own) ? 0 : over + 1;
            }
        }
    }

    /** What the last start has left open is brought to an end before anybody looks. */
    @Test
    public void tidiesUpAfterARestart() throws Exception {
        World w = new World();
        w.a.file("/in/f", new byte[300_000], 1000);
        w.b.folder("/out");
        Jobs.Step s = step(w.a, "/in/f", w.b, "/out/f");
        for (int p = 1; ; p++) {
            w.script.at(w.script.points() + p, () -> w.b.offline = true);
            Jobs.Done d = one(w, s, true, false);
            Check.that(d.at == null, "it was never cut off");
            if (d.open && !w.parts().isEmpty()) break;
            w.b.offline = false;
            w.ops.tidy(Stop.NEVER);
        }
        w.kill();
        w.b.offline = false;
        w.reopen();
        w.ops.tidy(Stop.NEVER);
        Check.same("[]", w.parts().toString());
        Check.that(w.a.has("/in/f") != w.b.has("/out/f"), w.files());
        w.close();
    }

    @Test
    public void tidyWaitsForNobodyElse() throws Exception {
        World w = new World();
        w.a.file("/in/f", "f", 1000);
        w.b.folder("/out");
        CountDownLatch reached = new CountDownLatch(1), go = new CountDownLatch(1);
        Jobs.Step s = step(w.a, "/in/f", w.b, "/out/f");
        w.script.at(w.script.points() + 8, () -> {
            reached.countDown();
            await(go);
        });
        Job other = w.ops.quietly(Job.Kind.MOVE, Collections.singletonList(Way.of(w.a.id(), "/in/f").like(s.item).to(w.b.id(), "/out/f")), Choice.SKIP);
        reached.await();
        Check.that(other.alive && other.quiet(), "it is at work");
        w.ops.tidy(Stop.NEVER);
        Check.that(other.alive, "and still is");
        go.countDown();
        w.rest();
        w.close();
    }

    @Test
    public void tidyCanBeStopped() throws Exception {
        World w = new World();
        w.a.file("/in/f", "f", 1000);
        Jobs.Step s = step(w.a, "/in/f", w.b, "/out/f");
        for (int p = 10; ; p++) {
            w.script.at(w.script.points() + p, () -> w.b.offline = true);
            if (one(w, s, true, false).open) break;
            w.b.offline = false;
            Check.that(w.a.has("/in/f"), "it was never cut off");
        }
        CountDownLatch reached = new CountDownLatch(1), go = new CountDownLatch(1);
        w.script.at(w.script.points() + 1, () -> {
            reached.countDown();
            await(go);
        });
        StopSwitch stop = new StopSwitch();
        boolean[] stopped = {false};
        Thread t = new Thread(() -> {
            try {
                w.ops.tidy(stop);
            } catch (StoppedException e) {
                stopped[0] = true;
            }
        });
        t.start();
        reached.await();
        stop.stop();
        t.join(10_000);
        Check.that(stopped[0], "it still waits");
        go.countDown();
        w.b.offline = false;
        w.ops.tidy(Stop.NEVER);
        Check.that(w.a.has("/in/f") != w.b.has("/out/f"), w.files());
        w.close();
    }

    // Places far away

    /** A server says by itself that it is gone. Watching it costs seconds for each folder. */
    @Test(seconds = 20)
    public void nobodyWaitsForAServerThatRefusesADate() throws Exception {
        World w = new World();
        w.ops.options.watch = 60_000;
        w.b.can(Can.FAR).undatedFolders = true;
        w.a.file("/in/sub/f", "f", 1000).file("/in/g", "g", 1000);
        Job job = w.finish(w.ops.copy(w.a.id(), Collections.singletonList("/in"), w.b.id(), "/out"));
        Check.same(Job.State.DONE, job.state(), World.story(job));
        Check.same("b/out/in/g=g, b/out/in/sub/f=f", w.files().replaceAll("a/[^,]*, ", ""));
        Check.same("[]", job.problems().toString());
        w.close();
    }
}
