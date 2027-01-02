package dev.thorfiles.scan;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Way;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** Which copies somebody wants to be rid of. One of each group always stays. All calls come from the same thread. */
public final class Marks {
    /** As many of those that stay are enough to protect the last one. */
    private static final int KEEPERS = 20;

    private final FileTable table;
    private final BitSet marked = new BitSet();
    private Duplicates.Results in;
    private int count;
    private long bytes;

    public Marks(FileTable table, Duplicates.Results in) {
        this.table = table;
        this.in = in;
    }

    /** Goes on with newer results. What is in no group any more loses its mark, and so does one of a group where nothing else would stay. */
    public void follow(Duplicates.Results now) {
        BitSet was = (BitSet) marked.clone();
        clear();
        in = now;
        for (int g = 0; g < in.groups(); g++) {
            int from = in.start(g), to = in.start(g + 1), left = 0;
            for (int f = from; f < to; f++) if (!was.get(in.row(f))) left++;
            for (int f = left == 0 ? from + 1 : from; f < to; f++) if (was.get(in.row(f))) set(f, g);
        }
    }

    public boolean is(int file) {
        return marked.get(in.row(file));
    }

    /** How many files have a mark, and how much room it makes when they go. */
    public int count() {
        return count;
    }

    public long bytes() {
        return bytes;
    }

    /** Marks a file, unless it is the only one of its group without a mark. Then it returns false. */
    public boolean mark(int file) {
        if (is(file)) return true;
        int g = in.group(file), left = 0;
        for (int f = in.start(g); f < in.start(g + 1); f++) if (!is(f)) left++;
        if (left < 2) return false;
        set(file, g);
        return true;
    }

    private void set(int file, int group) {
        marked.set(in.row(file));
        count++;
        bytes += in.size(group);
    }

    public void unmark(int file) {
        if (!is(file)) return;
        marked.clear(in.row(file));
        count--;
        bytes -= in.size(in.group(file));
    }

    public void clear() {
        marked.clear();
        count = 0;
        bytes = 0;
    }

    /** In each group, only the newest file stays. */
    public void keepNewest() {
        clear();
        for (int g = 0; g < in.groups(); g++) keep(g, in.start(g));
    }

    public void keepOldest() {
        clear();
        for (int g = 0; g < in.groups(); g++) keep(g, in.oldest(g));
    }

    /** Of each group, only this one stays. */
    public void keep(int file) {
        keep(in.group(file), file);
    }

    private void keep(int group, int file) {
        unmark(file);
        for (int f = in.start(group); f < in.start(group + 1); f++) if (f != file && !is(f)) set(f, group);
    }

    /** What is in this folder stays, and the same files elsewhere go. Groups without a file in there have no marks then. */
    public void keepIn(int folder) {
        clear();
        for (int g = 0; g < in.groups(); g++) {
            BitSet inside = new BitSet();
            int from = in.start(g), to = in.start(g + 1);
            for (int f = from; f < to; f++) if (table.isIn(in.row(f), folder)) inside.set(f - from);
            for (int f = from; f < to && !inside.isEmpty(); f++) if (!inside.get(f - from)) set(f, g);
        }
    }

    /** For {@link Ops#dropCopies}: each file as it was when it was compared, so that nothing goes that has changed since. */
    public List<Ops.Same> same() {
        List<Ops.Same> all = new ArrayList<>();
        for (int g = 0; g < in.groups(); g++) {
            List<Way> keep = new ArrayList<>(), drop = new ArrayList<>();
            for (int f = in.start(g); f < in.start(g + 1); f++) {
                if (is(f)) drop.add(way(f, in.size(g)));
                else if (keep.size() < KEEPERS) keep.add(way(f, in.size(g)));
            }
            if (!drop.isEmpty()) all.add(new Ops.Same(keep, drop));
        }
        return all;
    }

    private Way way(int file, long size) {
        int row = in.row(file);
        String path = table.path(row);
        return Way.of(table.source(row).id(), path).like(FileItem.file(path, size, in.time(file)));
    }
}
