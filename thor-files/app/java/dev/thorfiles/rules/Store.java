package dev.thorfiles.rules;

import dev.thorfiles.fs.NewFile;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

/** The rules in their order, how they got on, and what they have done. All of it is in one of the app's own folders. */
final class Store {
    final Log log;
    private final File folder;
    private final LongSupplier clock;
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    /** Null until somebody asks. A line that this version can't read stays as it is. */
    private List<String> lines;
    private Map<String, Health> states;

    Store(File folder, LongSupplier clock) {
        this.folder = folder;
        this.clock = clock;
        log = new Log(new File(folder, "log"));
    }

    /** Calls back, on any thread, when a rule, how it got on or the log has changed. */
    void watch(Runnable changed) {
        watchers.add(changed);
    }

    void unwatch(Runnable changed) {
        watchers.remove(changed);
    }

    void changed() {
        for (Runnable w : watchers) w.run();
    }

    private void load() throws IOException {
        if (lines != null) return;
        List<String> all = read("rules.txt");
        Map<String, Health> how = new HashMap<>();
        for (String line : read("states.txt")) {
            List<String> f = Fields.read(line);
            how.put(f.get(0), Health.read(f));
        }
        states = how;
        lines = all;
    }

    private List<String> read(String name) throws IOException {
        File f = new File(folder, name);
        List<String> all = new ArrayList<>();
        if (f.exists()) for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) if (!line.isEmpty()) all.add(line);
        return all;
    }

    private void write(String name, List<String> all) throws IOException {
        NewFile.write(new File(folder, name), (String.join("\n", all) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** All of them, each as a copy. */
    synchronized List<Rule> rules() throws IOException {
        load();
        List<Rule> all = new ArrayList<>();
        for (String line : lines) {
            Rule r = Rule.read(line);
            if (r != null) all.add(r);
        }
        return all;
    }

    /** Null if it isn't there any more. */
    Rule rule(String id) throws IOException {
        for (Rule r : rules()) if (r.id.equals(id)) return r;
        return null;
    }

    private int at(String id) {
        for (int i = 0; i < lines.size(); i++) if (lines.get(i).startsWith("id=" + id + "\t")) return i;
        return -1;
    }

    /** Stores a new one at the end, or a changed one where it was. */
    void save(Rule r) throws IOException {
        synchronized (this) {
            load();
            int i = at(r.id);
            Rule old = i < 0 ? null : Rule.read(lines.get(i));
            List<String> now = new ArrayList<>(lines);
            if (i < 0) now.add(r.write());
            else now.set(i, r.write());
            write("rules.txt", now);
            lines = now;
            // Its time starts when it is switched on, so that nothing happens at once.
            if (r.runs() && (old == null || !old.runs() || !old.when.write().equals(r.when.write()))) {
                Health s = health(r.id);
                s.last = clock.getAsLong();
                s.retry = 0;
                health(r.id, s);
                return;
            }
        }
        changed();
    }

    /** A rule that was removed, with all that belongs to it. */
    static final class Removed {
        private final String id, line;
        private final int at;
        private final Health health;
        private final byte[] seen, copies;

        private Removed(String id, String line, int at, Health health, byte[] seen, byte[] copies) {
            this.id = id;
            this.line = line;
            this.at = at;
            this.health = health;
            this.seen = seen;
            this.copies = copies;
        }
    }

    /** What comes back is for {@link #back}. Null if there is no such rule. */
    Removed remove(String id) throws IOException {
        Removed gone;
        synchronized (this) {
            load();
            List<String> now = new ArrayList<>(lines);
            int i = at(id);
            if (i < 0) return null;
            File seen = seenFile(id), copies = copiesFile(id);
            gone = new Removed(id, now.remove(i), i, states.get(id), bytes(seen), bytes(copies));
            write("rules.txt", now);
            lines = now;
            states.remove(id);
            writeStates();
            seen.delete();
            copies.delete();
        }
        changed();
        return gone;
    }

    private static byte[] bytes(File f) throws IOException {
        return f.exists() ? Files.readAllBytes(f.toPath()) : null;
    }

    /** Puts a removed rule back to where it was. It still knows what it has taken, so it doesn't copy everything again. */
    void back(Removed r) throws IOException {
        synchronized (this) {
            load();
            if (at(r.id) >= 0) return;
            if (r.seen != null) NewFile.write(seenFile(r.id), r.seen);
            if (r.copies != null) NewFile.write(copiesFile(r.id), r.copies);
            List<String> now = new ArrayList<>(lines);
            now.add(Math.min(r.at, now.size()), r.line);
            write("rules.txt", now);
            lines = now;
            if (r.health != null) states.put(r.id, r.health);
            writeStates();
        }
        changed();
    }

    /** To another place in the order. */
    void move(String id, int to) throws IOException {
        synchronized (this) {
            load();
            int i = at(id);
            if (i < 0 || to < 0 || to >= lines.size()) return;
            List<String> now = new ArrayList<>(lines);
            now.add(to, now.remove(i));
            write("rules.txt", now);
            lines = now;
        }
        changed();
    }

    /** As a copy, with a last time that isn't in the future. */
    synchronized Health health(String id) throws IOException {
        load();
        Health s = states.get(id);
        if (s == null) return new Health();
        long ahead = s.last - clock.getAsLong();
        if (ahead > 0) {
            // The clock was ahead at that time. The next time counts from now, once, or it would always stay as far away.
            s.last -= ahead;
            s.ran = Math.min(s.ran, s.last);
            if (s.retry > 0) s.retry -= ahead;
            try {
                writeStates();
            } catch (IOException e) {
                // It holds for as long as the app runs.
            }
        }
        return Health.read(Fields.read(s.write(id)));
    }

    void health(String id, Health s) throws IOException {
        synchronized (this) {
            load();
            if (at(id) < 0) return;
            states.put(id, s);
            writeStates();
        }
        changed();
    }

    private void writeStates() throws IOException {
        List<String> all = new ArrayList<>();
        for (Map.Entry<String, Health> e : states.entrySet()) all.add(e.getValue().write(e.getKey()));
        write("states.txt", all);
    }

    // What a rule has taken

    private File seenFile(String id) {
        return new File(folder, "seen-" + id);
    }

    private File copiesFile(String id) {
        return new File(folder, "copies-" + id);
    }

    Seen seen(Rule r) {
        return new Seen(seenFile(r.id), r);
    }

    Copies copies(Rule r) {
        return new Copies(copiesFile(r.id));
    }

    /** From now on it takes files again that it has taken before. It still knows its copies. */
    void again(String id) throws IOException {
        seenFile(id).delete();
        Health s = health(id);
        s.slow = "";
        health(id, s);
    }
}
