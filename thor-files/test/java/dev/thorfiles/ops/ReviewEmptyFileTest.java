package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * An empty file or folder that somebody else makes at the target in the last moment, such as a ".nomedia" or a file that
 * another app is about to write. It is never ours to delete, unless nobody can know that.
 */
public final class ReviewEmptyFileTest {
    private static final long HIS = 77_000;

    private interface Play {
        void with(World w) throws Exception;
    }

    private static List<String> list(String path) {
        return Collections.singletonList(path);
    }

    /** At each step of the job once, somebody makes something empty at the target, if its name is free then. */
    private static void each(Play before, String target, boolean folder, Play job) throws Exception {
        TreeSet<String> bad = new TreeSet<>();
        int made = 0;
        for (int point = 1; ; point++) {
            World w = new World();
            w.user = q -> Choice.KEEP_BOTH;
            boolean[] his = {false};
            before.with(w);
            w.script.at(point, () -> {
                try {
                    if (w.b.stat(target, Stop.NEVER) != null) return;
                    if (folder) w.b.folder(target);
                    else w.b.file(target, "", HIS);
                    his[0] = true;
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
            job.with(w);
            w.rest();
            boolean over = w.script.points() < point;
            if (his[0]) {
                made++;
                FileItem there = w.b.stat(target, Stop.NEVER);
                if (there == null || there.folder != folder || !folder && there.modified != HIS) bad.add(String.format("%3d: %s%s", point, w.files(), World.story(w)));
            }
            w.close();
            if (over) break;
        }
        Check.that(made > 0, "nobody made anything");
        Check.that(bad.isEmpty(), bad.size() + " of " + made + " times what somebody else had made is gone, first at point " + (bad.isEmpty() ? "" : bad.first()));
    }

    @Test
    public void copied() throws Exception {
        each(w -> {
            w.a.file("/in/x.txt", "some content", 50_000);
            w.b.folder("/out");
        }, "/out/x.txt", false, w -> w.ops.copy(w.a.id(), list("/in/x.txt"), w.b.id(), "/out"));
    }

    @Test
    public void movedToAnotherPlace() throws Exception {
        each(w -> {
            w.a.file("/in/x.txt", "some content", 50_000);
            w.b.folder("/out");
        }, "/out/x.txt", false, w -> w.ops.move(w.a.id(), list("/in/x.txt"), w.b.id(), "/out"));
    }

    @Test
    public void movedInItsPlace() throws Exception {
        each(w -> w.b.file("/in/x.txt", "some content", 50_000).folder("/out"), "/out/x.txt", false,
                w -> w.ops.move(w.b.id(), list("/in/x.txt"), w.b.id(), "/out"));
    }

    @Test
    public void renamed() throws Exception {
        each(w -> w.b.file("/out/a.txt", "some content", 50_000), "/out/x.txt", false,
                w -> w.ops.rename(w.b.id(), Collections.singletonMap("/out/a.txt", "x.txt")));
    }

    @Test
    public void folderMovedInItsPlace() throws Exception {
        each(w -> w.b.file("/in/x/inside.txt", "some content", 50_000).folder("/out"), "/out/x", true,
                w -> w.ops.move(w.b.id(), list("/in/x"), w.b.id(), "/out"));
    }

    /** With real files. Another app makes its file while FileDeck copies one with the same name, and writes into it later. */
    @Test(seconds = 60)
    public void anotherAppWritesIntoItsNewFile() throws Exception {
        File one = Check.folder(), two = Check.folder();
        Sources.drop("from");
        Sources.drop("to");
        Sources.put(new DeviceSource("from", "From", one, null));
        Sources.put(new DeviceSource("to", "To", two, null));
        Files.write(new File(one, "game.zip").toPath(), new byte[100_000_000]);
        File home = Lab.own();
        Ops ops = new Ops(home);
        ops.start();
        Job job = ops.copy("from", list("/game.zip"), "to", "/");
        long end = System.nanoTime() + 30_000_000_000L;
        while (!begun(two)) Check.that(System.nanoTime() < end, "it never began");
        try (FileOutputStream app = new FileOutputStream(new File(two, "game.zip"))) {
            while (job.alive || !job.state().ended()) Thread.sleep(5);
            app.write("what the other app has downloaded".getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder all = new StringBuilder();
        boolean whole = false;
        for (File f : two.listFiles()) {
            all.append("\n  ").append(f.getName()).append(" ").append(f.length());
            whole |= f.length() == 33;
        }
        Lab.drop(home);
        Check.that(whole, "The other app's file is gone. What is there:" + all + World.story(job));
    }

    private static boolean begun(File folder) {
        String[] all = folder.list();
        if (all != null) for (String n : all) if (FileSink.isPart(n)) return true;
        return false;
    }
}
