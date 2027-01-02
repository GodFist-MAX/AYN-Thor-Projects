package dev.thorfiles.scan;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How large the folders are that are one thing, such as the one of a vault. The index keeps nothing of what is in them, so
 * somebody else has to add it up.
 */
final class Wholes extends Walker<Wholes.Part> {
    /** One look at everything in such a folder. */
    private static final class Count {
        final int row;
        long bytes, files;
        int left = 1;

        Count(int row) {
            this.row = row;
        }
    }

    /** A folder in there. Without a path, it is the whole one. */
    static final class Part {
        final Count count;
        final String path;

        Part(Count count, String path) {
            this.count = count;
            this.path = path;
        }
    }

    private final Index index;
    private final FileTable table;
    private final Runnable changed;
    /** What is known of each, and the look that somebody is at. The first one grows, a later one only counts once it is over. */
    private final Map<Integer, Count> known = new HashMap<>(), begun = new HashMap<>();
    private int changes;

    Wholes(Index index, Runnable changed) {
        super("thorfiles-wholes", threads(index.places()));
        this.index = index;
        table = index.table;
        this.changed = changed;
    }

    /** Something in this folder has changed, or it is new. */
    void count(int row) {
        Count c = new Count(row);
        synchronized (known) {
            begun.put(row, c);
            known.putIfAbsent(row, c);
        }
        go(new Part(c, null));
    }

    /** The folder has another row now. Its numbers stay until somebody has counted again. */
    void moved(int from, int to) {
        synchronized (known) {
            Count c = known.remove(from);
            if (c != null) known.put(to, c);
        }
    }

    /** It goes up when one of the numbers has changed. */
    int changes() {
        synchronized (known) {
            return changes;
        }
    }

    long bytes(int row) {
        synchronized (known) {
            Count c = known.get(row);
            return c == null ? 0 : c.bytes;
        }
    }

    /** How many files are in there. */
    long files(int row) {
        synchronized (known) {
            Count c = known.get(row);
            return c == null ? 0 : c.files;
        }
    }

    @Override
    protected Spot spot(Part p) {
        return p.path == null ? table.spot(p.count.row) : new Spot(table.source(p.count.row), p.path);
    }

    @Override
    protected boolean parts() {
        return true;
    }

    @Override
    protected List<Part> found(Part p, List<FileItem> items) {
        List<Part> next = new ArrayList<>();
        long bytes = 0, files = 0;
        for (FileItem i : items) {
            if (i.folder) {
                next.add(new Part(p.count, i.path));
                continue;
            }
            files++;
            if (!i.link) bytes += Math.max(0, i.size);
        }
        return add(p.count, bytes, files, next.size()) ? next : new ArrayList<>();
    }

    @Override
    protected void failed(Part p, IOException why) {
        add(p.count, 0, 0, 0);
    }

    @Override
    protected void lost(Part p, IOException why) {
        index.lost().putIfAbsent(place(p), why);
        changed.run();
    }

    @Override
    protected void over() {
        changed.run();
    }

    /** False if somebody has begun anew since. */
    private boolean add(Count c, long bytes, long files, int folders) {
        synchronized (known) {
            if (begun.get(c.row) != c) return false;
            c.bytes += bytes;
            c.files += files;
            c.left += folders - 1;
            if (c.left == 0) {
                begun.remove(c.row);
                known.put(c.row, c);
            }
            if (known.get(c.row) == c) changes++;
        }
        changed.run();
        return true;
    }
}
