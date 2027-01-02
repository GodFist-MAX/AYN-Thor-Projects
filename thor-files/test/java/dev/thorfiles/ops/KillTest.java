package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.Sources;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Real files and a real process that is killed in the middle of its work, as Android does when it needs the memory. */
public final class KillTest {
    private static final int FILES = 90;

    private final File home = Check.folder(), src = Check.folder(), dst = Check.folder();
    private final Random random = new Random(3);
    private int kills, asked;

    /** The process that gets killed. It says when it begins and when it is done. */
    public static void main(String[] args) throws Exception {
        Ops ops = open(args);
        Job job = args.length > 4 ? ops.jobs().get(0) : null;
        boolean lost = job != null && job.kind != Job.Kind.valueOf(args[3]);
        if (lost) {
            // Killed before it had written down what it was asked for. Then nothing has happened yet, and the user asks again.
            Map<String, Path> moved = tree(new File(args[3].equals("UNDO") ? args[1] : args[2]));
            if (!moved.isEmpty()) throw new AssertionError("nobody knows who did this: " + moved.keySet());
        }
        if (job == null || lost) job = ask(ops, args[3]);
        else ops.goOn(job);
        System.out.println(lost ? "asked again" : "go");
        while (job.state().active()) {
            if (job.question() != null) job.answer(job.question(), Choice.MERGE, true);
            Thread.sleep(1);
        }
        rest(ops);
        System.out.println(job.state() + " " + job.problems().stream().map(p -> p.why + " " + p.path + " " + p.detail).collect(Collectors.toList()));
        System.exit(0);
    }

    private static Job ask(Ops ops, String what) {
        switch (what) {
            case "MOVE": return ops.move("src", Collections.singletonList("/in"), "dst", "/out");
            case "COPY": return ops.copy("src", Collections.singletonList("/in"), "dst", "/out");
            case "UNDO": return ops.undo(ops.undoable());
            default: throw new IllegalArgumentException(what);
        }
    }

    private static Ops open(String[] args) throws InterruptedException {
        Sources.put(new DeviceSource("src", "From", new File(args[1]), null));
        Sources.put(new DeviceSource("dst", "To", new File(args[2]), null));
        Ops ops = new Ops(new File(args[0]));
        ops.start();
        rest(ops);
        return ops;
    }

    private static void rest(Ops ops) throws InterruptedException {
        while (true) {
            synchronized (ops) {
                if (ops.loaded && ops.jobs().stream().noneMatch(j -> j.alive)) return;
            }
            Thread.sleep(1);
        }
    }

    private Process start(String what, boolean again) throws IOException {
        List<String> command = new ArrayList<>();
        if (Lab.ANDROID) Collections.addAll(command, "app_process", "/");
        else Collections.addAll(command, new File(System.getProperty("java.home"), "bin/java").getPath(), "-Xshare:auto", "-cp", System.getProperty("java.class.path"));
        Collections.addAll(command, KillTest.class.getName(), home.getPath(), src.getPath(), dst.getPath(), what);
        if (again) command.add("again");
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    /** Runs the work, and kills it over and over until it gets through. Returns how long the last process worked. */
    private long through(String what, long expected, Map<String, byte[]> files) throws Exception {
        for (int tries = 0; ; tries++) {
            Process p = start(what, tries > 0);
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = in.readLine();
                if (tries > 0 && "asked again".equals(line)) asked++;
                else Check.same("go", line, what + ", try " + tries);
                long began = System.nanoTime();
                // The first kill comes at once, and later tries get longer, so that it ends at some point.
                long wait = tries == 0 ? 0 : random.nextInt((int) Math.min(expected, 4000) + 1) * (tries + 2) / 6;
                if (expected > 0 && tries < 12 && !p.waitFor(wait, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    p.waitFor();
                    kills++;
                    whole(files, what + ", killed at try " + tries);
                    continue;
                }
                Check.same("DONE []", in.readLine(), what + ", try " + tries);
                p.waitFor();
                return (System.nanoTime() - began) / 1_000_000;
            }
        }
    }

    private static Map<String, Path> tree(File root) throws IOException {
        Map<String, Path> all = new TreeMap<>();
        try (Stream<Path> s = Files.walk(root.toPath())) {
            s.filter(Files::isRegularFile).forEach(f -> all.put(root.toPath().relativize(f).toString(), f));
        }
        return all;
    }

    /** Android's shared storage now and then fails to close a file that was only read. Its bytes are right all the same. */
    private static byte[] read(Path p) throws IOException {
        InputStream in = Files.newInputStream(p);
        try {
            return in.readAllBytes();
        } finally {
            try {
                in.close();
            } catch (IOException e) {
                // See above.
            }
        }
    }

    /** At any moment: each file is there, and what has its name is complete. */
    private void whole(Map<String, byte[]> files, String when) throws IOException {
        Map<String, Path> a = tree(src), b = tree(dst);
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            Path one = a.get(f.getKey()), two = b.get("out/" + f.getKey());
            Check.that(one != null || two != null, when + ": " + f.getKey() + " is lost");
            for (Path p : new Path[] {one, two}) {
                if (p == null) continue;
                byte[] now = read(p);
                // When a file gets its name, an empty one keeps the place for a moment. The other one is whole then.
                if (now.length == 0 && one != null && two != null) continue;
                Check.that(Arrays.equals(f.getValue(), now), when + ": " + p + " is broken");
            }
        }
    }

    /** Exactly these files are there, and no others. */
    private static void same(Map<String, byte[]> files, Map<String, Path> now, String in, String when) throws IOException {
        Map<String, Path> more = new TreeMap<>(now);
        StringBuilder story = new StringBuilder();
        for (String f : files.keySet()) if (more.remove(in + f) == null) story.append("\n  missing: ").append(f);
        for (Path p : more.values()) story.append("\n  not expected: ").append(p).append(", ").append(Files.size(p)).append(" bytes");
        Check.that(story.length() == 0, when + story);
    }

    @Test(seconds = 300)
    public void killedOverAndOver() throws Exception {
        Map<String, byte[]> files = new TreeMap<>();
        for (int i = 0; i < FILES; i++) {
            int size = i % 9 == 0 ? 3_000_000 : i % 2 == 0 ? random.nextInt(4000) + 1 : 200_000 + i;
            files.put("in/" + i % 4 + "/" + i, SourceContract.bytes(size, i));
        }
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            Path p = src.toPath().resolve(f.getKey());
            Files.createDirectories(p.getParent());
            Files.write(p, f.getValue());
        }
        Files.createDirectory(dst.toPath().resolve("out"));
        long copy = through("COPY", 0, files);
        long back = through("UNDO", 0, files);
        same(files, tree(src), "", "copied");
        Check.same(Collections.emptyMap(), tree(dst));
        for (int round = 0; round < 3; round++) {
            through("MOVE", copy * 2, files);
            Check.same(Collections.emptyMap(), tree(src), "round " + round);
            same(files, tree(dst), "out/", "round " + round);
            whole(files, "moved");
            through("UNDO", copy * 2, files);
            Map<String, Path> after = tree(dst);
            Check.that(after.keySet().stream().noneMatch(p -> FileSink.isPart(new File(p).getName())), "unfinished files: " + after.keySet());
            same(files, tree(src), "", "round " + round);
            Check.same(Collections.emptyMap(), after, "round " + round);
            whole(files, "moved back");
        }
        System.out.println("killed " + kills + " times, " + asked + " of them before anything was written down; a copy takes " + copy + " ms, taking it back " + back + " ms");
        Check.that(kills - asked > 5, "only " + (kills - asked) + " kills came in the middle of the work");
    }
}
