package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Real files, the real source of the device and no waits in between. Several files want one name. Each has a content of its
 * own, and all of them have to be somewhere afterwards, in the trash or out of it. -Dtest.names=300 says how many names,
 * -Dtest.runs=20 how often.
 */
public final class ReviewRealNamesTest {
    private final int names = Lab.number("test.names", 100), runs = Lab.number("test.runs", 3);
    private final File one = Check.folder(), two = Check.folder();
    private final DeviceSource a = new DeviceSource("from", "From", one, null), b = new DeviceSource("to", "To", two, null);
    private int clock;

    public ReviewRealNamesTest() throws IOException {
        for (String id : new String[] {"from", "to", "to-as-root"}) Sources.drop(id);
        Sources.put(a);
        Sources.put(b);
    }

    private interface Play {
        void with(Ops ops) throws Exception;
    }

    private void file(File root, String path, String content) throws IOException {
        Path p = new File(root, path).toPath();
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(p, FileTime.fromMillis(1_600_000_000_000L + 10_000L * clock++));
    }

    private static void contents(File root, TreeSet<String> all) throws IOException {
        try (Stream<Path> s = Files.walk(root.toPath())) {
            s.filter(Files::isRegularFile).filter(p -> !p.toString().endsWith(".from")).forEach(p -> {
                try {
                    all.add(new String(Files.readAllBytes(p), StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }

    private TreeSet<String> contents() throws IOException {
        TreeSet<String> all = new TreeSet<>();
        contents(one, all);
        contents(two, all);
        return all;
    }

    private static void empty(File root) throws IOException {
        List<Path> all = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root.toPath())) {
            s.forEach(all::add);
        }
        for (int i = all.size() - 1; i > 0; i--) Files.delete(all.get(i));
    }

    private void lost(Choice answer, Play before, Play jobs) throws Exception {
        StringBuilder lost = new StringBuilder();
        int bad = 0;
        for (int run = 0; run < runs; run++) {
            empty(one);
            empty(two);
            Files.createDirectories(new File(two, "out").toPath());
            File home = Lab.own();
            Ops ops = new Ops(home);
            ops.listen(new Ops.Listener() {
                @Override
                public void job(Job job) {
                    Question q = job.question();
                    if (q != null) job.answer(q, answer, true);
                }
            });
            ops.start();
            before.with(ops);
            TreeSet<String> all = contents();
            jobs.with(ops);
            long end = System.nanoTime() + 120_000_000_000L;
            while (ops.jobs().stream().anyMatch(j -> j.alive || !j.state().ended())) {
                Thread.sleep(5);
                Check.that(System.nanoTime() < end, "still at work: " + ops.jobs());
            }
            int problems = ops.jobs().stream().mapToInt(Job::failed).sum();
            all.removeAll(contents());
            if (!all.isEmpty()) bad++;
            lost.append("\n  run ").append(run).append(": ").append(all.size()).append(" lost, ").append(problems).append(" failed")
                    .append(all.isEmpty() ? "" : ", such as \"" + all.first() + "\"");
            Lab.drop(home);
        }
        Check.that(bad == 0, bad + " of " + runs + " runs lost something:" + lost);
    }

    private List<String> twins(boolean old) throws IOException {
        List<String> all = new ArrayList<>();
        for (int i = 0; i < names; i++) {
            file(one, "one/save" + i + ".dat", "one " + i);
            file(one, "two/save" + i + ".dat", "the second one " + i);
            if (old) file(two, "out/save" + i + ".dat", "what was there before " + i);
            all.add("/one/save" + i + ".dat");
            all.add("/two/save" + i + ".dat");
        }
        return all;
    }

    @Test(seconds = 600)
    public void sameNamesMoved() throws Exception {
        List<List<String>> in = new ArrayList<>();
        lost(Choice.KEEP_BOTH, ops -> in.add(twins(false)), ops -> ops.move("from", in.get(in.size() - 1), "to", "/out"));
    }

    @Test(seconds = 600)
    public void sameNamesMovedAndReplaced() throws Exception {
        List<List<String>> in = new ArrayList<>();
        lost(Choice.REPLACE, ops -> in.add(twins(true)), ops -> ops.move("from", in.get(in.size() - 1), "to", "/out"));
    }

    @Test(seconds = 600)
    public void sameNamesCopiedAndReplaced() throws Exception {
        List<List<String>> in = new ArrayList<>();
        lost(Choice.REPLACE, ops -> in.add(twins(true)), ops -> ops.copy("from", in.get(in.size() - 1), "to", "/out"));
    }

    /** The user moves files that get a number, and a rule brings files that have exactly these names. */
    private void withRule(boolean sameDisk) throws Exception {
        lost(Choice.KEEP_BOTH, ops -> {
            for (int i = 0; i < names; i++) {
                file(sameDisk ? two : one, "in/save" + i + ".dat", "from the user " + i);
                file(one, "rule/save" + i + " (1).dat", "from the rule, a bit longer " + i);
                file(two, "out/save" + i + ".dat", "what was there before " + i);
            }
        }, ops -> {
            List<String> user = new ArrayList<>();
            List<Way> rule = new ArrayList<>();
            for (int i = 0; i < names; i++) {
                user.add("/in/save" + i + ".dat");
                rule.add(Way.of("from", "/rule/save" + i + " (1).dat").to("to", "/out/save" + i + " (1).dat"));
            }
            Thread t = new Thread(() -> {
                try {
                    ops.quietly(rule, true, Choice.KEEP_BOTH, (x, y) -> { }, Stop.NEVER);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            t.start();
            ops.move(sameDisk ? "to" : "from", user, "to", "/out");
            t.join();
        });
    }

    @Test(seconds = 600)
    public void aRuleAndTheUserOnTwoDisks() throws Exception {
        withRule(false);
    }

    @Test(seconds = 600)
    public void aRuleAndTheUserOnOneDisk() throws Exception {
        withRule(true);
    }

    /** One folder under two names, such as the card as the app sees it and as root sees it. */
    @Test(seconds = 600)
    public void oneFolderUnderTwoNames() throws Exception {
        Sources.put(new DeviceSource("to-as-root", "To", two, null));
        lost(Choice.KEEP_BOTH, ops -> twins(false), ops -> {
            List<String> first = new ArrayList<>(), second = new ArrayList<>();
            for (int i = 0; i < names; i++) {
                first.add("/one/save" + i + ".dat");
                second.add("/two/save" + i + ".dat");
            }
            ops.move("from", first, "to", "/out");
            ops.move("from", second, "to-as-root", "/out").startNow();
        });
    }
}
