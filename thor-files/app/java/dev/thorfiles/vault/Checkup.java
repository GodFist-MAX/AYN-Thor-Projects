package dev.thorfiles.vault;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds what a crash, a bad card or somebody else did to a vault, and puts back what can be put back. It deletes
 * nothing that could still be read.
 */
final class Checkup {
    interface Progress {
        void at(String path, long bytes, long ofBytes);
    }

    static final class Result {
        int files, folders;
        long bytes;
        /** What was put right, one sentence each. */
        final List<String> repaired = new ArrayList<>();
        /** Files whose contents were damaged or changed. */
        final List<String> damaged = new ArrayList<>();
        /** Folders whose contents are gone from the storage. */
        final List<String> gone = new ArrayList<>();
        /** Items that nobody can read any more, not even their names. By their place on the storage. */
        final List<String> unreadable = new ArrayList<>();
        /** Why something couldn't be put right, or null. */
        String stuck;

        boolean whole() {
            return damaged.isEmpty() && gone.isEmpty() && unreadable.isEmpty() && stuck == null;
        }
    }

    private interface Fix {
        void run() throws IOException;
    }

    private static final class Found {
        final String path, place;
        final Label label;
        final long size;

        Found(String path, String place, Label label, long size) {
            this.path = path;
            this.place = place;
            this.label = label;
            this.size = size;
        }
    }

    private final Vault vault;
    private final Stop stop;
    private final Result result = new Result();
    private final List<Found> files = new ArrayList<>();

    private Checkup(Vault vault, Stop stop) {
        this.vault = vault;
        this.stop = stop;
    }

    /**
     * Ends what a crash interrupted. What isn't whole in "new" is deleted. A whole file only misses its last step, so
     * it gets its place. Returns how many did.
     */
    static int tidy(Vault vault, Stop stop) throws IOException {
        Checkup c = new Checkup(vault, stop);
        int back = 0;
        for (String name : vault.unfinished) {
            stop.check();
            String from = Vault.NEW + "/" + name;
            Vault.Labels l = vault.with(vault.looking, () -> vault.labels(from));
            if (l == null) continue;
            if (l.newest() == null || !c.whole(from, l.newest())) vault.remove(from);
            else if (vault.with(vault.changing, () -> c.putBack(from, l)) != null) back++;
        }
        if (!vault.unfinished.isEmpty()) vault.disk.sync(Vault.NEW);
        vault.unfinished.clear();
        return back;
    }

    /** Checks everything in the vault and reads every file. */
    static Result run(Vault vault, Progress progress, Stop stop) throws IOException {
        Checkup c = new Checkup(vault, stop);
        vault.with(vault.changing, () -> {
            c.structure();
            return null;
        });
        long all = 0, done = 0;
        for (Found f : c.files) all += f.size;
        for (Found f : c.files) {
            stop.check();
            progress.at(f.path, done, all);
            long before = done;
            long total = all;
            try {
                c.read(f.place, f.label, n -> progress.at(f.path, before + n, total));
            } catch (Contents.Changed e) {
                c.result.damaged.add(f.path);
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND) throw e; // Moved or deleted since.
            }
            done += f.size;
        }
        return c.result;
    }

    /** Deletes items that {@link Result#unreadable} named, if that is still what they are. */
    static void deleteUnreadable(Vault vault, List<String> places) throws IOException {
        vault.with(vault.changing, () -> {
            for (String p : places) {
                Vault.Labels l = vault.labels(p);
                if (l != null && l.newest() == null) vault.disk.delete(p);
            }
            return null;
        });
    }

    private interface Count {
        void at(long bytes);
    }

    private void read(String place, Label label, Count count) throws IOException {
        if (label.isFolder) return;
        try (SeekableByteChannel in = vault.read(place, label, stop)) {
            ByteBuffer b = ByteBuffer.allocate(1 << 20);
            long n = 0;
            while (in.read(b) >= 0) {
                n += b.position();
                b.clear();
                count.at(n);
            }
        }
    }

    private boolean whole(String place, Label label) throws IOException {
        try {
            read(place, label, n -> { });
            return true;
        } catch (Contents.Changed e) {
            return false;
        }
    }

    // What lies where

    /** Looks, repairs and looks again, until there is nothing left to repair. */
    private void structure() throws IOException {
        keyFiles();
        for (int round = 0; ; round++) {
            List<Fix> fixes = walk();
            if (fixes.isEmpty() || result.stuck != null) return;
            try {
                for (Fix f : fixes) f.run();
                if (round == 20) result.stuck = "Some things in this vault can't be put in order.";
            } catch (SourceException e) {
                if (e.kind == Kind.OFFLINE) throw e;
                result.stuck = e.getMessage();
            }
        }
    }

    private void keyFiles() throws IOException {
        for (String name : new String[] {Vault.KEY, Vault.COPY}) {
            try (Disk.Handle h = vault.disk.open(name, Disk.Mode.READ)) {
                ByteBuffer b = ByteBuffer.allocate(KeyFile.SIZE);
                h.read(b, 0);
                if (h.size() == KeyFile.SIZE && KeyFile.read(b.array()).equals(vault.keyFile())) continue;
            } catch (SourceException e) {
                if (e.kind == Kind.OFFLINE) throw e;
            }
            try {
                vault.put(vault.keyFile());
                result.repaired.add("A damaged key file was written again.");
            } catch (SourceException e) {
                result.stuck = e.getMessage();
            }
            return;
        }
    }

    private List<Fix> walk() throws IOException {
        List<Fix> fixes = new ArrayList<>();
        files.clear();
        result.files = result.folders = 0;
        result.bytes = 0;
        result.unreadable.clear();
        // The item that leads to each folder, and its place.
        Map<Id, Found> ways = new HashMap<>();
        Deque<Found> next = new ArrayDeque<>();
        Found first = new Found("/", null, new Label(true, Long.MAX_VALUE, 0, vault.top, vault.top, "/"), 0);
        ways.put(vault.top, first);
        next.add(first);
        while (!next.isEmpty()) {
            stop.check();
            Found in = next.remove();
            Id id = in.label.id;
            if (!vault.disk.has(Vault.folder(id))) {
                fixes.add(() -> {
                    vault.needPlace(id);
                    result.gone.add(in.path);
                });
                continue;
            }
            if (in != first) result.folders++;
            for (String place : vault.places(id)) {
                Vault.Labels l = vault.labels(place);
                if (l == null) continue;
                Label label = l.here;
                if (label == null) {
                    if (l.newest() == null) result.unreadable.add(place);
                    else fixes.add(() -> strayed(place, l));
                    continue;
                }
                if (l.first == null || l.second == null) {
                    fixes.add(() -> {
                        vault.label(place, label, l.unused(label));
                        result.repaired.add("One of the two labels of " + FilePath.join(in.path, label.name) + " was written again.");
                    });
                }
                Found f = new Found(FilePath.join(in.path, label.name), place, label, label.isFolder ? 0 : Math.max(0, Contents.plainSize(l.length)));
                if (!label.isFolder) {
                    files.add(f);
                    result.files++;
                    result.bytes += f.size;
                } else if (ways.putIfAbsent(label.id, f) == null) {
                    next.add(f);
                } else {
                    Found other = ways.get(label.id), older = other.label.count < label.count ? other : f;
                    fixes.add(() -> {
                        // If it came back after the folder was deleted, it would lead to nothing.
                        vault.disk.delete(older.place);
                        vault.disk.sync(Vault.parent(older.place));
                        result.repaired.add("The folder " + older.path + " was in two places. Now it is where it was last.");
                    });
                }
            }
        }
        // Items in a wrong place go first, because one of them can be the way to a folder that seems to be lost.
        if (fixes.isEmpty()) lost(ways.keySet(), fixes);
        return fixes;
    }

    private void strayed(String from, Vault.Labels l) throws IOException {
        String name = putBack(from, l);
        if (name != null) result.repaired.add("“" + name + "” was in a wrong place and is back.");
    }

    /** Folders in "data" that no item leads to. */
    private void lost(Set<Id> known, List<Fix> fixes) throws IOException {
        Set<Id> lost = new LinkedHashSet<>();
        vault.disk.list(Vault.DATA, n -> {
            Id id = Id.read(n);
            if (id != null && !known.contains(id)) lost.add(id);
        });
        Set<Id> below = new HashSet<>();
        Fix way = null;
        for (Id id : new ArrayList<>(lost)) {
            List<String> places = vault.places(id);
            if (places.isEmpty()) {
                // Left over from a folder that was being made or deleted.
                vault.remove(Vault.folder(id));
                lost.remove(id);
            }
            for (String p : places) {
                Vault.Labels l = vault.labels(p);
                Label label = l == null ? null : l.newest();
                if (label == null || !label.isFolder) continue;
                below.add(label.id);
                way = () -> vault.rename(p, l, label, vault.top, free(vault.top, label.name, " (recovered)"));
            }
        }
        if (lost.isEmpty()) return;
        Set<Id> tops = new LinkedHashSet<>(lost);
        tops.removeAll(below);
        for (Id id : tops) {
            fixes.add(() -> {
                String name = free(vault.top, "Recovered folder", "");
                vault.addFolder(id, vault.top, name);
                result.repaired.add("A folder had lost its name. It is “" + name + "” now.");
            });
        }
        // Folders that are only inside each other. Old copies that somebody put back can do that.
        if (tops.isEmpty()) {
            Fix back = way;
            fixes.add(() -> {
                back.run();
                result.repaired.add("Folders that couldn't be reached any more are back.");
            });
        }
    }

    /**
     * Gives a file that lies somewhere else the place that its label names, or the nearest free one. Returns its name,
     * or null if it was only a second copy.
     */
    private String putBack(String from, Vault.Labels l) throws IOException {
        Label label = l.newest();
        boolean there = vault.disk.has(Vault.folder(label.folder));
        if (there) {
            String home = vault.place(label.folder, label.name);
            Vault.Labels other = vault.labels(home);
            Label o = other == null ? null : other.here;
            boolean same = o != null && o.id.equals(label.id);
            if (same && whole(home, o)) {
                vault.disk.delete(from);
                return null;
            }
            if (other == null || same) {
                vault.disk.move(from, home);
                vault.disk.sync(Vault.parent(home));
                return label.name;
            }
        }
        Id folder = there ? label.folder : vault.top;
        String name = free(folder, label.name, " (recovered)");
        vault.rename(from, l, label, folder, name);
        return name;
    }

    /** The name with something after it, and a number if that is taken too. */
    private String free(Id folder, String name, String more) throws IOException {
        String stem = FilePath.stem(name), ending = name.substring(stem.length());
        for (int n = 1; ; n++) {
            String after = (n == 1 ? more : more + " (" + n + ")") + ending;
            String s = stem;
            while ((s + after).getBytes(StandardCharsets.UTF_8).length > Label.LONGEST_NAME) {
                s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
            }
            if (!vault.disk.has(vault.place(folder, s + after))) return s + after;
        }
    }
}
