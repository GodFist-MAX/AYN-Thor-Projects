package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.CRC32;

/**
 * What the first build on a Thor has written down stays readable in every later one. test/files/first-build was written by
 * its own code (commit 3fa34f7): the folders of seven tasks, and in places.txt what was in the two places at that moment. It
 * never changes. When one of the forms changes, a sample of the last one comes beside it.
 */
public final class FirstBuildTest {
    private static final File SAMPLE = Check.sample("first-build");
    private static final String[] IDS = {"first-device", "first-card"};

    /** The first build ended in the middle of its last task. This is what the next one finds. */
    private static World world() throws Exception {
        for (String id : IDS) Sources.drop(id); // A test that failed has left its own.
        World w = new World(1, IDS[0], IDS[1]);
        w.rest();
        for (String line : Files.readAllLines(new File(SAMPLE, "places.txt").toPath(), StandardCharsets.UTF_8)) {
            String[] f = line.split("\t", -1);
            MemorySource s = f[0].equals("device") ? w.a : w.b;
            if (f.length == 3) s.folder(f[1]);
            else s.file(f[1], f[3].replace("\\n", "\n"), Long.parseLong(f[2]));
        }
        World.copy(SAMPLE, w.home);
        return w;
    }

    /** What was there before the first of its tasks. */
    private static String before() {
        World w = new World();
        w.a.file("/Download/Saves/zelda.srm", "save of zelda", 1_000_000).file("/Download/Saves/old/mario.srm", "save of mario", 2_000_000)
                .folder("/Download/Saves/empty").file("/Download/box.png", "the new box", 4_000_000)
                .file("/Download/manual.pdf", "the new manual", 6_000_000).file("/Download/Maps/world.png", "a map", 8_000_000)
                .file("/Download/Maps/locked.png", "nobody can read it", 9_000_000)
                .file("/Download/old.txt", "an old text", 10_000_000).file("/Download/notes.txt", "some notes", 12_000_000)
                .file("/Pictures/1.png", "was one", 14_000_000).file("/Pictures/2.png", "was two", 16_000_000)
                .file("/Roms/GBA/a.gba", "game a", 18_000_000).file("/Roms/GBA/b.gba", "game b", 20_000_000)
                .file("/Roms/c.gba", "game c, newer", 22_000_000).file("/Roms/d.gba", "game d", 24_000_000);
        w.b.file("/Games/box.png", "the old box", 1_000_000).file("/Docs/manual.pdf", "the old manual", 2_000_000).file("/Roms/c.gba", "game c, older", 4_000_000);
        String all = w.tree().toString();
        w.close();
        return all;
    }

    private static String list(World w) {
        return w.ops.jobs().stream().map(j -> j.kind + " " + j.state() + (j.canUndo() ? ", undo" : "") + (j.undone() ? ", undone" : "")
                + (j.canRetry() ? ", again" : "") + (j.canGoOn() ? ", go on" : "") + " " + j.failed() + "/" + j.notes() + " " + j.binned + "/" + j.erased
                + j.problems().stream().map(p -> " " + p.why + " " + p.path + " " + p.detail).collect(Collectors.joining())).collect(Collectors.joining("\n"));
    }

    private static final String LIST = String.join("\n",
            "MOVE INTERRUPTED, undo, go on 0/0 0/0",
            "UNDO DONE, undo 0/0 0/1",
            "COPY DONE, undone 0/0 0/0",
            "RENAME DONE, undo 0/0 0/0",
            "TRASH DONE, undo 0/0 1/0",
            "COPY DONE, undo, again 1/0 0/0 DENIED /Download/Maps/locked.png DENIED at /Download/Maps/locked.png",
            "MOVE DONE, undo 0/0 0/0");

    private static void takeBack(World w) throws Exception {
        for (Job j; (j = w.ops.undoable()) != null; ) {
            Job undo = w.finish(w.ops.undo(j));
            Check.same("DONE 0", undo.state() + " " + undo.failed(), World.story(j) + World.story(undo));
        }
        Check.same(before(), w.tree().toString());
        Check.same("[] []", w.bin() + " " + w.parts());
    }

    @Test
    public void goesOnAndTakesEverythingBack() throws Exception {
        World w = world();
        w.restart();
        Check.same(LIST, list(w));
        Check.same("game c, older", new String(w.b.data("/Roms/c.gba")), "it was in the trash, and the new one had no name yet");
        Check.same("[]", w.parts().toString());
        for (Job j : w.ops.jobs()) Check.that(j.state() == Job.State.INTERRUPTED || Math.abs(j.ended() - j.created()) < 1000, "its own time: " + j.ended());
        Job last = w.ops.jobs().get(0);
        w.ops.goOn(last);
        w.rest();
        Check.same(Job.State.DONE, last.state(), World.story(last));
        Check.same("game c, newer, game d", new String(w.b.data("/Roms/c.gba")) + ", " + new String(w.b.data("/Roms/d.gba")));
        takeBack(w);
        w.close();
    }

    @Test
    public void tasksCanBeRepeated() throws Exception {
        World w = world();
        w.restart();
        List<Job> jobs = w.ops.jobs();
        Job redo = w.finish(w.ops.undo(jobs.get(1)));
        Check.same("DONE some notes", redo.state() + " " + new String(w.b.data("/Docs/notes.txt")), World.story(redo));
        Job again = w.finish(w.ops.retry(jobs.get(5)));
        Check.same("DONE nobody can read it", again.state() + " " + new String(w.b.data("/Docs/Maps/locked.png")), World.story(again));
        takeBack(w);
        w.close();
    }

    @Test
    public void itsTrashCanBeBroughtBack() throws Exception {
        World w = world();
        w.restart();
        List<Trash.Item> all = Trash.list(w.a, "/", Stop.NEVER);
        all.addAll(Trash.list(w.b, "/", Stop.NEVER));
        Check.same("/Download/old.txt, /Games/box.png", all.stream().map(i -> i.was).collect(Collectors.joining(", ")));
        for (Trash.Item i : all) Check.that(Math.abs(i.deleted - Trash.maker(i.item.path)) < 1000, "its day: " + i.deleted);
        Job back = w.finish(w.ops.restore(all.subList(0, 1)));
        Check.same("DONE an old text", back.state() + " " + new String(w.a.data("/Download/old.txt")), World.story(back));
        w.close();
    }

    /** Without them, the same comes from the orders and the logs. */
    @Test
    public void summariesCanBeLost() throws Exception {
        for (int damage = 0; damage < 5; damage++) {
            World w = world();
            try (Stream<Path> all = Files.walk(w.home.toPath())) {
                for (Path p : all.filter(p -> p.endsWith("summary")).collect(Collectors.toList())) {
                    byte[] b = Files.readAllBytes(p);
                    if (damage == 0) b = new byte[0];
                    if (damage == 1) b = Arrays.copyOf(b, b.length - 1);
                    if (damage == 2) b[3] = 99; // The number of the format.
                    if (damage == 3) b[4] = 99; // The state.
                    if (damage == 4) b[4] = (byte) Job.State.RUNNING.ordinal();
                    Files.write(p, b);
                }
            }
            w.restart();
            Check.same(LIST, list(w), "damage " + damage);
            Check.that(w.ops.jobs().stream().allMatch(j -> j.state() == Job.State.INTERRUPTED || j.ended() > 0), "they have an end");
            w.ops.leaveIt(w.ops.jobs().get(0));
            w.rest();
            takeBack(w);
            w.close();
        }
    }

    /** A later version may be able to read what this one can't. */
    @Test
    public void nothingUnreadableIsDeleted() throws Exception {
        World w = world();
        File[] tasks = new File(w.home, "jobs").listFiles();
        Arrays.sort(tasks);
        Files.write(new File(tasks[0], "request").toPath(), new byte[] {0, 0, 0, 99});
        Files.write(new File(tasks[1], "log").toPath(), unknown());
        Files.write(new File(tasks[1], "summary").toPath(), new byte[0]);
        Files.delete(new File(tasks[2], "request").toPath());
        File late = new File(tasks[0].getParentFile(), "4000000000000");
        Check.that(tasks[0].renameTo(late), "as if the clock had been wrong");
        w.restart();
        Check.same(4, w.ops.jobs().size());
        Check.that(new File(late, "log").exists() && new File(tasks[1], "request").exists(), "both stay");
        Check.that(!tasks[2].exists(), "nobody knows what this one was");
        Check.same(4000000000001L, w.finish(w.ops.newFolder(w.a.id(), "/New")).id, "its folder isn't taken by another task");
        w.close();
    }

    /** A whole record of a type that doesn't exist. */
    private static byte[] unknown() throws IOException {
        File f = new File(Check.folder(), "log");
        Log log = new Log(f);
        log.add(new Record(Record.Type.STARTED, -1));
        log.close();
        byte[] b = Files.readAllBytes(f.toPath());
        b[8] = 99;
        CRC32 sum = new CRC32();
        sum.update(b, 8, b.length - 8);
        for (int i = 0; i < 4; i++) b[4 + i] = (byte) (sum.getValue() >>> 24 - 8 * i);
        return b;
    }

    /** The first build has written all of these down by their number. New ones come after them. */
    @Test
    public void numbersStay() {
        begins("COPY MOVE RENAME NEW_FOLDER NEW_FILE TRASH DELETE RESTORE UNDO WORK", Job.Kind.values());
        begins("QUEUED COUNTING ASKING WAITING RUNNING PAUSED OFFLINE INTERRUPTED DONE STOPPED FAILED", Job.State.values());
        begins("REPLACE MERGE KEEP_BOTH SKIP NEWER DIFFERENT GO_ON RETRY STOP", Choice.values());
        begins("FILES FOLDERS MIXED", History.Sort.values());
        begins("FOLDER MERGE END COPY CARRY MOVE TRASH DROP DELETE UNCOPY RESTORE MAKE EMPTY UNMAKE TIME BRING GIVE SAME", Entry.Act.values());
        begins("RULE CHOICE STARTED WILL_COPY WILL_MOVE WILL_DELETE PART WILL_TRASH TRASHED WILL_RESTORE RESTORED MADE WROTE MOVED GONE"
                + " UNCOPIED REMOVED VOID PASSED FAILED TOLD CLOSED ENDED CHECKED", Record.Type.values());
        Check.that(Entry.Act.values().length <= 31, "a plan has room for 31");
    }

    private static void begins(String first, Enum<?>[] all) {
        List<String> names = new ArrayList<>();
        for (Enum<?> e : all) names.add(e.name());
        int n = first.split(" ").length;
        Check.same(first, String.join(" ", names.subList(0, Math.min(n, names.size()))));
    }

    /** And these by their name. */
    @Test
    public void reasonsStay() {
        String first = "NOT_FOUND DENIED LOCKED EXISTS NO_SPACE TOO_BIG BAD_NAME OFFLINE SIGN_IN DAMAGED UNSUPPORTED CHANGED CHECK_FAILED INTO_ITSELF LINK"
                + " LAST_COPY ORIGINAL_STAYS HOLDS_TRASH TOO_DEEP NO_TRASH NOT_WHOLE OTHER KEPT_BOTH KEPT_CHANGED ALREADY_GONE NEW_NAME NOT_EMPTY SAME_FILE"
                + " OWN_TRASH LEFT_OUT STILL_IN_TRASH WAS_CHANGING NOT_SAME UNREAD";
        for (String s : first.split(" ")) Check.same(s, Problem.named(s).name());
        Check.same(Problem.Why.OTHER, Problem.named("SOMETHING_ELSE"));
    }
}
