package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Sources;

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
        Check.same(removed, vanished);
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

    private static Pick like(MemorySource s, String path) {
        return Pick.of(s.id(), path).like(new FileItem(path, false, false, s.data(path).length, s.time(path)));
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
