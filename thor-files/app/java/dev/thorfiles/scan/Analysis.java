package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.ops.Ops;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

/**
 * What takes up the room in some places: how much of it is which kind of file, the largest files and folders, and what
 * nobody needs any more. One walk is enough for all of it. The numbers grow while it goes on, and stay right afterwards.
 */
public final class Analysis implements Closeable {
    private static final long REST = 200, MEASURE = 3000;
    private static final int LARGEST = 100, MANY = 5000;

    /** So many files, and how much room they take. */
    public static final class Sum {
        public final long bytes, files;

        Sum(long bytes, long files) {
            this.bytes = bytes;
            this.files = files;
        }

        @Override
        public String toString() {
            return bytes + " in " + files;
        }
    }

    /** Files and folders by the room that they take, the largest first, each with everything in it. */
    public static final class Folder {
        /** What they are in, or {@link FileTable#NONE} if they aren't in one folder. */
        public final int row;
        private final int[] rows;
        private final long[] bytes, files;

        private Folder(int row, int[] rows, Column bytes, Column files) {
            this.row = row;
            this.rows = rows;
            this.bytes = Arrays.stream(rows).mapToLong(bytes::get).toArray();
            this.files = Arrays.stream(rows).mapToLong(files::get).toArray();
        }

        public int size() {
            return rows.length;
        }

        public int row(int i) {
            return rows[i];
        }

        public long bytes(int i) {
            return bytes[i];
        }

        public long files(int i) {
            return files[i];
        }
    }

    /** What is known so far. It never changes. Everything in it is a row of {@link #table}. */
    public static final class Results {
        /** Whether there can be more even if nothing changes. */
        public final boolean runs;
        /**
         * Everything that it has seen. In no {@link #group} are what lies in the trash, what was never finished, and folders
         * that are one thing, such as those of vaults.
         */
        public final Sum all, trash, unfinished, whole;
        /** How many folders it has seen. */
        public final int folders;
        /** Of all volumes together, or null if somebody asked for less than whole volumes, or if nobody can say. */
        public final Space space;
        /** The folders that take up most. Where nearly all of it lies in one folder in there, it is that one. */
        public final Folder heaviest;
        /** What is in the folder that somebody has {@link #open}ed. */
        public final Folder open;
        /** The folders that are one thing. Nobody may choose anything in them, and nothing else here leads to what is in them. */
        public final Folder wholes;
        private final Sum[] groups;
        private final int[] largest, closed;

        private Results(boolean runs, Sum all, Sum trash, Sum unfinished, Sum whole, int folders, Space space, Folder heaviest, Folder open,
                        Folder wholes, Sum[] groups, int[] largest, int[] closed) {
            this.runs = runs;
            this.all = all;
            this.trash = trash;
            this.unfinished = unfinished;
            this.whole = whole;
            this.folders = folders;
            this.space = space;
            this.heaviest = heaviest;
            this.open = open;
            this.wholes = wholes;
            this.groups = groups;
            this.largest = largest;
            this.closed = closed;
        }

        public Sum group(Group g) {
            return groups[g.ordinal()];
        }

        /** The largest files, without what lies in the trash. {@link Analysis#list} has all of them. */
        public int[] largest() {
            return largest.clone();
        }

        /** Folders that nobody can read, so that their size isn't known. */
        public int[] closed() {
            return closed.clone();
        }

        /** What takes up room on the volumes without being seen: the system, the apps, and what can't be read. -1 if nobody knows. */
        public long unseen() {
            return space == null ? -1 : Math.max(0, space.used() - all.bytes);
        }
    }

    public final FileTable table;
    private final Index index;
    private final Duplicates duplicates;
    private final Runnable changed;
    private final Pulse pulse = new Pulse("thorfiles-analysis", REST, this::work), ruler = new Pulse("thorfiles-space", MEASURE, this::measure);
    private final StopSwitch stop = new StopSwitch();
    private final List<Search> lists = new CopyOnWriteArrayList<>();
    private volatile Space space;
    private volatile int open = FileTable.NONE;
    /** Null until all of this object is there. */
    private volatile Results results;

    // Only on the thread of the pulse.
    private final Column bytes = new Column(), files = new Column();
    private final long[] groupBytes = new long[Group.values().length], groupFiles = new long[groupBytes.length];
    private final Numbers closed = new Numbers(), wholes = new Numbers();
    private final Ranking largest, order;
    private long trashBytes, trashFiles, partBytes, partFiles, wholeBytes, wholeFiles;
    private int seen, changes, folders;

    /** "changed" comes after each change of the results, on any thread, a few times a second at most. */
    public Analysis(Collection<Spot> places, Ops ops, Runnable changed) {
        index = new Index(places, EnumSet.of(Index.With.LEFTOVERS, Index.With.WHOLES), ops, this::news);
        table = index.table;
        this.changed = changed;
        ByName names = new ByName(table);
        largest = new Ranking(names);
        order = new Ranking(names);
        duplicates = new Duplicates(index, changed);
        results = results(true);
    }

    private void news() {
        if (results == null) return;
        pulse.poke();
        duplicates.news();
        for (Search s : lists) s.news();
        // While it walks, it only sees more of what the volume has anyway.
        if (!index.runs()) ruler.poke();
    }

    public void start() {
        index.start();
        if (Walker.threads(index.places()) != Walker.FAR) duplicates.start();
        ruler.poke();
    }

    /** Looks at everything once more. */
    public void again() {
        index.again();
        duplicates.again();
        ruler.poke();
    }

    public Results results() {
        return results;
    }

    /** Files that are there more than once. In far places, somebody has to {@link Duplicates#start} it, because it reads a lot. */
    public Duplicates duplicates() {
        return duplicates;
    }

    /** All files that fit a question, for example all videos. It has to be closed, and lives no longer than this. */
    public Search list(Query q, Runnable changed) {
        Search s = new Search(index, changed, lists::remove);
        lists.add(s);
        s.ask(q);
        return s;
    }

    /** From now on, the results have what is in this folder, or the places themselves for {@link FileTable#NONE}. */
    public void open(int folder) {
        open = folder;
        pulse.hurry();
    }

    /** The user sees these rows now, so they have to be right. */
    public void watch(int[] rows) {
        index.see(rows);
    }

    /** The places that it looks at. */
    public List<Spot> places() {
        return index.places();
    }

    /** Why a place can't be read any more, by the id of its source. */
    public Map<String, IOException> lost() {
        return index.lost();
    }

    /** Whether there are more files than it can take. */
    public boolean isFull() {
        return table.isFull();
    }

    /** Whether to read nothing until somebody says so, because the app is in the background. */
    public void rest(boolean on) {
        index.rest(on);
        if (!on) ruler.poke();
    }

    /** Ends everything that works with this source, because it is being taken out. */
    public void leave(String source) {
        index.leave(source);
    }

    @Override
    public void close() {
        stop.stop();
        index.close();
        duplicates.close();
        pulse.end(() -> { });
        ruler.end(() -> { });
    }

    private void work() {
        boolean runs = index.runs();
        int now = table.changes() + index.wholes.changes();
        if (now != changes) {
            changes = now;
            reset();
        }
        int rows = table.rows();
        count(seen, rows);
        seen = rows;
        results = results(runs);
        changed.run();
    }

    private void reset() {
        seen = folders = 0;
        trashBytes = trashFiles = partBytes = partFiles = wholeBytes = wholeFiles = 0;
        Arrays.fill(groupBytes, 0);
        Arrays.fill(groupFiles, 0);
        bytes.clear();
        files.clear();
        largest.clear();
        closed.cut(0);
        wholes.cut(0);
    }

    private void count(int from, int to) {
        for (int row = from; row < to; ) {
            // Mostly, many rows in a row lie in the same folder. So the way up is only needed once for them.
            int folder = table.parent(row);
            long size = 0, many = 0;
            for (; row < to && table.parent(row) == folder; row++) {
                int f = table.flags(row);
                if ((f & FileTable.GONE) != 0) continue;
                if ((f & FileTable.FOLDER) != 0) {
                    if (folder != FileTable.NONE) folders++;
                    if ((f & FileTable.CLOSED) != 0) closed.add(row);
                    if ((f & FileTable.WHOLE) != 0) {
                        whole(row, f);
                        size += bytes.get(row);
                        many += files.get(row);
                    }
                    continue;
                }
                long own = (f & FileTable.LINK) != 0 ? 0 : Math.max(0, table.size(row));
                size += own;
                many++;
                bytes.set(row, own);
                files.set(row, 1);
                sort(row, f, own);
            }
            for (int f = folder; many > 0 && f != FileTable.NONE; f = table.parent(f)) {
                bytes.add(f, size);
                files.add(f, many);
            }
        }
        cut();
    }

    private void whole(int row, int flags) {
        long size = index.wholes.bytes(row), many = index.wholes.files(row);
        bytes.set(row, size);
        files.set(row, many);
        if ((flags & FileTable.TRASH) != 0) {
            trashBytes += size;
            trashFiles += many;
            return;
        }
        wholeBytes += size;
        wholeFiles += many;
        wholes.add(row);
    }

    private void sort(int row, int flags, long size) {
        if ((flags & FileTable.TRASH) != 0) {
            trashBytes += size;
            trashFiles++;
            return;
        }
        if ((flags & FileTable.PART) != 0) {
            partBytes += size;
            partFiles++;
            return;
        }
        int g = table.group(row).ordinal();
        groupBytes[g] += size;
        groupFiles[g]++;
        if (size == 0 || -size > largest.last(LARGEST)) return;
        largest.add(-size, row);
        if (largest.size() > MANY) cut();
    }

    private void cut() {
        largest.sort();
        largest.cut(LARGEST);
    }

    private Results results(boolean runs) {
        long allBytes = trashBytes + partBytes + wholeBytes, allFiles = trashFiles + partFiles + wholeFiles;
        Sum[] groups = new Sum[groupBytes.length];
        for (int i = 0; i < groups.length; i++) {
            groups[i] = new Sum(groupBytes[i], groupFiles[i]);
            allBytes += groupBytes[i];
            allFiles += groupFiles[i];
        }
        int at = open;
        while (at != FileTable.NONE && table.is(at, FileTable.GONE)) at = table.parent(at);
        return new Results(runs, new Sum(allBytes, allFiles), new Sum(trashBytes, trashFiles), new Sum(partBytes, partFiles), new Sum(wholeBytes, wholeFiles),
                folders, space, heaviest(), in(at), wholes(), groups, largest.rows(), closed.ints());
    }

    private Folder in(int folder) {
        order.clear();
        IntConsumer add = r -> order.add(-bytes.get(r), r);
        if (folder != FileTable.NONE) table.each(folder, add);
        else for (int top : index.tops()) if (!table.is(top, FileTable.GONE)) add.accept(top);
        return folder(folder);
    }

    private Folder heaviest() {
        order.clear();
        for (int top : index.tops()) {
            if (table.is(top, FileTable.GONE)) continue;
            table.each(top, r -> {
                if (!table.is(r, FileTable.FOLDER) || bytes.get(r) == 0) return;
                int heart = heart(r);
                // The trash has a place of its own.
                if (!table.is(heart, FileTable.TRASH)) order.add(-bytes.get(heart), heart);
            });
        }
        return folder(FileTable.NONE);
    }

    private Folder wholes() {
        order.clear();
        for (int row : wholes.ints()) order.add(-bytes.get(row), row);
        return folder(FileTable.NONE);
    }

    private Folder folder(int in) {
        order.sort();
        return new Folder(in, order.rows(), bytes, files);
    }

    /** The folder that the room is really lost to: the one in there that has nearly all of it, or the one in that. */
    private int heart(int folder) {
        int[] best = {folder};
        do {
            folder = best[0];
            long enough = bytes.get(folder) / 10 * 9;
            table.each(folder, r -> {
                if (table.is(r, FileTable.FOLDER) && bytes.get(r) > enough) best[0] = r;
            });
        } while (best[0] != folder);
        return folder;
    }

    /** Asks the volumes for their room. */
    private void measure() {
        long total = 0, free = 0;
        boolean known = !index.tops().isEmpty() && index.tops().size() == index.places().size();
        for (int top : index.tops()) {
            Spot s = table.spot(top);
            Space one = null;
            try {
                if (s.source.can().contains(Can.SPACE) && s.source.volume(s.path).equals(s.path)) one = s.source.space(s.path, stop);
            } catch (IOException e) {
                // It goes without.
            }
            if (one == null) known = false;
            else {
                total += one.total;
                free += one.free;
            }
        }
        Space was = space;
        if (known ? was != null && was.total == total && was.free == free : was == null) return;
        space = known ? new Space(total, free) : null;
        pulse.poke();
    }
}
