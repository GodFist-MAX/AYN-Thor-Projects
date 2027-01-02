package dev.thorfiles.ops;

import dev.thorfiles.Check;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.Sources;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Two places, the app's own folder, the engine, and somebody who answers its questions. */
final class World {
    private static final AtomicInteger IDS = new AtomicInteger();
    private static final List<Throwable> UNCAUGHT = Collections.synchronizedList(new ArrayList<>());

    static {
        Thread.setDefaultUncaughtExceptionHandler((t, x) -> {
            if (!(x instanceof Script.Crash)) UNCAUGHT.add(x);
        });
    }

    final Script script = new Script();
    final MemorySource a, b;
    final List<Question> asked = Collections.synchronizedList(new ArrayList<>());
    Function<Question, Choice> user = Cases::replace;
    /** Whether an answer holds for all the others. */
    boolean all;
    /** With one thread, everything happens in the same order each time. */
    private final int threads;
    private long compared = 64 << 20;
    private final List<File> own = new ArrayList<>();
    File home = own();
    private File saved;
    Ops ops;

    World() {
        this(1);
    }

    World(int threads) {
        this(threads, IDS.incrementAndGet());
    }

    private World(int threads, int n) {
        this(threads, "a" + n + "-", "b" + n + "-");
    }

    /** With two places that have these ids. */
    World(int threads, String one, String two) {
        this.threads = threads;
        a = new MemorySource(one, script);
        b = new MemorySource(two, script);
        Sources.put(a);
        Sources.put(b);
        begin();
    }

    void close() {
        Sources.drop(a.id());
        Sources.drop(b.id());
        for (File f : own) Lab.drop(f);
        if (!UNCAUGHT.isEmpty()) throw new AssertionError("a thread died", UNCAUGHT.remove(0));
    }

    private File own() {
        File f = Lab.own();
        own.add(f);
        return f;
    }

    private void begin() {
        ops = new Ops(home);
        ops.started = System.currentTimeMillis();
        ops.options.firstWait = 1;
        ops.options.watch = 1;
        ops.options.compared = compared;
        ops.options.threads = threads;
        ops.listen(new Ops.Listener() {
            @Override
            public void job(Job job) {
                Question q = job.question();
                if (q == null || asked.contains(q)) return;
                asked.add(q);
                job.answer(q, user.apply(q), all);
            }
        });
        ops.start();
    }

    /** Up to which size an undo compares a copy before it deletes it, also after the next start. */
    void compared(long size) {
        ops.options.compared = compared = size;
    }

    /** The app ends at this point. */
    void crashAt(int point) {
        script.crash(point, this::save);
    }

    /** The app ends now. */
    void kill() {
        script.end(this::save);
    }

    private void save() {
        saved = own();
        copy(home, saved);
    }

    static void copy(File from, File to) {
        File[] all = from.listFiles();
        if (all == null) return;
        for (File f : all) {
            File t = new File(to, f.getName());
            try {
                if (f.isDirectory()) {
                    if (!t.mkdir()) throw new IOException("can't make " + t);
                    copy(f, t);
                } else {
                    Files.copy(f.toPath(), t.toPath());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Starts the app again with what was on disk when it ended, and lets it clean up. */
    void restart() throws InterruptedException {
        reopen();
        rest();
    }

    void reopen() throws InterruptedException {
        Thread.sleep(2); // Files from before are older than the start.
        if (script.dead()) home = saved;
        script.revive();
        begin();
    }

    /** Waits until no thread works any more, or the app has ended. */
    void rest() throws InterruptedException {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!script.dead()) {
            synchronized (ops) {
                if (ops.loaded && ops.jobs().stream().noneMatch(j -> j.alive)) return;
                ops.wait(1);
            }
            if (System.nanoTime() > end) throw new AssertionError("still at work: " + ops.jobs());
        }
    }

    void until(BooleanSupplier what) throws InterruptedException {
        long end = System.nanoTime() + 20_000_000_000L;
        while (!what.getAsBoolean()) {
            Thread.sleep(0, 200_000);
            if (System.nanoTime() > end) throw new AssertionError("waited in vain: " + ops.jobs());
        }
    }

    /** Room for so many bytes more in both places. */
    void room(long more) {
        for (MemorySource s : Arrays.asList(a, b)) s.room = s.room - s.free() + more;
    }

    Job finish(Job job) throws InterruptedException {
        rest();
        return job;
    }

    private static String text(byte[] data) {
        return data.length < 40 ? new String(data) : data.length + " bytes " + Arrays.hashCode(data);
    }

    /** What a job says about itself, and its log, for when something is wrong. */
    static String story(Job job) {
        StringBuilder b = new StringBuilder("\n" + job);
        for (Problem p : job.problems()) b.append("\n  ").append(p.why).append(' ').append(p.path).append(" -> ").append(p.to).append(": ").append(p.detail);
        try {
            job.log.read(r -> b.append("\n    ").append(r));
        } catch (IOException e) {
            b.append("\n    ").append(e);
        }
        return b.append('\n').toString();
    }

    static String story(World w) {
        return w.ops.jobs().stream().map(World::story).collect(Collectors.joining());
    }

    private static boolean trash(String path) {
        return path.startsWith("/.thorfiles") || path.contains("/.thorfiles/");
    }

    /** Everything that the user sees: paths with content and time. Folders without their time. What is new has the time "now". */
    Map<String, String> tree() {
        Map<String, String> all = new TreeMap<>();
        for (MemorySource s : Arrays.asList(a, b)) {
            String name = s == a ? "a" : "b";
            s.each((path, data, time) -> {
                if (!trash(path)) all.put(name + path, data == null ? "folder" : text(data) + " @" + (time > 1L << 40 ? "now" : time));
            });
        }
        return all;
    }

    /** "a" and "b": where a job found damage, so that the folders and the trash there stay as they are. */
    Set<String> damaged() throws IOException {
        Set<String> all = new HashSet<>();
        for (Job j : ops.jobs()) {
            History h = History.of(j);
            if (h.damaged(j.order.sources.indexOf(a.id()))) all.add("a");
            if (h.damaged(j.order.sources.indexOf(b.id()))) all.add("b");
        }
        return all;
    }

    /** The same in short, for small trees: files with their content, and empty folders. */
    String files() {
        List<String> all = new ArrayList<>();
        Map<String, String> tree = tree();
        for (Map.Entry<String, String> e : tree.entrySet()) {
            String path = e.getKey(), what = e.getValue();
            if (!what.equals("folder")) all.add(path + "=" + what.substring(0, what.lastIndexOf(" @")));
            else if (tree.keySet().stream().noneMatch(p -> p.startsWith(path + "/"))) all.add(path + "/");
        }
        return String.join(", ", all);
    }

    /** What is in the trash, without where. */
    List<String> bin() {
        List<String> all = new ArrayList<>();
        for (MemorySource s : Arrays.asList(a, b)) {
            s.each((path, data, time) -> {
                if (trash(path) && data != null && !path.endsWith(".from")) all.add(text(data));
            });
        }
        Collections.sort(all);
        return all;
    }

    TreeSet<String> contents() {
        TreeSet<String> all = new TreeSet<>(bin());
        for (MemorySource s : Arrays.asList(a, b)) {
            s.each((path, data, time) -> {
                if (!trash(path) && data != null) all.add(text(data));
            });
        }
        return all;
    }

    /** What only the place's own app can bring back from its trash, as far as the jobs have said so. */
    TreeSet<String> lost() {
        TreeSet<String> all = new TreeSet<>();
        for (Job j : ops.jobs()) {
            for (Problem p : j.problems()) {
                if (p.why == Problem.Why.OWN_TRASH && p.path != null) all.add((p.source.equals(a.id()) ? "a" : "b") + p.path);
            }
        }
        return all;
    }

    /** Whether the original of a copy is in the trash of its place, but the answer got lost, so that nobody knows its name there. */
    boolean nameless() throws IOException {
        boolean[] any = {false};
        for (Job j : ops.jobs()) {
            j.log.read(r -> {
                boolean away = r.type == Record.Type.GONE || r.type == Record.Type.TRASHED && r.code == Record.GIVEN;
                any[0] |= away && r.text == null && Ground.keeps(j.order.sources.get(r.a).equals(a.id()) ? a : b);
            });
        }
        return any[0];
    }

    /** Files that nobody finished. */
    List<String> parts() {
        List<String> all = new ArrayList<>();
        for (MemorySource s : Arrays.asList(a, b)) s.each((path, data, time) -> {
            if (FileSink.isPart(FilePath.name(path))) all.add(s.id() + path);
        });
        return all;
    }

    /** Everything in the trash, also its own folders and notes. */
    List<String> trash() {
        List<String> all = new ArrayList<>();
        for (MemorySource s : Arrays.asList(a, b)) s.each((path, data, time) -> {
            if (path.contains("/.thorfiles/trash/")) all.add(s.id() + path);
        });
        return all;
    }
}
