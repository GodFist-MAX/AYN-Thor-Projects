package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/** Running rules, their log, and taking back what they did. */
public class RunnerTest {
    private static List<String> entries(World w, Run r) throws Exception {
        List<String> all = new ArrayList<>();
        for (Run.Entry e : w.store.log.read(r.id).entries) all.add(e.state + " " + Saved.path(e.from) + " -> " + Saved.path(e.to) + (e.why.isEmpty() ? "" : ": " + e.why));
        return all;
    }

    /** A scheduled rule moves only the files that match its type, size and name pattern. */
    @Test
    public void movesOnlyWhatMatches() throws Exception {
        try (World w = new World()) {
            w.file("/Download/IMG_1.jpg", "0123456789", 60);
            w.file("/Download/IMG_2.png", "01234567890", 60);
            w.file("/Download/IMG_3.jpg", "small", 60);
            w.file("/Download/IMG_4.mp4", "0123456789", 60);
            w.file("/Download/party.jpg", "0123456789", 60);
            Rule r = w.rule("/Download", "/Pictures/Camera");
            r.kinds.add(Kind.IMAGE);
            r.least = 10;
            r.names = "IMG_*";
            w.on(r);
            Run run = w.run(r);
            Check.same(World.list("/Download/IMG_3.jpg=small", "/Download/IMG_4.mp4=0123456789", "/Download/party.jpg=0123456789", "/Pictures/Camera/IMG_1.jpg=0123456789",
                    "/Pictures/Camera/IMG_2.png=01234567890"), w.tree());
            Check.same(World.list("DONE /Download/IMG_1.jpg -> /Pictures/Camera/IMG_1.jpg", "DONE /Download/IMG_2.png -> /Pictures/Camera/IMG_2.png"), entries(w, run));
            Run brief = w.store.log.runs().get(0);
            Check.same(World.list(run.id, r.id, "Move pictures to Camera", "2", "0", "0", "21", "false"),
                    World.list(brief.id, brief.rule, brief.name, "" + brief.done, "" + brief.stayed, "" + brief.back, "" + brief.bytes, "" + brief.byHand));
            Check.same("2 files moved (21 B)", Words.done(brief));
            Check.same("2 files moved", Words.sum(w.store.log.runs()));
            Health h = w.store.health(r.id);
            Check.same(World.list("" + w.now, "0", "" + w.now, "2", "0", ""), World.list("" + h.last, "" + h.retry, "" + h.ran, "" + h.done, "" + h.stay, h.why));
        }
    }

    @Test
    public void doesWhatThePreviewShows() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt")) w.file(n);
            Rule r = w.rule("/A", "/B");
            w.store.save(r);
            Plan p = w.plan(r);
            w.file("/A/d.txt");
            w.file("/A/b.txt", "written anew", 60);
            World.Quiet progress = w.new Quiet();
            Run run = w.runner.run(r, p, progress, Stop.NEVER);
            Check.same(World.list("/A/b.txt=written anew", "/A/d.txt", "/B/a.txt", "/B/c.txt"), w.tree());
            Check.same(World.list("DONE /A/a.txt -> /B/a.txt", "STAYED /A/b.txt -> /B/b.txt: It has changed.", "DONE /A/c.txt -> /B/c.txt"), entries(w, run));
            Check.that(run.byHand && progress.all == 15 && progress.done == 15 && progress.files == 3 && progress.doneFiles == 3, "progress");
            Check.same("2 files moved (10 B), 1 stayed", Words.done(run));
            Check.same("“b.txt” stays. It has changed.", w.store.health(r.id).why);
            Check.same(null, w.runner.run(r, new Plan(), progress, Stop.NEVER));
            Check.same(1, w.store.log.runs().size(), "nothing to do is nothing for the log");
            Check.same("", w.store.health(r.id).why);
        }
    }

    @Test
    public void takesBackAMove() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/A/d.txt")) w.file(n);
            Check.that(new File(w.root, "B").mkdir(), "an empty folder");
            Rule r = w.on(w.rule("/A", "/B"));
            List<String> before = w.tree();
            Run run = w.run(r);
            Check.same(4, run.done);
            w.undo(run);
            Check.same(before, w.tree());
            Check.same(World.list("/A", "/B"), w.folders(), "what was there before the rule stays");
            Check.same("4 files moved (20 B), all taken back", Words.done(w.store.log.runs().get(0)));
            Check.same("4 files are back.", Words.back(w.store.log.runs().get(0)));
            Plan p = w.plan(r);
            Check.same(0, p.go.size());
            Check.that(p.stay.size() == 4 && p.stay.get(0).again && p.stay.get(0).why.equals("The rule has taken it once, and it came back."), "" + World.stay(p));
            Check.same(null, w.run(r), "they stay where the user wants them");
            Check.same(before, w.tree());
            w.store.again(r.id);
            run = w.run(r);
            Check.same(4, run.done, "unless the user says so");
            // What has happened since then isn't undone.
            w.file("/B/b.txt", "changed", 1);
            new File(w.root, "B/c.txt").delete();
            w.file("/A/d.txt", "a new one", 1);
            Run back = w.undo(run);
            Check.same(World.list("/A/a.txt", "/A/d (2).txt=d.txt", "/A/d.txt=a new one", "/B/b.txt=changed"), w.tree());
            Check.same(World.list("BACK /A/a.txt -> /B/a.txt", "DONE /A/b.txt -> /B/b.txt: It has changed since then.", "DONE /A/c.txt -> /B/c.txt: It isn't there any more.",
                    "BACK /A/d.txt -> /B/d.txt"), entries(w, back));
            Check.same("4 files moved (20 B), 2 taken back", Words.done(back));
            Check.same("2 files are back, 2 stay.", Words.back(back));
            w.now += 2 * World.MINUTE;
            Check.same(World.list("/A/d.txt -> /B/d.txt"), World.go(w.plan(r)), "the one with another name stays as well");
        }
    }

    @Test
    public void takesBackCopies() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt")) w.file(n);
            Rule r = w.rule("/A", "/B");
            r.act = Rule.Act.COPY;
            w.on(r);
            Run run = w.run(r);
            Check.same(World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/B/a.txt", "/B/b.txt", "/B/c.txt"), w.tree());
            Check.same(3, w.plan(r).before);
            new File(w.root, "A/b.txt").delete();
            w.file("/A/c.txt", "changed", 1);
            Run back = w.undo(run);
            Check.same(World.list("/A/a.txt", "/A/c.txt=changed", "/B/b.txt", "/B/c.txt"), w.tree());
            Check.same("DONE /A/b.txt -> /B/b.txt: The original has changed or gone, so this copy stays.", entries(w, back).get(1));
            Check.same("1 copy is in the trash, 2 stay.", Words.back(back));
            Check.same(World.list("a.txt"), w.trash());
            w.now += 2 * World.MINUTE;
            Check.same(World.list("/A/c.txt -> /B/c.txt"), World.go(w.plan(r)), "the copy isn't made again, but the changed file goes");
        }
    }

    @Test
    public void sortsAndTakesItBack() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.jpg", "/A/b.mp3", "/A/c", "/A/Pictures/d.jpg", "/A/Pictures/e.mp3")) w.file(n);
            List<String> before = w.tree();
            Rule r = w.rule("/A", null);
            r.act = Rule.Act.SORT;
            r.by = Rule.By.KIND;
            r.deep = true;
            w.on(r);
            Run run = w.run(r);
            Check.same(World.list("/A/Music/b.mp3", "/A/Music/e.mp3", "/A/Other/c", "/A/Pictures/a.jpg", "/A/Pictures/d.jpg"), w.tree());
            Check.same(null, w.run(r), "all are where they belong");
            Check.same(World.list("/A", "/A/Music", "/A/Other", "/A/Pictures"), w.folders());
            w.undo(run);
            Check.same(before, w.tree());
            Check.same(World.list("/A", "/A/Pictures"), w.folders(), "the folders that it has made are gone as well");
            Check.same(null, w.run(r));
            Check.same(before, w.tree());
            w.store.again(r.id);
            run = w.run(r);
            w.file("/A/Other/mine.txt");
            w.undo(run);
            Check.same(World.list("/A", "/A/Other", "/A/Pictures"), w.folders(), "unless there is something in them");
        }
    }

    /** Somebody puts files back by hand, or two rules on two devices do it. Each file goes only once. */
    @Test
    public void neverGoesInACircle() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule there = w.on(w.rule("/A", "/B")), back = w.rule("/B", "/A");
            back.both = true;
            back.when.kind = Schedule.Kind.EVERY;
            back.on = true;
            Check.same(there.id, w.runner.circle(back).get(0).id);
            Check.same("“Move files to A” and “Move files to B” would send the same files round in a circle.", w.runner.no(back));
            Check.same(null, w.runner.no(there));
            Check.same("Choose the folder that it looks in.", w.runner.no(new Rule()));
            w.store.save(back);
            SourceException e = Check.fails(SourceException.Kind.UNSUPPORTED, () -> w.run(there));
            Check.same("“Move files to B” and “Move files to A” would send the same files round in a circle.", e.getMessage());
            Check.same(e.getMessage(), w.store.health(there.id).why);
            Check.same(World.list("/A/a.txt"), w.tree());
            // By hand each of them works, and still it ends.
            there.on = back.on = false;
            w.store.save(there);
            w.store.save(back);
            for (int i = 0; i < 5; i++) {
                w.run(there);
                w.run(back);
            }
            Check.same(2, w.store.log.runs().size());
            Check.same(World.list("/A/a.txt"), w.tree());
        }
    }

    @Test
    public void goesOnAfterAStop() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/A/d.txt")) w.file(n);
            Rule r = w.on(w.rule("/A", "/B"));
            StopSwitch stop = new StopSwitch();
            w.before = s -> {
                if (w.asked.size() != 2) return;
                stop.stop();
                throw new StoppedException();
            };
            w.now += 10 * World.MINUTE;
            Check.fails(StoppedException.class, () -> w.runner.run(r.id, stop));
            Check.same(World.list("/A/c.txt", "/A/d.txt", "/B/a.txt", "/B/b.txt"), w.tree());
            Run run = w.store.log.runs().get(0);
            Check.same("Android gave it no more time. The rest goes on later.", run.why);
            Check.same(World.list("DONE /A/a.txt -> /B/a.txt", "DONE /A/b.txt -> /B/b.txt", "STAYED /A/c.txt -> /B/c.txt: The run ended before its turn.",
                    "STAYED /A/d.txt -> /B/d.txt: The run ended before its turn."), entries(w, run));
            Check.same(w.now + 15 * World.MINUTE, w.store.health(r.id).retry);
            w.before = s -> { };
            Check.same(2, w.run(r).done);
            Check.same(0L, w.store.health(r.id).retry);
            w.undo(run);
            Check.same(World.list("/A/a.txt", "/A/b.txt", "/B/c.txt", "/B/d.txt"), w.tree());
            // Somebody has stopped it in the list of jobs. Then it waits for its next time.
            for (String n : World.list("/A/e.txt", "/A/f.txt")) w.file(n);
            w.before = s -> {
                throw new StoppedException();
            };
            w.now += 10 * World.MINUTE;
            Check.fails(StoppedException.class, () -> w.runner.run(r.id, Stop.NEVER));
            Check.same(0L, w.store.health(r.id).retry);
            Check.same(2, w.store.log.runs().size(), "nothing went, so the log doesn't have it");
        }
    }

    /** The battery dies in the middle of it. What was about to happen is in the log, and can be taken back. */
    @Test
    public void knowsWhatHappenedBeforeTheAppEnded() throws Exception {
        for (boolean move : new boolean[] {true, false}) {
            try (World w = new World()) {
                for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/A/d.txt")) w.file(n);
                List<String> before = w.tree();
                Rule r = w.rule("/A", "/B");
                r.act = move ? Rule.Act.MOVE : Rule.Act.COPY;
                w.on(r);
                w.before = s -> {
                    if (w.asked.size() == 3) throw w.end();
                };
                Check.fails(World.Dead.class, () -> w.run(r));
                w.before = s -> { };
                w.begin();
                Run run = w.store.log.runs().get(0);
                Check.same("The app ended before it was through.", run.why);
                Check.same(4, w.store.log.read(run.id).entries.size());
                Check.same(w.store.health(r.id).last + 15 * World.MINUTE, w.store.health(r.id).retry, "it goes on a little later");
                Run back = w.undo(run);
                Check.same(before, w.tree());
                Check.same(3, back.back);
                Check.same("STAYED /A/d.txt -> /B/d.txt: The run ended before its turn.", entries(w, back).get(3));
                Check.same(1, w.run(r).done, "the last one goes at the next time");
            }
        }
    }

    /** The app ended after it had written down what it was about to do, and before anything happened. */
    @Test
    public void leavesNoEmptyRunInTheLog() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule r = w.on(w.rule("/A", "/B"));
            w.before = s -> {
                throw w.end();
            };
            Check.fails(World.Dead.class, () -> w.run(r));
            w.before = s -> { };
            w.begin();
            String cut = w.store.log.runs().get(0).id;
            Check.same(1, w.run(r).done);
            Check.same(1, w.store.log.runs().size());
            Check.same(null, w.store.log.read(cut));
            w.begin();
            Check.same(1, w.store.log.runs().size(), "also after the next start");
        }
    }

    /** The app ended after files were sent back and before that was written down. */
    @Test
    public void finishesAnUndo() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt")) w.file(n);
            List<String> before = w.tree();
            Rule r = w.on(w.rule("/A", "/B"));
            Run run = w.run(r);
            w.asked.clear();
            w.before = s -> {
                if (w.asked.size() == 2) throw new StoppedException();
            };
            Check.fails(StoppedException.class, () -> w.undo(run));
            Check.same(World.list("/A/b.txt", "/A/c.txt", "/B/a.txt"), w.tree());
            w.before = s -> { };
            Check.same(3, w.undo(run).back);
            Check.same(before, w.tree());
            Check.that(w.undo(run).entries.stream().allMatch(e -> e.state == Run.Entry.State.BACK), "once more changes nothing");
            Check.same(before, w.tree());
        }
    }

    @Test
    public void triesAgainWhenAPlaceIsBack() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            Rule r = w.on(w.rule("/A", "/B"));
            w.ear = (m, args) -> {
                if (m.equals("list")) throw World.offline();
            };
            Check.fails(SourceException.Kind.OFFLINE, () -> w.run(r));
            Health h = w.store.health(r.id);
            Check.same("The device can't be reached.", h.why);
            Check.same(w.now + 60 * World.MINUTE, h.retry);
            // It goes away in the middle of it.
            w.ear = (m, args) -> { };
            w.before = s -> w.ear = (m, args) -> {
                throw World.offline();
            };
            Check.fails(SourceException.Kind.OFFLINE, () -> w.run(r));
            Check.same(w.now + 60 * World.MINUTE, w.store.health(r.id).retry);
            w.ear = (m, args) -> { };
            w.before = s -> { };
            Check.same(0, w.store.log.runs().size());
            Check.same(1, w.run(r).done);
            Check.same("", w.store.health(r.id).why);
        }
    }

    @Test
    public void givesUpWhenNothingWorks() throws Exception {
        try (World w = new World()) {
            for (int i = 0; i < 180; i++) w.file("/A/" + i + ".txt");
            Rule r = w.on(w.rule("/A", "/B"));
            w.refuse = s -> "There is no room left.";
            Check.same(null, w.run(r));
            Check.same(150, w.asked.size());
            Check.same(0, w.store.log.runs().size(), "a rule that fails every night doesn't fill the log");
            Check.that(w.store.health(r.id).why.endsWith(".txt” stays. There is no room left.") && w.store.health(r.id).stay == 150, "but the rule says so: " + w.store.health(r.id).why);
            Run run = w.runner.run(r, w.plan(r), w.new Quiet(), Stop.NEVER);
            Check.same(150, run.stayed);
            Check.same(1, w.store.log.runs().size(), "by hand it is in the log");
            w.asked.clear();
            int[] n = {0};
            w.refuse = s -> n[0]++ % 50 == 7 ? null : "There is no room left.";
            Check.same(4, w.run(r).done);
            Check.same(180, w.asked.size(), "as long as some of them work, it goes on");
        }
    }

    @Test
    public void goesOnWhileSomeFilesWork() throws Exception {
        try (World w = new World()) {
            for (int i = 0; i < 300; i++) w.file("/A/" + i + ".txt");
            Rule r = w.on(w.rule("/A", "/B"));
            w.refuse = s -> (w.asked.size() - 1) / 50 % 2 == 0 ? "This file can't be read." : null;
            Check.same(150, w.run(r).done);
            Check.same(300, w.asked.size(), "three groups in which nothing works don't end it, if others are in between");
        }
    }

    /** What lies at the target already counts as taken, so nobody has to delete it twice. */
    @Test
    public void copiesNothingAgain() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/a.txt", "/B/a.txt")) w.file(n);
            Rule r = w.rule("/A", "/B");
            r.act = Rule.Act.COPY;
            w.on(r);
            Check.same(null, w.run(r));
            Check.that(new File(w.root, "B/a.txt").delete(), "the user deletes the copy");
            Check.same(null, w.run(r));
            Check.same(World.list("/A/a.txt"), w.tree());
        }
    }

    /** A move that ends between its copy and the last step has moved nothing yet. */
    @Test
    public void knowsAMoveThatIsHalfDone() throws Exception {
        for (boolean move : new boolean[] {true, false}) {
            try (World w = new World()) {
                w.file("/A/a.txt");
                Rule r = w.rule("/A", "/B");
                r.act = move ? Rule.Act.MOVE : Rule.Act.COPY;
                w.store.save(r);
                w.before = s -> {
                    try {
                        w.file("/B/a.txt");
                    } catch (java.io.IOException e) {
                        throw new AssertionError(e);
                    }
                    throw new StoppedException();
                };
                Plan p = w.plan(r);
                Check.fails(StoppedException.class, () -> w.runner.run(r, p, w.new Quiet(), Stop.NEVER));
                Check.same(World.list(move ? "STAYED /A/a.txt -> /B/a.txt: The run ended before its turn." : "DONE /A/a.txt -> /B/a.txt"), entries(w, w.store.log.runs().get(0)));
            }
        }
    }

    /** At some services a copy gets the time at which it was made. */
    @Test
    public void takesBackFilesWithAnotherTime() throws Exception {
        try (World w = new World(); World far = new World()) {
            w.file("/A/a.txt");
            far.keepsTime = w.keepsTime = false;
            Rule r = w.rule("/A", null);
            r.to = Spot.save(far.id, "/");
            w.on(r);
            Run run = w.run(r);
            Check.same(World.list("/a.txt"), far.tree());
            Check.same(1, w.undo(run).back);
            Check.same(World.list("/A/a.txt"), w.tree());
        }
    }

    /** Android ends the run each time in the middle of the same big file. */
    @Test
    public void leavesOutWhatTakesTooLong() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            w.file("/A/b.txt");
            File big = new File(w.root, "A/big.mkv");
            try (java.io.RandomAccessFile f = new java.io.RandomAccessFile(big, "rw")) {
                f.setLength(60_000_000);
            }
            big.setLastModified(w.now - 60 * World.MINUTE);
            Rule r = w.on(w.rule("/A", "/B"));
            StopSwitch stop = new StopSwitch();
            w.before = s -> {
                if (!s.item.name.equals("big.mkv")) return;
                w.now += 9 * World.MINUTE;
                stop.stop();
                throw new StoppedException();
            };
            Check.fails(StoppedException.class, () -> w.runner.run(r.id, stop));
            Check.same(2, w.store.log.runs().get(0).done);
            Check.same(null, w.run(r), "it isn't tried again and again");
            Check.same("“big.mkv” would take longer than Android gives an app in the background. Run this rule yourself to take it along.", w.store.health(r.id).why);
            Check.same(1, w.store.health(r.id).stay);
            w.before = s -> { };
            Check.same(1, w.runner.run(r, w.plan(r), w.new Quiet(), Stop.NEVER).done);
            Check.that(new File(w.root, "B/big.mkv").length() == 60_000_000, "by hand it goes");
            w.run(r);
            Check.same("", w.store.health(r.id).slow);
        }
    }

    @Test
    public void runsOneRuleAtATime() throws Exception {
        try (World w = new World()) {
            w.file("/A/a.txt");
            w.file("/C/c.txt");
            Rule a = w.on(w.rule("/A", "/B")), c = w.on(w.rule("/C", "/D"));
            Thread[] other = {null};
            Throwable[] failed = {null};
            int[] running = {0}, most = {0};
            w.before = s -> {
                most[0] = Math.max(most[0], ++running[0]);
                if (other[0] == null) {
                    other[0] = new Thread(() -> {
                        try {
                            w.runner.run(c.id, Stop.NEVER);
                        } catch (Throwable t) {
                            failed[0] = t;
                        }
                    });
                    other[0].start();
                    StopSwitch stop = new StopSwitch();
                    stop.stop();
                    Thread third = new Thread(() -> Check.fails(StoppedException.class, () -> w.runner.run(c.id, stop)));
                    third.start();
                    try {
                        third.join(5000);
                        Thread.sleep(200);
                    } catch (InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    Check.that(!third.isAlive(), "waiting ends with the stop");
                }
                running[0]--;
            };
            w.runner.run(a.id, Stop.NEVER);
            other[0].join(5000);
            Check.same(null, failed[0]);
            Check.same(1, most[0]);
            Check.same(World.list("/B/a.txt", "/D/c.txt"), w.tree());
            Check.same(null, w.runner.run("00000000", Stop.NEVER), "a rule that isn't there any more");
        }
    }

    /** A folder goes into the vault. Nothing in the rules says any more what was in it. */
    @Test
    public void forgetsWhatIsPrivateNow() throws Exception {
        try (World w = new World()) {
            for (String n : World.list("/A/secret.txt", "/A/b.txt", "/C/c.txt")) w.file(n);
            Rule a = w.rule("/A", "/B"), c = w.on(w.rule("/C", "/D"));
            w.on(a);
            Run first = w.run(a), second = w.run(c);
            w.runner.forget(w.id, "/B/secret.txt");
            Check.same(World.list("DONE /A/b.txt -> /B/b.txt"), entries(w, first));
            Check.same(1, w.store.log.runs().get(1).done);
            Check.that(w.store.rule(a.id).on, "a single file says nothing about the rule");
            w.runner.forget(w.id, "/A");
            Check.same(Collections.singletonList(second.id), ids(w));
            Rule now = w.store.rule(a.id);
            Check.that(!now.on && now.from.isEmpty() && now.to.equals(a.to), "its folder has gone");
            Check.that(w.store.rule(c.id).on, "the other rule goes on");
            try (Stream<Path> all = Files.walk(w.app.toPath())) {
                for (Path p : (Iterable<Path>) all::iterator) {
                    if (Files.isRegularFile(p)) Check.that(!new String(Files.readAllBytes(p), "ISO-8859-1").contains("secret"), "nothing is left in " + p);
                }
            }
            w.undo(second);
            Check.that(w.tree().contains("/C/c.txt"), "" + w.tree());
            // Also the names of folders that the rule has made.
            for (String n : World.list("/E/1.jpg", "/E/2.secret")) w.file(n);
            Rule e = w.rule("/E", "/F");
            e.by = Rule.By.ENDING;
            Run third = w.run(w.on(e));
            Check.same(World.list(w.spot("/F"), w.spot("/F/jpg"), w.spot("/F/secret")), w.store.log.read(third.id).made);
            w.runner.forget(w.id, "/F/secret");
            Check.same(World.list(w.spot("/F"), w.spot("/F/jpg")), w.store.log.read(third.id).made);
        }
    }

    private static List<String> ids(World w) throws Exception {
        List<String> all = new ArrayList<>();
        for (Run r : w.store.log.runs()) all.add(r.id);
        return all;
    }

    /** From one volume to another, and back. */
    @Test
    public void movesBetweenPlaces() throws Exception {
        try (World w = new World(); World card = new World()) {
            for (String n : World.list("/A/a.txt", "/A/b.txt", "/A/c.txt", "/A/d.txt", "/A/e.txt")) w.file(n);
            List<String> before = w.tree();
            Rule r = w.rule("/A", null);
            r.to = Spot.save(card.id, "/Backup/new");
            w.on(r);
            Check.that(w.plan(r).free > 0 && w.plan(w.rule("/A", "/B")).free == -1, "only what goes to another volume needs room there");
            Run run = w.run(r);
            Check.same(5, run.done);
            Check.same(World.list("/Backup/new/a.txt", "/Backup/new/b.txt", "/Backup/new/c.txt", "/Backup/new/d.txt", "/Backup/new/e.txt"), card.tree());
            Check.same(0, w.tree().size());
            w.undo(run);
            Check.same(before, w.tree());
            Check.same(0, card.tree().size());
            Check.same(0, card.folders().size());
            FileItem a = w.source().stat("/A/a.txt", Stop.NEVER);
            Check.same(w.now - 80 * World.MINUTE, a.modified, "with its time");
        }
    }
}
