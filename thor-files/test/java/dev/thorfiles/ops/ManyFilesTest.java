package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Sources;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.stream.Stream;

/**
 * A tree with many files, and what it costs. For a hundred thousand: JAVA_TOOL_OPTIONS=-Dtest.many=100000 on a computer, or
 * "adb shell setprop debug.test.many 100000" inside Android.
 */
public final class ManyFilesTest {
    private static final int PER_FOLDER = 250;

    private final File home = Lab.own(), one = Check.folder(), two = Check.folder();
    private long most;

    private static long used() {
        Runtime r = Runtime.getRuntime();
        return r.totalMemory() - r.freeMemory();
    }

    private static long count(File root) throws IOException {
        try (Stream<Path> s = Files.walk(root.toPath())) {
            return s.filter(Files::isRegularFile).count();
        }
    }

    private void done(String what, Job job) throws InterruptedException {
        long began = System.nanoTime();
        while (!job.state().ended() && job.state() != Job.State.INTERRUPTED) {
            Question q = job.question();
            if (q != null) job.answer(q, Choice.GO_ON, true);
            most = Math.max(most, used());
            Thread.sleep(20);
        }
        Check.same(Job.State.DONE, job.state(), what + " " + job.problems().size());
        Check.same(0, job.failed(), what);
        System.out.println("  " + what + ": " + (System.nanoTime() - began) / 1_000_000 + " ms, " + most / (1 << 20) + " MB in use");
        most = 0;
    }

    @Test(seconds = 3600)
    public void manyFiles() throws Exception {
        // Android's shared storage takes ten times as long for each file.
        int files = Lab.number("test.many", Lab.ANDROID ? 1_000 : 10_000);
        byte[] some = new byte[300];
        for (int i = 0; i < files; i++) {
            Path folder = new File(one, "in/" + i / PER_FOLDER % 20 + "/" + i / PER_FOLDER).toPath();
            if (i % PER_FOLDER == 0) Files.createDirectories(folder);
            Files.write(folder.resolve("file number " + i + ".dat"), some);
        }
        DeviceSource a = new DeviceSource("one", "One", one, null), b = new DeviceSource("two", "Two", two, null);
        Sources.put(a);
        Sources.put(b);
        Ops ops = new Ops(home);
        ops.start();
        List<String> in = Collections.singletonList("/in");

        Job copy = ops.copy("one", in, "two", "/");
        done("copy", copy);
        Check.same((long) files, count(two));
        System.out.println("  its log has " + new File(home, "jobs/" + copy.id + "/log").length() / 1024 + " KB");
        done("undo", ops.undo(copy));
        Check.same(0L, count(two));
        Job move = ops.move("one", in, "two", "/");
        done("move", move);
        Check.same(0L, count(one));
        Check.same((long) files, count(two));
        Job trash = ops.trash("two", in);
        done("trash", trash);
        done("undo", ops.undo(trash));
        Ops again = new Ops(home);
        long began = System.nanoTime();
        again.start();
        while (!again.loaded) Thread.sleep(1);
        System.out.println("  start: " + (System.nanoTime() - began) / 1_000_000 + " ms");
        done("undo", again.undo(again.job(move.id)));
        Check.same((long) files, count(one));
        done("delete", again.delete("one", in, true));
        Check.same(0L, count(one));
        Sources.drop("one");
        Sources.drop("two");
        Lab.drop(home);
    }
}
