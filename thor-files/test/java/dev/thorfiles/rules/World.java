package dev.thorfiles.rules;

import dev.thorfiles.Check;
import dev.thorfiles.app.Jobs;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceContract;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/** A device with files, the app's own folder, and a simple queue, for the tests of the rules. */
final class World implements AutoCloseable, Jobs {
    /** The app ends here and now. */
    static final class Dead extends Error {
        private static final long serialVersionUID = 1;
    }

    /** Hears about each call to a source, and can throw. */
    interface Ear {
        void call(String method, Object[] args) throws IOException;
    }

    static final long MINUTE = 60_000;
    private static int count;

    final String id = "test" + ++count;
    final File root = Check.folder();
    File app = Check.folder();
    long now = 1_800_000_000_000L;
    Store store;
    Runner runner;
    Ear ear = (method, args) -> { };
    /** Hears about a call once it has done its work. If this throws, only the answer is lost. */
    Ear after = (method, args) -> { };
    /** Changes what the source says about a file. */
    UnaryOperator<FileItem> says = i -> i;
    /** What it takes for the volume of a path, or null for the source's own answer. */
    UnaryOperator<String> volume;
    boolean sees = true;

    World() {
        DeviceSource d = new DeviceSource(id, "Test device", root, null);
        Sources.put((FileSource) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] {FileSource.class}, (proxy, m, args) -> call(d, m, args)));
        begin();
    }

    @SuppressWarnings("unchecked") // A list hands its items to what its interface names.
    private Object call(DeviceSource d, Method m, Object[] args) throws Throwable {
        if (m.getDeclaringClass() == Object.class) return m.getName().equals("equals") ? (Object) (args[0] == this) : m.getName().equals("hashCode") ? (Object) 1 : id;
        ear.call(m.getName(), args);
        if (m.getName().equals("volume") && volume != null) return volume.apply((String) args[0]);
        if (m.getName().equals("list")) {
            Consumer<FileItem> out = (Consumer<FileItem>) args[1];
            args[1] = (Consumer<FileItem>) i -> out.accept(says.apply(i));
        }
        Object answer;
        try {
            answer = m.invoke(d, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
        after.call(m.getName(), args);
        return answer;
    }

    /** Whether this call has to ask the place itself, so that a bad connection can get in the way. */
    static boolean asks(String method) {
        return Arrays.asList("list", "stat", "open", "write", "makeFolder", "move", "delete", "setTime", "space").contains(method);
    }

    /** What the app had written down when it ended. */
    private File left;

    /** To throw: the app ends here and now. What its code still writes on the way out comes too late. */
    Dead end() {
        left = Check.folder();
        try (Stream<Path> all = Files.walk(app.toPath())) {
            for (Path p : (Iterable<Path>) all::iterator) {
                Path to = left.toPath().resolve(app.toPath().relativize(p).toString());
                if (Files.isDirectory(p)) to.toFile().mkdirs();
                else Files.copy(p, to);
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return new Dead();
    }

    /** The app starts. */
    void begin() {
        if (left != null) app = left;
        left = null;
        store = new Store(app, () -> now);
        runner = new Runner(store, () -> this, () -> now, () -> sees);
    }

    @Override
    public void close() {
        Sources.drop(id);
    }

    String spot(String path) {
        return Spot.save(id, path);
    }

    /** A file that hasn't changed for an hour. What is in it is its name, so that nothing gets mixed up. */
    FileItem file(String path) throws IOException {
        return file(path, FilePath.name(path), 60);
    }

    FileItem file(String path, String content, long minutes) throws IOException {
        File f = new File(root, path);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
        Check.that(f.setLastModified(now - minutes * MINUTE), "a time for " + path);
        return source().stat(path, Stop.NEVER);
    }

    FileSource source() throws IOException {
        return Sources.get(id);
    }

    Rule rule(String from, String to) {
        Rule r = new Rule();
        r.from = spot(from);
        r.to = to == null ? "" : spot(to);
        return r;
    }

    /** Stores the rule and switches it on. */
    Rule on(Rule r) throws IOException {
        r.when.kind = Schedule.Kind.EVERY;
        r.on = true;
        store.save(r);
        return r;
    }

    Plan plan(Rule r) throws IOException {
        return runner.plan(r, (looked, fit) -> { }, Stop.NEVER);
    }

    Run run(Rule r) throws IOException {
        now += 10 * MINUTE;
        return runner.run(r.id, Stop.NEVER);
    }

    Run undo(Run run) throws IOException {
        now += 10 * MINUTE;
        return runner.undo(run.id, this.new Quiet(), Stop.NEVER);
    }

    /** "/a.jpg -> /Pictures/a.jpg" */
    static List<String> go(Plan p) {
        List<String> all = new ArrayList<>();
        for (Plan.Line l : p.go) all.add(l.item.path + " -> " + l.target());
        return all;
    }

    static List<String> stay(Plan p) {
        List<String> all = new ArrayList<>();
        for (Plan.Line l : p.stay) all.add(l.item.path + ": " + l.why);
        return all;
    }

    static List<String> closed(Plan p) {
        List<String> all = new ArrayList<>();
        for (Plan.Line l : p.closed) all.add(l.item.path + ": " + l.why);
        return all;
    }

    /** The folders that are there, without what is hidden. */
    List<String> folders() {
        List<String> all = new ArrayList<>();
        folders(root, "", all);
        return all;
    }

    private static void folders(File folder, String path, List<String> all) {
        for (File f : new TreeSet<>(Arrays.asList(folder.listFiles()))) {
            if (f.getName().startsWith(".") || !f.isDirectory()) continue;
            all.add(path + "/" + f.getName());
            folders(f, path + "/" + f.getName(), all);
        }
    }

    /** Everything that is there, without what is hidden. A file that lies under another name is followed by what is in it. */
    List<String> tree() {
        TreeSet<String> all = new TreeSet<>();
        add(root, "", all);
        return new ArrayList<>(all);
    }

    private static void add(File folder, String path, TreeSet<String> all) {
        for (File f : folder.listFiles()) {
            if (f.getName().startsWith(".")) continue;
            String p = path + "/" + f.getName();
            if (f.isDirectory()) {
                add(f, p, all);
                continue;
            }
            try {
                String in = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                all.add(in.equals(f.getName()) ? p : p + "=" + in);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }
    }

    static List<String> list(String... all) {
        return Arrays.asList(all);
    }

    // A queue that keeps to the contract, one file after the other

    /** What it was asked for, as "move /a -> /b". */
    final List<String> asked = new ArrayList<>();
    /** Says why a file can't go, or null. */
    Function<Step, String> refuse = s -> null;
    /** Runs before each file. */
    interface Before {
        void file(Step s) throws StoppedException;
    }

    Before before = s -> { };
    /** Whether a copy gets the time of its original. Not every service can do that. */
    boolean keepsTime = true;
    /** Whether the device has a trash. */
    boolean trash = true;
    private final Map<String, Spot> was = new HashMap<>();

    final class Quiet implements Progress {
        long all = -1, files = -1, done, doneFiles;

        @Override
        public void total(long bytes, long files) {
            all = bytes;
            this.files = files;
        }

        @Override
        public void done(long bytes, long files) {
            Check.that(bytes >= done && files >= doneFiles && bytes <= all && files <= this.files, "progress goes on: " + bytes + " of " + all + ", " + files + " of " + this.files);
            done = bytes;
            doneFiles = files;
        }

        @Override
        public void now(String what) {
        }
    }

    @Override
    public List<Done> quietly(List<Step> steps, boolean move, boolean keepBoth, Progress p, Stop stop) throws StoppedException {
        List<Done> all = new ArrayList<>();
        long bytes = 0;
        for (Step s : steps) {
            stop.check();
            before.file(s);
            asked.add((s.to == null ? "trash " : move ? "move " : "copy ") + s.from.path + (s.to == null ? "" : " -> " + s.to.path));
            p.now(s.item.name);
            try {
                String why = refuse.apply(s);
                all.add(why != null ? new Done(s, null, why) : one(s, move, keepBoth));
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                all.add(new Done(s, null, e.getMessage()));
            }
            p.done(bytes += s.item.size, all.size());
        }
        return all;
    }

    private Done one(Step s, boolean move, boolean keepBoth) throws IOException {
        FileSource from = s.from.source;
        FileItem now = from.stat(s.from.path, Stop.NEVER);
        if (now == null) return new Done(s, null, "It has gone.");
        if (now.size != s.item.size || now.modified != s.item.modified) return new Done(s, null, "It has changed.");
        Spot to = s.to;
        if (to == null) {
            if (!trash) return new Done(s, null, "There is no trash in this place, so it stays.");
            to = new Spot(from, FilePath.join("/.trash", System.nanoTime() + now.name));
        }
        folder(to.source, FilePath.parent(to.path));
        for (int n = 2; to.source.stat(to.path, Stop.NEVER) != null; n++) {
            if (!keepBoth) return new Done(s, null, "The name is taken.");
            to = new Spot(s.to.source, FilePath.join(FilePath.parent(s.to.path), FilePath.numbered(s.to.name(), n)));
        }
        if (move && from == to.source) {
            from.move(now.path, to.path, Stop.NEVER);
        } else {
            byte[] all = SourceContract.read(from, now.path);
            try (FileSink out = to.source.write(to.path, all.length, false, Stop.NEVER)) {
                if (keepsTime) out.setTime(now.modified);
                out.write(all);
                out.commit();
            }
            if (keepsTime && to.source.stat(to.path, Stop.NEVER).modified != now.modified) to.source.setTime(to.path, now.modified, Stop.NEVER);
            if (move) from.delete(now.path, Stop.NEVER);
        }
        if (s.to != null) return new Done(s, to, null);
        Done d = new Done(s, null, null);
        d.trashed = to.path;
        was.put(d.trashed, s.from);
        return d;
    }

    @Override
    public void restore(String trashed, Stop stop) throws IOException {
        asked.add("restore " + was.get(trashed).path);
        Spot old = was.get(trashed);
        if (old.source.stat(trashed, Stop.NEVER) == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "It isn't in the trash any more.");
        old.source.move(trashed, old.path, Stop.NEVER);
    }

    /** What is in the trash, by its text. */
    List<String> trash() throws IOException {
        List<String> all = new ArrayList<>();
        File[] files = new File(root, ".trash").listFiles();
        for (File f : files == null ? new File[0] : files) all.add(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        Collections.sort(all);
        return all;
    }

    private static void folder(FileSource s, String path) throws IOException {
        if (path == null || s.stat(path, Stop.NEVER) != null) return;
        folder(s, FilePath.parent(path));
        s.makeFolder(path, Stop.NEVER);
    }

    @Override
    public void copy(FileSource from, List<String> paths, FileSource to, String folder) {
        throw new AssertionError("rules only use quietly");
    }

    @Override
    public void move(FileSource from, List<String> paths, FileSource to, String folder) {
        throw new AssertionError("rules only use quietly");
    }

    @Override
    public void trash(FileSource from, List<String> paths) {
        throw new AssertionError("rules only use quietly");
    }

    @Override
    public void rename(FileSource source, String path) {
        throw new AssertionError("rules only use quietly");
    }

    @Override
    public void start(String title, Job job) {
        throw new AssertionError("rules only use quietly");
    }

    static SourceException offline() {
        return new SourceException(SourceException.Kind.OFFLINE, "The device can't be reached.");
    }
}
