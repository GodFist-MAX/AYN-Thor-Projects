package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Places that can't do everything or do it in their own way, and files that change, break or stick in the middle of the work. */
public final class OddPlacesTest {
    private final World w = new World();
    private final String a = w.a.id(), b = w.b.id();
    private static final byte[] BIG = SourceContract.bytes(600_000, 7);

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private Job done(Job job) throws InterruptedException {
        w.finish(job);
        Check.same(Job.State.DONE, job.state(), World.story(job));
        return job;
    }

    private void is(String files, String... bin) {
        Check.same(files, w.files(), World.story(w));
        Check.same(Arrays.asList(bin), w.bin(), World.story(w));
    }

    private static List<Problem.Why> whys(Job job) {
        return job.problems().stream().map(p -> p.why).collect(Collectors.toList());
    }

    private void undo(Job job, Map<String, String> before) throws InterruptedException {
        Check.that(job.canUndo(), "can be undone: " + World.story(job));
        done(w.ops.undo(job));
        Check.same(before, w.tree(), World.story(w));
        Check.same(Collections.emptyList(), w.trash(), World.story(w));
    }

    // Files that change while they are read

    private interface Change {
        void now(World w);
    }

    private void changes(boolean move, Change change) throws Exception {
        World t = new World();
        t.a.file("/in/f", BIG, 1000);
        t.b.folder("/out");
        Job job = t.finish(move ? t.ops.move(t.a.id(), list("/in/f"), t.b.id(), "/out") : t.ops.copy(t.a.id(), list("/in/f"), t.b.id(), "/out"));
        Check.same(Job.State.DONE, job.state());
        int points = t.script.points(), lost = 0;
        t.close();
        for (int point = 1; point <= points; point++) {
            World w = new World();
            w.a.file("/in/f", BIG, 1000);
            w.b.folder("/out");
            w.script.at(point, () -> change.now(w));
            job = w.finish(move ? w.ops.move(w.a.id(), list("/in/f"), w.b.id(), "/out") : w.ops.copy(w.a.id(), list("/in/f"), w.b.id(), "/out"));
            String when = (move ? "move" : "copy") + ", a change at point " + point + " of " + points;
            Check.same(Collections.emptyList(), w.parts(), when);
            // Whatever was written last is somewhere, and a copy is always one of the two whole files.
            String now = w.a.has("/in/f") ? new String(w.a.data("/in/f")) : null, copy = w.b.has("/out/f") ? new String(w.b.data("/out/f")) : null;
            String old = new String(BIG), fresh = "something new";
            Check.that(copy == null || copy.equals(old) || copy.equals(fresh), when + ": a mixed copy" + World.story(w));
            if (!fresh.equals(now) && !fresh.equals(copy) && (!move || ++lost > 1)) throw new AssertionError(when + ": the change got lost" + World.story(w));
            w.close();
        }
    }

    @Test
    public void whatWasReadIsRightAlsoWhenClosingFails() throws Exception {
        w.a.badCloses = w.b.badCloses = true;
        w.a.file("/in/f", BIG, 1000).file("/in/g", "g", 2000);
        w.b.folder("/out").folder("/moved");
        Job copy = done(w.ops.copy(a, list("/in"), b, "/out"));
        Check.same(Collections.emptyList(), copy.problems());
        Map<String, String> before = w.tree();
        Job move = done(w.ops.move(a, list("/in"), b, "/moved"));
        Check.same(Collections.emptyList(), move.problems());
        Check.that(!w.a.has("/in") && w.b.has("/moved/in/f") && w.b.has("/out/in/g"), World.story(w));
        undo(move, before);
        done(w.ops.trash(b, list("/out/in")));
        Check.same("/out/in", Trash.list(w.b, "/", Stop.NEVER).get(0).was);
        w.close();
    }

    /** Nobody can see a change that comes after the last look at the original and before its deletion. That is a single point. */
    @Test
    public void aChangeInTheMiddleIsNeverLost() throws Exception {
        Change change = w -> {
            if (w.a.has("/in/f")) w.a.file("/in/f", "something new", 5_000_000);
            else w.b.file("/out/f", "something new", 5_000_000);
        };
        changes(false, change);
        changes(true, change);
    }

    @Test
    public void aFileThatNeverStandsStill() throws Exception {
        w.a.file("/in/log", "1", 1000);
        w.b.folder("/out");
        int[] n = {1};
        for (int p = 1; p < 2000; p++) w.script.at(p, () -> {
            if (w.a.has("/in/log")) w.a.file("/in/log", "line " + ++n[0], 1000 + n[0]);
        });
        Job copy = done(w.ops.copy(a, list("/in/log"), b, "/out"));
        Check.same(0, copy.failed(), World.story(copy));
        Check.that(w.b.has("/out/log"), "a log is copied as it is");
        Job move = w.finish(w.ops.move(a, list("/in/log"), b, "/"));
        Check.same(Job.State.FAILED, move.state());
        Check.same(list("CHANGED"), list(whys(move).get(0).name()));
        Check.that(w.a.has("/in/log") && !w.b.has("/log"), "but it isn't moved");
        Check.same(Collections.emptyList(), w.parts());
        w.close();
    }

    // Broken storage

    @Test
    public void aBrokenCopyNeverCostsTheOriginal() throws Exception {
        w.a.file("/in/f", BIG, 1000).file("/in/g", "good", 1000);
        w.b.folder("/out");
        w.b.broken.add("f");
        Job job = done(w.ops.move(a, list("/in/f", "/in/g"), b, "/out"));
        Check.same(Collections.singletonList(Problem.Why.CHECK_FAILED), whys(job), World.story(job));
        Check.that(Arrays.equals(BIG, w.a.data("/in/f")), "the original is still there");
        Check.that(!w.b.has("/out/f") && w.b.has("/out/g") && !w.a.has("/in/g"), "the broken copy is gone, the other file moved");
        w.b.broken.clear();
        Job again = done(w.ops.retry(job));
        Check.same(0, again.failed());
        Check.that(Arrays.equals(BIG, w.b.data("/out/f")) && !w.a.has("/in/f"), World.story(w));
        w.close();
    }

    @Test
    public void anOriginalThatCanNotBeDeleted() throws Exception {
        w.a.file("/in/f", "f", 1000).file("/in/g", "g", 2000);
        w.b.folder("/out");
        w.a.stuck.add("/in/f");
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        Check.same(Collections.singletonList(Problem.Why.ORIGINAL_STAYS), whys(job), World.story(job));
        is("a/in/f=f, b/out/in/f=f, b/out/in/g=g");
        w.a.stuck.clear();
        undo(job, before);
        w.close();
    }

    // Links

    @Test
    public void links() throws Exception {
        w.a.file("/real", "content", 1000).file("/dir/x", "x", 1000).link("/in/file", "/real").link("/in/folder", "/dir").link("/in/nowhere", "/gone");
        w.a.folder("/to");
        w.b.folder("/out");
        Job copy = done(w.ops.copy(a, list("/in"), b, "/out"));
        Check.same("content", new String(w.b.data("/out/in/file")), "a link is copied as the file behind it");
        Check.same(2, copy.failed(), World.story(copy));
        Check.that(!w.b.has("/out/in/folder") && !w.b.has("/out/in/nowhere"), "a folder behind a link isn't followed");
        Job away = done(w.ops.move(a, list("/in"), b, "/"));
        Check.same(Arrays.asList(Problem.Why.LINK, Problem.Why.LINK, Problem.Why.LINK, Problem.Why.LINK).subList(0, away.failed()), whys(away));
        Check.that(w.a.has("/in/file") && w.a.has("/in/folder"), "links never move to another place");
        Job inside = done(w.ops.move(a, list("/in"), a, "/to"));
        Check.same(0, inside.failed());
        Check.that(w.a.has("/to/in/folder") && !w.a.has("/in"), "on the same disk they move as what they are");
        w.close();
    }

    // Names and times

    @Test
    public void namesThatACardRefuses() throws Exception {
        w.a.file("/in/what?.txt", "1", 1000).file("/in/a: b/c|d", "2", 2000).file("/in/fine", "3", 3000);
        w.b.folder("/out").fat = true;
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        is("b/out/in/a_ b/c_d=2, b/out/in/fine=3, b/out/in/what_.txt=1");
        Check.same(0, job.failed());
        Check.same(3, job.notes(), World.story(job));
        undo(job, before);
        w.close();
    }

    /** On servers, names can be written in another way than UTF-8. What can't be read of them comes as half a letter. */
    @Test
    public void namesThatNobodyCanRead() throws Exception {
        w.a.file("/in/latin-\udce4.txt", "1", 1000).file("/in/\ud83d\ude00.txt", "2", 2000);
        w.b.folder("/out").fat = true;
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        is("b/out/in/latin-_.txt=1, b/out/in/\ud83d\ude00.txt=2");
        Check.same(0, job.failed());
        Check.same(1, job.notes(), World.story(job));
        undo(job, before);
        w.close();
    }

    @Test
    public void bigAndSmallLettersOnACard() throws Exception {
        w.a.file("/in/Saves/1", "1", 1000).file("/in/saves/1", "2", 2000).file("/in/A", "3", 3000).file("/in/a", "4", 4000);
        w.b.folder("/out").noCase = true;
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        Check.same(0, job.failed(), World.story(job));
        Check.same(Arrays.asList("1", "2", "3", "4"), new ArrayList<>(w.contents()), "nothing went over anything: " + w.files());
        undo(job, before);
        w.close();
    }

    @Test
    public void timesThatAPlaceCanNotKeep() throws Exception {
        for (int way = 0; way < 4; way++) {
            World w = new World();
            w.a.file("/in/f", "f", 1_234_567).file("/in/sub/g", "g", 2_345_678);
            w.b.folder("/out");
            if (way == 0) w.b.cannot(Can.SET_TIME);
            if (way == 1) w.b.coarse = true;
            if (way == 2) w.b.coarse = w.b.timesFirst = true;
            if (way == 3) w.a.timesFirst = true;
            Map<String, String> before = w.tree();
            Job job = w.finish(w.ops.move(w.a.id(), list("/in"), w.b.id(), "/out"));
            Check.same(0, job.failed(), World.story(job));
            w.finish(w.ops.undo(job));
            Check.same(before, w.tree(), "way " + way + World.story(w));
            w.close();
        }
    }

    // Private places

    @Test
    public void aMoveIntoAPrivatePlaceLeavesNothingBehind() throws Exception {
        w.a.file("/in/diary.txt", "secret", 1000).file("/in/more/photo", BIG, 2000);
        w.b.folder("/vault").can(Can.PRIVATE);
        List<String> removed = new ArrayList<>(), vanished = new ArrayList<>();
        w.ops.remover((from, item, stop) -> {
            removed.add(item.path);
            from.delete(item.path, stop);
        });
        w.ops.listen(new Ops.Listener() {
            @Override
            public void vanished(String source, String path) {
                vanished.add(path);
            }
        });
        w.user = q -> q.kind == Question.Kind.FOREVER ? Choice.GO_ON : Cases.replace(q);
        Job job = done(w.ops.move(a, list("/in"), b, "/vault"));
        Check.same(Question.Why.INTO_PRIVATE, w.asked.get(0).why, "it says so before it starts");
        is("b/vault/in/diary.txt=secret, b/vault/in/more/photo=600000 bytes " + Arrays.hashCode(BIG));
        Check.same(list("/in/diary.txt", "/in/more/photo"), removed);
        Check.same(list("/in", "/in"), vanished, "the news is about what was picked, at the start and at the end");
        Check.that(!job.canUndo(), "only its own screen takes something out again");
        String[] written = new File(w.home, "jobs").list();
        Check.that(written == null || written.length == 0, "nothing is written down");
        w.ops.forget(a, "/in");
        Check.same(0, w.ops.jobs().size());
        w.close();
    }

    @Test
    public void aCopyIntoAPrivatePlaceIsReadBack() throws Exception {
        w.ops.options.checkContent = false;
        w.a.file("/in/f", BIG, 1000);
        w.b.folder("/vault").can(Can.PRIVATE);
        w.b.broken.add("f");
        w.user = q -> Choice.GO_ON;
        Job job = w.finish(w.ops.move(a, list("/in/f"), b, "/vault"));
        Check.same(Collections.singletonList(Problem.Why.CHECK_FAILED), whys(job));
        Check.that(w.a.has("/in/f"), "also when the user has switched that off");
        w.close();
    }

    // One folder under two names

    @Test
    public void theSameFolderUnderTwoNames() throws Exception {
        for (boolean trash : new boolean[] {true, false}) {
            for (boolean move : new boolean[] {true, false}) {
                World w = new World();
                MemorySource twin = new MemorySource(w.a.id() + "twin", w.a);
                Sources.put(twin);
                w.a.file("/in/f", "only one", 1000).file("/in/sub/g", "another", 2000);
                if (!trash) {
                    w.a.cannot(Can.MOVE);
                    twin.cannot(Can.MOVE);
                }
                w.user = q -> q.kind != Question.Kind.EXISTS ? Choice.GO_ON : q.choices.contains(Choice.MERGE) ? Choice.MERGE : Choice.REPLACE;
                Map<String, String> before = w.tree();
                List<String> what = list("/in/f", "/in/sub");
                Job job = w.finish(move ? w.ops.move(w.a.id(), what, twin.id(), "/in") : w.ops.copy(w.a.id(), what, twin.id(), "/in"));
                Check.same(before, w.tree(), "trash " + trash + ", move " + move + World.story(w));
                Check.same(0, job.failed(), World.story(job));
                Check.same(Collections.emptyList(), w.parts());
                Sources.drop(twin.id());
                w.close();
            }
        }
    }

    // Several disks behind one place

    @Test
    public void disksThatNobodyKnewOf() throws Exception {
        for (boolean far : new boolean[] {true, false}) {
            for (boolean tells : new boolean[] {true, false}) {
                World w = new World();
                w.a.disks.add("/mnt");
                w.a.tellsDisks = tells;
                if (far) w.a.can(Can.FAR);
                w.a.file("/in/f", BIG, 1000).file("/in/sub/g", "g", 2000).folder("/mnt/to");
                Map<String, String> before = w.tree();
                Job job = w.finish(w.ops.move(w.a.id(), list("/in"), w.a.id(), "/mnt/to"));
                // Without a way to know it before, a whole folder can't change its disk. A second try copies it.
                if (job.failed() > 0) job = w.finish(w.ops.retry(job));
                String when = "far " + far + ", tells " + tells;
                Check.same(0, job.failed(), when + World.story(w));
                Check.that(w.a.has("/mnt/to/in/sub/g") && !w.a.has("/in") && w.parts().isEmpty(), when + w.files());
                w.finish(w.ops.undo(job));
                Check.same(before, w.tree(), when + World.story(w));
                w.close();
            }
        }
    }

    // Servers

    /** Where a server hides files, folders stay, also the empty ones in its trash. No job waits for those. */
    @Test
    public void aServerThatHidesFiles() throws Exception {
        for (int point = 0, points = 0; point <= points; point++) {
            World w = new World();
            w.a.file("/in/f", "new", 1000).file("/in/.g", "new", 2000);
            w.b.file("/out/f", "old", 1000).file("/out/.g", "old", 2000).can(Can.FAR).hides = true;
            w.b.tellsPart = false; // Such a place cleans up after itself.
            Map<String, String> before = w.tree();
            if (point > 0) w.script.at(point, () -> w.b.offline = true);
            Job job = w.ops.copy(w.a.id(), list("/in/f", "/in/.g"), w.b.id(), "/out");
            w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
            if (point == 0) points = w.script.points();
            w.b.offline = false;
            w.ops.poke();
            String when = "a break at point " + point + " of " + points;
            Check.same(Job.State.DONE, w.finish(job).state(), when + World.story(job));
            Check.same("a/in/.g=new, a/in/f=new, b/out/.g=new, b/out/f=new", w.files(), when);
            Check.same(Job.State.DONE, w.finish(w.ops.undo(job)).state(), when + World.story(w));
            Check.same(before, w.tree(), when + World.story(w));
            Check.same(Collections.emptyList(), w.bin(), when + World.story(w));
            w.close();
        }
    }

    @Test
    public void manySmallFilesToAServer() throws Exception {
        for (int i = 0; i < 400; i++) w.a.file("/in/" + i % 7 + "/" + i, "file " + i, 1000 + i);
        w.b.folder("/out").can(Can.FAR);
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        Check.same(0, job.failed());
        Check.same(0, (int) w.files().chars().filter(c -> c == '=').count() - 400);
        Check.that(!w.a.has("/in"), "all folders are gone as well");
        Progress.Now p = job.progress();
        Check.same(p.allItems, p.items, "the count is right at the end");
        Check.same(p.allBytes, p.bytes);
        undo(job, before);
        w.close();
    }

    @Test
    public void aServerThatGoesAwayWhileSomethingIsTriedOut() throws Exception {
        World t = new World();
        t.a.can(Can.FAR).file("/in/f", "f", 1000).folder("/to");
        t.finish(t.ops.move(t.a.id(), list("/in/f"), t.a.id(), "/to"));
        int points = t.script.points();
        t.close();
        for (int point = 1; point <= points; point++) {
            for (boolean stop : new boolean[] {true, false}) {
                World w = new World();
                w.a.can(Can.FAR).file("/in/f", "f", 1000).folder("/to");
                w.script.at(point, () -> w.a.offline = true);
                Job job = w.ops.move(w.a.id(), list("/in/f"), w.a.id(), "/to");
                w.until(() -> job.state() == Job.State.OFFLINE || !job.alive);
                if (stop) {
                    job.stop();
                    w.rest();
                }
                w.a.offline = false;
                w.ops.poke();
                w.rest();
                String when = "away at point " + point + " of " + points + ", stop " + stop;
                Check.same(Collections.emptyList(), w.parts(), when + World.story(w));
                Check.that(w.a.has("/in/f") != w.a.has("/to/f"), when);
                w.close();
            }
        }
    }

    // A place that compares what arrives

    @Test
    public void nothingIsReadBackThatWasChecked() throws Exception {
        w.a.file("/in/f", BIG, 1000);
        w.b.folder("/out").compares = true;
        done(w.ops.move(a, list("/in/f"), b, "/out"));
        Check.same(0, w.b.opened.get());
        w.b.compares = false;
        w.a.file("/in/g", BIG, 1000);
        done(w.ops.move(a, list("/in/g"), b, "/out"));
        Check.same(1, w.b.opened.get());
        w.close();
    }

    // A place with a trash of its own

    @Test
    public void saysBeforehandWhatOnlyThePlaceCanBringBack() throws Exception {
        w.b.can(Can.TRASH).file("/out/1", "1", 1000).file("/out/2", "2", 2000).file("/out/3", "3", 3000);
        w.b.tellsNotes = false;
        Job first = done(w.ops.trash(b, list("/out/1")));
        Check.same(0, w.asked.size(), "nobody can know it before the first time");
        Check.same(Collections.singletonList(Problem.Why.OWN_TRASH), whys(first));
        Check.that(!first.canUndo() && w.ops.undoable() == null, "no undo that can't be");
        w.user = q -> Choice.GO_ON;
        Job second = done(w.ops.trash(b, list("/out/2")));
        Check.same(1, w.asked.size());
        Check.same(Question.Kind.FOREVER, w.asked.get(0).kind);
        Check.same(Question.Why.OWN_TRASH, w.asked.get(0).why);
        Check.same(0, second.notes(), "said once is enough");
        w.a.file("/in/3", "new", 4000);
        w.user = q -> Choice.REPLACE;
        Job third = done(w.ops.copy(a, list("/in/3"), b, "/out"));
        Question q = w.asked.get(1);
        Check.that(q.kind == Question.Kind.EXISTS && q.forever && q.why == Question.Why.OWN_TRASH, "a conflict says it as well");
        is("a/in/3=new, b/out/3=new", "1", "2", "3");
        done(w.ops.undo(third));
        is("a/in/3=new, b/out/", "1", "2", "3");
        w.close();
    }

    @Test
    public void aNameThatIsTakenKeepsSomethingInTheTrash() throws Exception {
        w.a.can(Can.TRASH).file("/in/f", "old", 1000);
        Job job = done(w.ops.trash(a, list("/in/f")));
        w.a.file("/in/f", "new", 2000);
        Job undo = w.finish(w.ops.undo(job));
        Check.same(Job.State.FAILED, undo.state());
        Check.same(Collections.singletonList(Problem.Why.EXISTS), whys(undo));
        is("a/in/f=new", "old");
        w.a.remove("/in/f");
        Check.that(job.canUndo(), "it can be tried again");
        done(w.ops.undo(job));
        is("a/in/f=old");
        w.close();
    }

    private static Job.State both(World w, Job job) throws InterruptedException {
        w.finish(job);
        return job.state();
    }

    /** In a folder that somebody else shares, one call for each file would delete it for that person as well. */
    @Test
    public void aFolderGoesToItsOwnTrashInOneCall() throws Exception {
        for (int way = 0; way < 8; way++) {
            World w = new World();
            w.a.can(Can.TRASH).tellsNotes = way < 4;
            w.a.file("/in/f", "f", 1000).file("/in/sub/g", "g", 2000).file("/in/sub/deep/h", BIG, 3000).folder("/in/empty").file("/x", "x", 4000);
            w.b.folder("/out");
            w.user = q -> Choice.GO_ON;
            Map<String, String> before = w.tree();
            List<String> what = list("/in", "/x");
            Job job;
            switch (way % 4) {
                case 0: job = w.ops.move(w.a.id(), what, w.b.id(), "/out"); break;
                case 1: job = w.ops.trash(w.a.id(), what); break;
                case 2: job = w.ops.delete(w.a.id(), what, true); break;
                default: job = w.ops.rename(w.a.id(), Collections.singletonMap("/in", "/new"));
            }
            String when = "way " + way;
            Check.same(Job.State.DONE, both(w, job), when + World.story(w));
            Check.same(0, job.failed(), when + World.story(w));
            Check.same(way % 4 == 3 ? Collections.emptyList() : what, w.a.trashed, when);
            Check.same(Collections.emptyList(), w.a.deleted, when);
            Check.that(!w.a.has("/in"), when);
            if (way % 4 == 0) {
                Map<String, String> after = w.tree();
                Job undo = w.ops.undo(job);
                Check.same(Job.State.DONE, both(w, undo), when + World.story(w));
                Check.same(before, w.tree(), when + World.story(w));
                w.a.trashed.clear();
                w.a.deleted.clear();
                Check.same(Job.State.DONE, both(w, w.ops.undo(undo)), when + World.story(w));
                Check.same(after, w.tree(), when + World.story(w));
                Check.same(new HashSet<>(what), new HashSet<>(w.a.trashed), when + ", done again" + World.story(w));
                Check.same(Collections.emptyList(), w.a.deleted, when + ", done again");
            }
            w.close();
        }
    }

    @Test
    public void aSecondTryBringsOnlyTheRest() throws Exception {
        for (int way = 0; way < 8; way++) {
            boolean fat = (way & 1) > 0, firstFirst = (way & 2) > 0;
            World w = new World();
            w.a.can(Can.TRASH).tellsNotes = way < 4;
            w.a.file("/in/a?", "a", 1000).file("/in/b", "b", 2000).file("/in/sub/c", "c", 3000).folder("/in/empty");
            w.b.folder("/out").fat = fat;
            Map<String, String> before = w.tree();
            String when = "way " + way;
            w.a.unreadable.add("/in/b");
            Job job = w.ops.move(w.a.id(), list("/in"), w.b.id(), "/out");
            Check.same(Job.State.DONE, both(w, job), when + World.story(w));
            Check.same(Arrays.asList(Problem.Why.DENIED, Problem.Why.NOT_WHOLE), whys(job).stream().filter(x -> !x.note()).collect(Collectors.toList()));
            Check.that(w.a.trashed.isEmpty() && w.a.deleted.isEmpty() && w.a.has("/in/a?") && w.a.has("/in/sub/c"), when + ": all of it stays");
            w.a.unreadable.clear();
            w.a.opened.set(0);
            Job again = w.ops.retry(job);
            Check.same(Job.State.DONE, both(w, again), when + World.story(w));
            Check.same(0, again.failed(), when + World.story(w));
            Check.same(0, w.asked.size(), when + ": nothing to ask");
            Check.same(1, w.a.opened.get(), when + ": only the rest is read");
            Check.same(Collections.singletonList("/in"), w.a.trashed, when);
            Check.same(Collections.emptyList(), w.a.deleted, when);
            Check.that(w.files().equals("b/out/in/" + (fat ? "a_" : "a?") + "=a, b/out/in/b=b, b/out/in/empty/, b/out/in/sub/c=c"), when + w.files());
            Map<String, String> after = w.tree();
            Job one = w.ops.undo(firstFirst ? job : again);
            Check.same(Job.State.DONE, both(w, one), when + World.story(w));
            Check.same(new HashSet<>(Arrays.asList("a", "b", "c")), new HashSet<>(w.contents()), when + World.story(w));
            Job two = w.ops.undo(firstFirst ? again : job);
            Check.same(Job.State.DONE, both(w, two), when + World.story(w));
            Check.same(before, w.tree(), when + World.story(w));
            w.a.trashed.clear();
            w.a.deleted.clear();
            Job redo = w.ops.undo(two);
            Check.same(Job.State.DONE, both(w, redo), when + World.story(w));
            Check.same(Job.State.DONE, both(w, w.ops.undo(one)), when + World.story(w));
            // The second try needs the copies of the first one.
            if (redo.failed() > 0) Check.that(firstFirst && both(w, w.ops.retry(redo)) == Job.State.DONE, when + World.story(w));
            Check.same(after, w.tree(), when + ", done again" + World.story(w));
            Check.same(Collections.singletonList("/in"), w.a.trashed, when + ", done again" + World.story(w));
            Check.same(Collections.emptyList(), w.a.deleted, when + ", done again" + World.story(w));
            w.close();
        }
    }

    /** What changes before the last look keeps the folder where it is. What changes after it can still be brought back. */
    @Test
    public void aFolderThatChangesMeanwhile() throws Exception {
        List<Change> changes = Arrays.asList(w -> {
            if (w.a.has("/in/sub")) w.a.file("/in/sub/new", "something new", 5_000_000);
        }, w -> {
            if (w.a.has("/in/f")) w.a.file("/in/f", "something new", 5_000_000);
        }, w -> {
            if (w.b.has("/out/in/f")) w.b.remove("/out/in/f");
        }, w -> {
            // An empty one only keeps the name for the copy that is about to come.
            if (w.b.has("/out/in/sub/g") && w.b.data("/out/in/sub/g").length > 0) w.b.file("/out/in/sub/g", "something new", 5_000_000);
        });
        for (int what = 0; what < changes.size(); what++) {
            Change change = changes.get(what);
            int stays = 0, lost = 0;
            for (int point = 1, points = 1; point <= points; point++) {
                World w = new World();
                w.a.can(Can.TRASH).file("/in/f", "f", 1000).file("/in/sub/g", "g", 2000).folder("/in/empty");
                w.b.folder("/out");
                boolean[] changed = {false};
                w.script.at(point, () -> {
                    String before = w.files();
                    change.now(w);
                    changed[0] = !before.equals(w.files());
                });
                Job job = w.ops.move(w.a.id(), list("/in"), w.b.id(), "/out");
                both(w, job);
                points = Math.max(points, w.script.points());
                String when = "change " + what + " at point " + point + " of " + points;
                Check.that(w.contents().containsAll(Arrays.asList("f", "g")) || what == 1, when + ": nothing is lost" + World.story(w));
                // Between the last byte of a copy and the first looks at it, nobody can tell a change from a bad copy.
                boolean there = w.contents().contains("something new") || what == 3 && changed[0] && ++lost <= 2;
                Check.same(changed[0] && what != 2, there, when + World.story(w));
                Check.same(Collections.emptyList(), w.parts(), when);
                if (whys(job).contains(Problem.Why.ORIGINAL_STAYS)) stays++;
                Check.same(w.a.has("/in"), job.failed() > 0, when + World.story(w));
                both(w, w.ops.undo(job));
                Check.that(w.a.has("/in/f") && w.a.has("/in/sub/g") && w.a.has("/in/empty"), when + " and undo" + World.story(w));
                Check.that(!changed[0] || what > 1 || w.files().contains("something new"), when + " and undo" + World.story(w));
                w.close();
            }
            Check.that(stays > 0, "change " + what + " is noticed");
        }
    }

    @Test
    public void whatIsLeftOutKeepsTheFolder() throws Exception {
        w.a.can(Can.TRASH).file("/in/f", "f", 1000).file("/in/sub/g", "g", 2000);
        w.b.file("/out/in/f", "old", 3000);
        w.user = q -> q.choices.contains(Choice.MERGE) ? Choice.MERGE : Choice.SKIP;
        Map<String, String> before = w.tree();
        Job job = done(w.ops.move(a, list("/in"), b, "/out"));
        Check.same(Collections.singletonList(Problem.Why.LEFT_OUT), whys(job), World.story(job));
        is("a/in/f=f, a/in/sub/g=g, b/out/in/f=old, b/out/in/sub/g=g");
        Check.that(w.a.trashed.isEmpty() && w.a.deleted.isEmpty() && !job.canRetry(), "nothing went wrong");
        undo(job, before);
        w.close();
    }

    @Test
    public void twoDisksWithATrashOfTheirOwn() throws Exception {
        for (int way = 0; way < 8; way++) {
            boolean far = (way & 1) > 0, tells = (way & 2) > 0, there = (way & 4) > 0;
            World w = new World();
            w.a.disks.add("/mnt");
            w.a.tellsDisks = tells;
            w.a.can(Can.TRASH);
            if (far) w.a.can(Can.FAR);
            w.a.file("/in/f", BIG, 1000).file("/in/sub/g", "g", 2000).file("/in/sub/h", "h", 3000).folder("/mnt/to");
            if (there) w.a.file("/mnt/to/in/sub/old", "old", 4000);
            String when = "far " + far + ", tells " + tells + ", there " + there;
            Map<String, String> before = w.tree();
            Job job = w.ops.move(w.a.id(), list("/in"), w.a.id(), "/mnt/to");
            both(w, job);
            if (job.failed() > 0) {
                Check.that(!tells && !far, when + World.story(w));
                Check.that(w.a.trashed.isEmpty() && w.a.has("/in/f") && w.a.has("/in/sub/g"), when + World.story(w));
                job = w.ops.retry(job);
                both(w, job);
            }
            Check.same(0, job.failed(), when + World.story(w));
            Check.that(w.a.has("/mnt/to/in/sub/g") && !w.a.has("/in") && w.parts().isEmpty(), when + w.files());
            Check.same(Collections.singletonList("/in"), w.a.trashed, when + World.story(w));
            Check.same(0L, w.a.deleted.stream().filter(p -> p.startsWith("/in")).count(), when + World.story(w));
            both(w, w.ops.undo(job));
            Check.same(before, w.tree(), when + World.story(w));
            w.close();
        }
    }

    // A place that locks itself

    @Test
    public void aVaultStaysOpenOnlyWhileFilesMove() throws Exception {
        w.a.file("/in/f", BIG, 1000).file("/in/g", "g", 1000);
        w.b.file("/out/g", "old", 1000).can(Can.PRIVATE);
        Set<Integer> working = Collections.synchronizedSet(new HashSet<>());
        for (int p = 1; p < 200; p++) {
            w.script.at(p, () -> {
                if (w.b.opened.get() > 0) working.add(w.b.busy.get());
            });
        }
        w.user = q -> {
            Check.same(0, w.b.busy.get(), "a question doesn't keep it open");
            return Cases.replace(q) == Choice.STOP ? Choice.GO_ON : Cases.replace(q);
        };
        Job job = w.ops.move(a, list("/in/f", "/in/g"), b, "/out");
        w.finish(job);
        Check.same(Job.State.DONE, job.state(), World.story(job));
        Check.same(Collections.singleton(1), working);
        Check.same(0, w.b.busy.get());

        w.b.file("/back", BIG, 1000);
        w.script.at(w.script.points() + 9, () -> w.ops.jobs().get(0).pause());
        Job back = w.ops.copy(b, list("/back"), a, "/");
        w.until(() -> back.state() == Job.State.PAUSED);
        Check.same(0, w.b.busy.get(), "a pause doesn't either");
        back.resume();
        w.rest();
        Check.same(Job.State.DONE, back.state());

        w.script.at(w.script.points() + 9, () -> w.a.offline = true);
        Job lost = w.ops.copy(b, list("/back"), a, "/in");
        w.until(() -> lost.state() == Job.State.OFFLINE);
        w.until(() -> w.b.busy.get() == 0);
        Thread.sleep(20);
        Check.same(0, w.b.busy.get(), "and neither does a server that is away");
        w.a.offline = false;
        w.ops.poke();
        w.rest();
        Check.same(Job.State.DONE, lost.state());
        Check.same(0, w.b.busy.get());
        w.close();
    }

    // Copies of the same content

    private static Way like(MemorySource s, String path) {
        return Way.of(s.id(), path).like(new FileItem(path, false, false, s.data(path).length, s.time(path)));
    }

    @Test
    public void theLastCopyStays() throws Exception {
        w.a.file("/1", "same", 1000).file("/2", "same", 2000).file("/3", "same", 3000);
        Ops.Same all = new Ops.Same(Collections.singletonList(like(w.a, "/1")), Arrays.asList(like(w.a, "/2"), like(w.a, "/3")));
        // The user has deleted the one to keep in the meantime.
        w.a.remove("/1");
        Job job = w.finish(w.ops.dropCopies(Collections.singletonList(all)));
        Check.same(Arrays.asList(Problem.Why.LAST_COPY, Problem.Why.LAST_COPY), whys(job));
        is("a/2=same, a/3=same");

        // Two screens that each want to keep what the other one deletes.
        Ops.Same one = new Ops.Same(Collections.singletonList(like(w.a, "/2")), Collections.singletonList(like(w.a, "/3")));
        Ops.Same other = new Ops.Same(Collections.singletonList(like(w.a, "/3")), Collections.singletonList(like(w.a, "/2")));
        Job x = w.ops.dropCopies(Collections.singletonList(one)), y = w.ops.dropCopies(Collections.singletonList(other));
        w.rest();
        Check.same(1, x.failed() + y.failed(), World.story(w));
        Check.same(1, w.files().split(", ").length, w.files());
        w.close();
    }

    @Test
    public void theSameFileUnderTwoNamesIsNoCopy() throws Exception {
        for (int way = 0; way < 3; way++) {
            World w = new World();
            MemorySource twin = new MemorySource(w.a.id() + "twin", w.a);
            Sources.put(twin);
            w.a.file("/in/f", "only one", 1000);
            if (way == 1) for (MemorySource s : Arrays.asList(w.a, twin)) s.cannot(Can.MOVE);
            if (way == 2) for (MemorySource s : Arrays.asList(w.a, twin)) s.can(Can.TRASH);
            w.user = q -> Choice.GO_ON;
            Ops.Same same = new Ops.Same(Collections.singletonList(like(twin, "/in/f")), Collections.singletonList(like(w.a, "/in/f")));
            Job job = w.finish(w.ops.dropCopies(Collections.singletonList(same)));
            Check.same(Collections.singletonList(Problem.Why.LAST_COPY), whys(job), "way " + way);
            Check.same("a/in/f=only one", w.files(), "way " + way);
            Sources.drop(twin.id());
            w.close();
        }
    }

    @Test
    public void aCopyThatHasChangedStays() throws Exception {
        w.a.file("/1", "same", 1000).file("/2", "same", 2000);
        Ops.Same same = new Ops.Same(Collections.singletonList(like(w.a, "/1")), Collections.singletonList(like(w.a, "/2")));
        w.a.file("/2", "diff", 5_000_000);
        Job job = w.finish(w.ops.dropCopies(Collections.singletonList(same)));
        Check.same(Collections.singletonList(Problem.Why.CHANGED), whys(job));
        is("a/1=same, a/2=diff");
        w.close();
    }
}
