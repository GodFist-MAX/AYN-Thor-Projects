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
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.LongConsumer;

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
        /** Items that are on a part of the storage that can't be read, now at least. */
        int badSpots;
        /** Items of another vault whose folder was copied over this one, or of a later version of the app. */
        int foreign;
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
            return damaged.isEmpty() && gone.isEmpty() && unreadable.isEmpty() && badSpots == 0 && stuck == null;
        }
    }

    private interface Fix {
        void run() throws IOException;
    }

    private static final class Found {
        final String path, place;
        final Label label;

        Found(String path, String place, Label label) {
            this.path = path;
            this.place = place;
            this.label = label;
        }
    }

    private final Vault vault;
    /** Otherwise it looks only at what has to be in order before anything is deleted, which is quick. */
    private final boolean all;
    private final Stop stop;
    private final Result result = new Result();
    private final List<Found> files = new ArrayList<>();
    /** The items that lead to each folder. */
    private final Map<Id, List<Found>> ways = new LinkedHashMap<>();
    /** Items in a wrong place that were looked at already. */
    private final Set<String> strays = new HashSet<>();
    /** How many of them have their place again. */
    private int back;
    /** Items with a label that was written again. Where that didn't help, the storage has a bad spot for good. */
    private final Set<String> written = new HashSet<>();
    /** Items whose last change didn't come to its end: their two labels are whole, but one of them is older. */
    private final List<Found> unsettled = new ArrayList<>();

    private Checkup(Vault vault, boolean all, Stop stop) {
        this.vault = vault;
        this.all = all;
        this.stop = stop;
    }

    /**
     * For after each opening. What isn't whole in "new" is deleted. A whole file only misses its last step, so it gets its
     * place. Then it puts in order what is left when one state of the vault was copied over another. Returns how many
     * files are back.
     */
    static int tidy(Vault vault, Stop stop) throws IOException {
        Checkup c = new Checkup(vault, false, stop);
        if (vault.onlyReading() != null) {
            c.order();
            return 0;
        }
        boolean shared = !vault.unfinished.isEmpty() && vault.isShared();
        for (String left : vault.unfinished) {
            stop.check();
            String from = Vault.NEW + "/" + left;
            Vault.Labels l = vault.with(vault.looking, () -> vault.labels(from));
            // With only one vault in the folder, it is a label that the app was still writing when the battery fell out.
            if (l == null || l.foreign && (shared || l.isLater())) continue;
            Boolean whole = l.newest() != null ? c.whole(from, l.newest()) : l.trouble == null ? false : null;
            // It is on a bad spot. Maybe the storage can read it another time.
            if (whole == null) continue;
            vault.with(vault.changing, () -> {
                if (whole) c.bringBack(from);
                else vault.remove(from);
                return null;
            });
        }
        if (!vault.unfinished.isEmpty()) vault.disk.sync(Vault.NEW);
        vault.unfinished.clear();
        c.order();
        c.copies();
        return c.back;
    }

    /** For before something is deleted: of two ways to one folder, either one would take away what is in both. */
    static void order(Vault vault) throws IOException {
        Checkup c = new Checkup(vault, false, Stop.NEVER);
        c.order();
        if (c.result.stuck != null) throw new SourceException(Kind.DENIED, "A folder of this vault is in two places, and that can't be put right: " + c.result.stuck);
    }

    private void order() throws IOException {
        int state = vault.state();
        long start = System.nanoTime();
        structure();
        if (result.stuck == null) vault.inOrder(state, System.nanoTime() - start);
        vault.hasLost = vault.with(vault.looking, () -> vault.ownsAny(unreached()));
    }

    /** Checks everything in the vault and reads every file. */
    static Result run(Vault vault, Progress progress, Stop stop) throws IOException {
        Checkup c = new Checkup(vault, true, stop);
        if (vault.onlyReading() != null) {
            c.structure();
        } else {
            vault.with(vault.changing, () -> {
                c.keyFiles();
                c.structure();
                return null;
            });
            c.copies();
            vault.hasLost = false;
        }
        long all = c.result.bytes, done = 0;
        for (Found f : c.files) {
            stop.check();
            progress.at(f.path, done, all);
            long before = done;
            try {
                c.read(f.place, f.label, n -> progress.at(f.path, before + n, all));
            } catch (SourceException e) {
                if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DAMAGED) throw e;
                // If all of the vault is gone, this says nothing about the file.
                vault.checkOwn();
                // One that isn't there any more was moved, replaced or deleted since the check began.
                if (e.kind == Kind.DAMAGED && vault.with(vault.looking, () -> c.now(f)) != null) c.result.damaged.add(f.path);
            }
            done += f.label.size;
        }
        return c.result;
    }

    /** Deletes items that {@link Result#unreadable} named, if that is still what they are. */
    static void deleteUnreadable(Vault vault, List<String> places) throws IOException {
        if (places.isEmpty()) return;
        vault.with(vault.changing, () -> {
            for (String p : places) {
                Vault.Labels l = vault.labels(p);
                if (l != null && isNothing(l)) vault.disk.delete(p);
            }
            return null;
        });
    }

    /** Whether nobody can ever read what it was. */
    private static boolean isNothing(Vault.Labels l) {
        return l.newest() == null && !l.foreign && l.trouble == null;
    }

    private void read(String place, Label label, LongConsumer count) throws IOException {
        if (label.isFolder) return;
        try (SeekableByteChannel in = vault.read(place, label, true, stop)) {
            ByteBuffer b = ByteBuffer.allocate(1 << 20);
            long n = 0;
            while (in.read(b) >= 0) {
                n += b.position();
                b.clear();
                count.accept(n);
            }
        }
    }

    /** Null if the storage can't read all of it, now at least. */
    private Boolean whole(String place, Label label) throws IOException {
        try {
            read(place, label, n -> { });
            return true;
        } catch (Contents.Changed e) {
            return false;
        } catch (SourceException e) {
            if (e.kind != Kind.DAMAGED) throw e;
            return null;
        }
    }

    // What lies where

    /** Looks, repairs and looks again, until there is nothing left to repair. */
    private void structure() throws IOException {
        for (int round = 0; result.stuck == null; round++) {
            // While something of this vault moves, a walk could miss it in its old and in its new place.
            List<Fix> fixes = vault.with(vault.looking, this::walk);
            if (fixes.isEmpty()) return;
            if (round == 20 || vault.onlyReading() != null) {
                result.stuck = round == 20 ? "Some things in this vault can't be put in order." : vault.onlyReading();
                return;
            }
            try {
                for (Fix f : fixes) {
                    vault.with(vault.changing, () -> {
                        f.run();
                        return null;
                    });
                }
            } catch (SourceException e) {
                stuck(e);
            }
        }
    }

    /** One thing that can't be put right doesn't end the check, as long as the vault itself is there. */
    private void stuck(SourceException e) throws IOException {
        if (e.kind == Kind.OFFLINE || e.kind == Kind.LOCKED) throw e;
        vault.own();
        result.stuck = e.getMessage();
    }

    private void keyFiles() throws IOException {
        try {
            if (vault.repairKeys()) result.repaired.add("A damaged key file was written again.");
        } catch (SourceException e) {
            stuck(e);
        }
    }

    private List<Fix> walk() throws IOException {
        List<Fix> fixes = new ArrayList<>();
        files.clear();
        result.files = result.folders = result.foreign = result.badSpots = 0;
        result.bytes = 0;
        result.unreadable.clear();
        ways.clear();
        unsettled.clear();
        Deque<Found> next = new ArrayDeque<>();
        Found first = new Found("/", null, Label.folder(Long.MAX_VALUE, 0, vault.top, vault.top, "/"));
        ways.put(vault.top, Collections.singletonList(first));
        next.add(first);
        while (!next.isEmpty()) {
            stop.check();
            Found in = next.remove();
            for (Found f : look(in, fixes)) {
                if (!ways.containsKey(f.label.id)) next.add(f);
                ways.computeIfAbsent(f.label.id, id -> new ArrayList<>()).add(f);
            }
        }
        twice(fixes);
        // Items in a wrong place go first, because one of them can be the way to a folder that seems to be lost.
        if (all && fixes.isEmpty()) lost(fixes);
        // The older label of a folder says where a card may still have it as well, so that is of use until here.
        if (fixes.isEmpty()) for (Found f : unsettled) fixes.add(() -> labelAgain(f));
        return fixes;
    }

    /** Looks at everything in one folder, and returns the folders in it. */
    private List<Found> look(Found in, List<Fix> fixes) throws IOException {
        List<Found> below = new ArrayList<>();
        Id id = in.label.id;
        if (!vault.disk.has(Vault.folder(id))) {
            if (!all) return below;
            fixes.add(() -> {
                if (in.place != null && now(in) == null) return;
                vault.makePlace(id);
                result.gone.add(in.path);
            });
            return below;
        }
        if (in.place != null) result.folders++;
        List<String> names = new ArrayList<>();
        vault.disk.list(Vault.folder(id), names::add);
        for (String name : names) {
            String place = Vault.folder(id) + "/" + name;
            if (!Vault.isItem(name)) {
                // On storage that doesn't tell "A" from "a", this can be an item that is in its place.
                if (!Vault.isItem(name.toLowerCase(Locale.ROOT)) && vault.disk.size(place) >= 2 * Label.SIZE) {
                    // A program that kept both of two files with the same name has put something behind the name of one.
                    Vault.Labels l = vault.labels(place);
                    if (l != null && l.newest() != null) stray(place, fixes);
                }
                continue;
            }
            // Nothing else is as short as the item of a folder.
            if (!all && vault.disk.size(place) >= Contents.sealedSize(0)) continue;
            Vault.Labels l = vault.labels(place);
            if (l == null) continue;
            Label label = l.here;
            if (label == null) {
                if (l.newest() != null) {
                    if (all) stray(place, fixes);
                } else if (l.foreign) {
                    result.foreign++;
                } else if (l.trouble != null) {
                    result.badSpots++;
                } else {
                    result.unreadable.add(place);
                }
                continue;
            }
            Found f = new Found(FilePath.join(in.path, label.name), place, label);
            if (all && !l.isSettled()) {
                if (written.contains(place)) result.badSpots++;
                else if (l.first == null || l.second == null) fixes.add(() -> labelAgain(f));
                else unsettled.add(f);
            }
            if (label.isFolder) {
                below.add(f);
            } else {
                files.add(f);
                result.files++;
                result.bytes += label.size;
            }
        }
        return below;
    }

    /** Somebody can have moved, replaced or deleted an item since the walk. Null if it isn't there any more. */
    private Vault.Labels now(Found f) throws IOException {
        Vault.Labels l = vault.labels(f.place);
        return l == null || l.here == null || !l.here.id.equals(f.label.id) ? null : l;
    }

    private void labelAgain(Found f) throws IOException {
        Vault.Labels l = now(f);
        if (l == null) return;
        written.add(f.place);
        try {
            vault.labelAgain(f.place, l);
            l = now(f);
            if (l != null && l.isSettled()) result.repaired.add("One of the two labels of " + f.path + " was written again.");
        } catch (SourceException e) {
            if (e.kind != Kind.DAMAGED) throw e;
        }
    }

    private void stray(String place, List<Fix> fixes) {
        if (strays.add(place)) fixes.add(() -> bringBack(place));
    }

    /**
     * Leaves each folder one way to it. A card that was pulled out can leave a second one, and so does somebody who copies
     * a vault over an older copy of it. The newest way stays, unless some folder could only be reached by an older one.
     */
    private void twice(List<Fix> fixes) {
        if (ways.values().stream().allMatch(w -> w.size() == 1)) return;
        Map<Id, Found> stay = new HashMap<>();
        ways.forEach((id, w) -> stay.put(id, Collections.max(w, Comparator.comparingLong(f -> f.label.count))));
        for (Set<Id> reached = reachedBy(stay); reached.size() < ways.size(); reached = reachedBy(stay)) {
            Found best = null;
            for (List<Found> w : ways.values()) {
                for (Found f : w) {
                    if (reached.contains(f.label.folder) && !reached.contains(f.label.id) && (best == null || f.label.count > best.label.count)) best = f;
                }
            }
            stay.put(best.label.id, best);
        }
        ways.forEach((id, w) -> {
            Found stays = stay.get(id);
            for (Found f : w) if (f != stays) fixes.add(() -> removeWay(f, stays));
        });
    }

    private Set<Id> reachedBy(Map<Id, Found> stay) {
        Set<Id> reached = new HashSet<>(Collections.singleton(vault.top));
        for (boolean more = true; more; ) {
            more = false;
            for (Map.Entry<Id, Found> w : stay.entrySet()) {
                if (reached.contains(w.getValue().label.folder)) more |= reached.add(w.getKey());
            }
        }
        return reached;
    }

    private void removeWay(Found f, Found stays) throws IOException {
        Vault.Labels l = now(f);
        if (l == null || l.here.count != f.label.count || now(stays) == null) return;
        vault.disk.delete(f.place);
        // If it came back after the folder was deleted, it would lead to nothing.
        vault.disk.sync(Vault.parent(f.place));
        result.repaired.add("The folder " + f.path + " was in two places. Now it is where it was last.");
    }

    /** Folders in "data" that no item leads to. */
    private Set<Id> unreached() throws IOException {
        Set<Id> all = new LinkedHashSet<>();
        vault.disk.list(Vault.DATA, n -> {
            Id id = Id.read(n);
            if (id != null && !ways.containsKey(id)) all.add(id);
        });
        return all;
    }

    private void lost(List<Fix> fixes) throws IOException {
        Set<Id> lost = unreached();
        Set<Id> below = new HashSet<>();
        List<Id> empty = new ArrayList<>();
        Fix way = null;
        for (Id id : new ArrayList<>(lost)) {
            int mine = 0, foreign = 0;
            List<String> places = vault.places(id);
            for (String p : places) {
                Vault.Labels l = vault.labels(p);
                if (l == null) continue;
                if (l.foreign) foreign++;
                Label label = l.newest();
                if (label == null) continue;
                mine++;
                if (!label.isFolder) continue;
                below.add(label.id);
                way = () -> vault.rename(p, l, label, vault.top, free(vault.top, label.name, " (recovered)"));
            }
            if (places.isEmpty()) empty.add(id);
            if (foreign == 0 || mine > 0) continue;
            result.foreign += places.size();
            lost.remove(id);
        }
        // An item in another one of these can still lead to it.
        empty.removeAll(below);
        // The others are left over from a folder that was being made or deleted. Or they are another vault's.
        if (!empty.isEmpty() && result.foreign == 0 && vault.onlyReading() == null && !vault.isShared()) for (Id id : empty) vault.remove(Vault.folder(id));
        lost.removeAll(empty);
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

    /** Gives an item that lies somewhere else the place that its label names, or the nearest free one. */
    private void bringBack(String from) throws IOException {
        Vault.Labels l = vault.labels(from);
        if (l == null || l.newest() == null) return;
        Label label = l.newest();
        boolean there = vault.disk.has(Vault.folder(label.folder));
        String home = there ? vault.place(label.folder, label.name) : null, name = label.name;
        Vault.Labels other = there ? vault.labels(home) : null;
        if (other != null && other.here != null && other.here.id.equals(label.id)) {
            if (label.isFolder) vault.disk.delete(from);
            else vault.copies.computeIfAbsent(home, h -> new ArrayList<>()).add(from);
            return;
        }
        if (there && other == null) {
            vault.moveIn(from, home, name);
            vault.disk.sync(Vault.parent(home));
        } else {
            Id folder = there ? label.folder : vault.top;
            name = free(folder, label.name, " (recovered)");
            vault.rename(from, l, label, folder, name);
        }
        back++;
        if (all) result.repaired.add("“" + name + "” was in a wrong place and is back.");
    }

    /**
     * Takes away the second copies of files. That comes last, because each file is read to the end before its copy goes,
     * and others can work in the vault meanwhile. Until then the vault knows that they belong together.
     */
    private void copies() throws IOException {
        Set<String> changed = new LinkedHashSet<>();
        for (String home : new ArrayList<>(vault.copies.keySet())) {
            for (String copy : new ArrayList<>(vault.copies.getOrDefault(home, Collections.emptyList()))) {
                stop.check();
                Vault.Labels a = vault.with(vault.looking, () -> vault.labels(home)), b = vault.with(vault.looking, () -> vault.labels(copy));
                if (a == null || a.here == null || b == null || b.newest() == null || !a.here.id.equals(b.newest().id)) continue;
                boolean good = Boolean.TRUE.equals(whole(home, a.here));
                if (!good && !Boolean.TRUE.equals(whole(copy, b.newest()))) continue;
                vault.with(vault.changing, () -> {
                    Vault.Labels now = vault.labels(home);
                    // The contents of an item never change, but another one can have its place by now.
                    if (now == null || now.here == null || !now.here.id.equals(a.here.id)) return null;
                    if (good) {
                        vault.disk.delete(copy);
                        changed.add(Vault.parent(copy));
                    } else if (vault.place(b.newest().folder, b.newest().name).equals(home)) {
                        vault.disk.move(copy, home);
                        vault.disk.sync(Vault.parent(home));
                        back++;
                        if (all) result.repaired.add("“" + b.newest().name + "” was damaged, and a second copy has its place now.");
                    }
                    return null;
                });
            }
            vault.copies.remove(home);
        }
        // One that came back later would look like a file that only missed its last step.
        for (String folder : changed) vault.disk.sync(folder);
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
