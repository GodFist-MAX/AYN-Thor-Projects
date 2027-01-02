package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Sources;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The same size and the same date don't say that a file is the same. When an app saves into a second file and gives that
 * one the name of the first, Android's shared storage writes the date of the old file onto the new one, and shows it as soon
 * as Linux has forgotten the file, at the latest after a restart. Saves of games nearly always keep their size.
 */
public final class ReviewDatesTest {
    private static final long TIME = 1_000_000;

    private static List<String> list(String... s) {
        return Arrays.asList(s);
    }

    private static void saves(MemorySource s, String path) {
        if (!s.has(path)) return;
        s.file(path, "state B", TIME);
    }

    /** The user copies a save, plays on with the copy, and takes the copy back. */
    @Test
    public void undoOfACopy() throws Exception {
        World w = new World();
        w.a.file("/in/save.srm", "state A", TIME);
        w.b.folder("/out");
        Job copy = w.ops.copy(w.a.id(), list("/in/save.srm"), w.b.id(), "/out");
        w.finish(copy);
        saves(w.b, "/out/save.srm");
        w.finish(w.ops.undo(copy));
        String now = w.contents().toString(), files = w.files();
        w.close();
        Check.that(now.contains("state B"), "What was played with the copy is gone for good: " + files);
    }

    private static World world(boolean check) {
        World w = new World();
        w.ops.options.checkContent = check;
        w.a.file("/in/save.srm", "state A", TIME);
        w.b.folder("/out");
        return w;
    }

    /**
     * A move is interrupted between the copy and the deletion of the original, and the user plays on with the one, with the
     * other, or with both. What he has played is somewhere afterwards, whether the move goes on or is left as it is.
     */
    private static void broken(boolean check, boolean card, boolean goOn) throws Exception {
        World one = world(check);
        one.finish(one.ops.move(one.a.id(), list("/in/save.srm"), one.b.id(), "/out"));
        int points = one.script.points();
        one.close();
        StringBuilder lost = new StringBuilder();
        for (int who = 1; who <= 3; who++) for (int point = 1; point <= points; point++) {
            World w = world(check);
            Job job = null;
            if (card) {
                w.script.at(point, () -> w.a.offline = true);
                Job j = w.ops.move(w.a.id(), list("/in/save.srm"), w.b.id(), "/out");
                w.until(() -> j.state() == Job.State.OFFLINE || !j.alive);
            } else {
                w.crashAt(point);
                w.ops.move(w.a.id(), list("/in/save.srm"), w.b.id(), "/out");
                w.rest();
                w.restart();
                w.ops.options.checkContent = check;
                if (!w.ops.jobs().isEmpty()) job = w.ops.jobs().get(0);
            }
            boolean a = (who & 1) != 0 && w.a.has("/in/save.srm"), b = (who & 2) != 0 && w.b.has("/out/save.srm") && w.b.data("/out/save.srm").length > 0;
            if (a) w.a.file("/in/save.srm", "state B", TIME);
            if (b) w.b.file("/out/save.srm", "state C", TIME);
            if (card) {
                w.a.offline = false;
                w.ops.poke();
            } else if (job != null && goOn) {
                w.ops.goOn(job);
            } else if (job != null) {
                w.ops.leaveIt(job);
            }
            w.rest();
            String now = w.contents().toString();
            if (a && !now.contains("state B") || b && !now.contains("state C") || !a && !b && !now.contains("state A")) {
                lost.append("\nat point ").append(point).append(" of ").append(points).append(", ").append(a ? "the original " : "")
                        .append(b ? "the copy " : "").append("changed: ").append(w.files()).append(World.story(w));
            }
            w.close();
        }
        Check.that(lost.length() == 0, "What was played is gone for good:" + lost);
    }

    @Test
    public void aMoveGoesOnAfterTheAppHasEnded() throws Exception {
        broken(true, false, true);
    }

    @Test
    public void aMoveGoesOnAfterTheCardWasAway() throws Exception {
        broken(true, true, true);
    }

    @Test
    public void aMoveIsLeftAsItIs() throws Exception {
        broken(true, false, false);
    }

    /** Without the comparison that the settings can turn off. */
    @Test
    public void aMoveGoesOnAfterTheAppHasEndedWithoutChecks() throws Exception {
        broken(false, false, true);
    }

    /** The first one with real files. Only inside Android, and only as far as the shell may make Linux forget its files. */
    @Test
    public void undoOfACopyInAndroid() throws Exception {
        if (!Lab.ANDROID) return;
        File dir = Check.folder(), home = Lab.own();
        File in = new File(dir, "in"), out = new File(dir, "out");
        Check.that(in.mkdir() && out.mkdir(), "two folders");
        Path save = new File(in, "save.srm").toPath(), copied = new File(out, "save.srm").toPath();
        Files.write(save, "state A".getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(save, FileTime.fromMillis(1_600_000_000_000L));
        Sources.drop("one");
        Sources.put(new DeviceSource("one", "One", dir, null));
        Ops ops = new Ops(home);
        ops.start();
        Job copy = ops.copy("one", list("/in/save.srm"), "one", "/out");
        while (copy.alive || !copy.state().ended()) Thread.sleep(5);
        Path next = new File(out, "save.srm.tmp").toPath();
        Files.write(next, "state B".getBytes(StandardCharsets.UTF_8));
        Files.move(next, copied, StandardCopyOption.ATOMIC_MOVE);
        String shown = Files.getLastModifiedTime(copied).toString();
        Process p = new ProcessBuilder("su", "0", "sh", "-c", "sync; echo 2 > /proc/sys/vm/drop_caches").redirectErrorStream(true).start();
        String said = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        Process q = new ProcessBuilder("su", "0", "sh", "-c", "stat -c '%y changed %z' " + copied.toString().replace("/sdcard", "/data/media/0")).redirectErrorStream(true).start();
        System.out.println("  forget: " + code + " " + said + ", on the disk " + new String(q.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim());
        System.out.println("  the new save had the date " + shown + ", now it has " + Files.getLastModifiedTime(copied));
        Job undo = ops.undo(copy);
        while (undo.alive || !undo.state().ended()) Thread.sleep(5);
        List<String> now = new ArrayList<>();
        try (Stream<Path> all = Files.walk(dir.toPath())) {
            for (Path f : all.filter(Files::isRegularFile).collect(Collectors.toList())) {
                now.add(dir.toPath().relativize(f) + "=" + new String(Files.readAllBytes(f), StandardCharsets.UTF_8));
            }
        }
        Collections.sort(now);
        Lab.drop(home);
        Check.that(now.toString().contains("state B"), "What was played with the copy is gone for good: " + now + ", " + undo.state() + " " + undo.problems());
    }
}
