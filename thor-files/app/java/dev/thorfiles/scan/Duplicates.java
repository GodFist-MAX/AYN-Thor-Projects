package dev.thorfiles.scan;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Finds files with the same content, whatever they are called. Only files of the same size are read: first a little of
 * each at the start, in the middle and at the end, and then the whole of those that are still alike. The largest ones
 * come first, because they matter most. Nothing is read twice unless it has changed.
 */
public final class Duplicates {
    private static final long REST = 250, NEWS = 1 << 25;
    /** Times that are closer than that are in the order of the names. */
    private static final long STEP = 2000;
    private static final int END = 1 << 14, SMALL = 3 * END, PIECE = 1 << 18;
    /** What is known of a file: somebody looks at its ends; they are known; somebody reads all of it; all is known; nobody can read it. */
    private static final int LOOKS = 1, ENDS = 2, READS = 3, WHOLE = 4, BAD = 5;

    /** Groups of files that are the same, those first that take up the most room for nothing. It never changes. */
    public static final class Results {
        /** Whether there can be more even if nothing changes. */
        public final boolean runs;
        /** How much it has read so far, and how much is left as far as it knows, in bytes. */
        public final long read, left;
        /** How many files could go so that one of each group stays, and how much room that makes. */
        public final int extra;
        public final long gain;
        /** So many files have the size of another one, but can't be read. */
        public final int unread;
        /** Where each group starts, and where the last one ends. */
        private final int[] starts, rows;
        /** In each group, how far its oldest file is from its first one. */
        private final int[] oldest;
        private final long[] sizes, times;

        private Results(boolean runs, long read, long left, int extra, long gain, int unread, int[] starts, int[] rows, int[] oldest, long[] sizes, long[] times) {
            this.runs = runs;
            this.read = read;
            this.left = left;
            this.extra = extra;
            this.gain = gain;
            this.unread = unread;
            this.starts = starts;
            this.rows = rows;
            this.oldest = oldest;
            this.sizes = sizes;
            this.times = times;
        }

        private Results with(boolean runs, long read, long left) {
            return new Results(runs, read, left, extra, gain, unread, starts, rows, oldest, sizes, times);
        }

        public int groups() {
            return sizes.length;
        }

        /** How large each file of the group is. */
        public long size(int group) {
            return sizes[group];
        }

        /**
         * The place of its first file, which is the newest one, or with the same time the one that looks most like the
         * original. Its last one comes right before the start of the next group.
         */
        public int start(int group) {
            return starts[group];
        }

        /** So many files are in all groups together. */
        public int files() {
            return rows.length;
        }

        public int row(int file) {
            return rows[file];
        }

        /** When it was changed last, as it was when it was compared. */
        public long time(int file) {
            return times[file];
        }

        /** The place of the oldest file of a group, or with the same time of the one that looks most like the original. */
        int oldest(int group) {
            return starts[group] + oldest[group];
        }

        public int group(int file) {
            int at = Arrays.binarySearch(starts, file);
            return at < 0 ? -at - 2 : at;
        }
    }

    /** Files that somebody has to read, in this order. */
    private static final class Jobs {
        final int[] rows;
        int at;

        Jobs(Numbers rows) {
            this.rows = rows.ints();
        }
    }

    private final class Reading extends Crew<Integer> {
        private final int threads;
        private final ThreadLocal<ByteBuffer> buffers = ThreadLocal.withInitial(() -> ByteBuffer.allocate(PIECE));
        /** Files that somebody reads as a whole now. */
        private final Set<Integer> large = new HashSet<>();

        Reading(int threads) {
            super("thorfiles-copies", threads, true);
            this.threads = threads;
        }

        /** One thread only does what is quick, so that a few huge files don't hold up all others. */
        @Override
        protected Integer next() {
            synchronized (Duplicates.this) {
                Integer row = large.size() < threads - 1 ? next(wholes, ENDS, READS) : null;
                return row != null ? row : next(ends, 0, LOOKS);
            }
        }

        private Integer next(Jobs jobs, int from, int to) {
            while (jobs.at < jobs.rows.length) {
                int row = jobs.rows[jobs.at++];
                if (known.get(row) != from || table.is(row, FileTable.GONE)) continue;
                known.begin(row, to);
                if (to == READS) large.add(row);
                return row;
            }
            return null;
        }

        @Override
        protected String place(Integer row) {
            return table.source(row).id();
        }

        @Override
        protected Collection<Integer> work(Integer row, Held held, Stop stop) throws IOException {
            try {
                read(row, held, stop);
            } finally {
                at.remove(row);
                synchronized (Duplicates.this) {
                    large.remove(row);
                }
            }
            return Collections.emptyList();
        }

        private void read(Integer row, Held held, Stop stop) throws IOException {
            long begun, size = table.size(row);
            int is;
            synchronized (Duplicates.this) {
                begun = known.begun(row);
                is = known.get(row);
            }
            if (is == 0) return; // It has changed since, and is asked for again.
            boolean all = is == READS || size <= SMALL, odd = false;
            ByteBuffer sum = null;
            long time = 0, real = 0;
            try {
                FileSource s = held.get(table.source(row));
                String path = table.path(row);
                // What is compared has to be the file as it is known, also if somebody writes to it meanwhile.
                FileItem before = all ? Ticks.settled(s, path, stop) : null;
                if (!all || before != null && before.size == size) sum = sum(s, path, row, size, all, stop);
                if (all && sum != null) {
                    FileItem after = s.stat(path, stop);
                    if (after == null || after.size != size || after.modified != before.modified) sum = null;
                    else real = RealFile.number(s, path);
                    time = before.modified;
                }
                odd = sum == null;
            } catch (IOException e) {
                if (isGone(e) || stop.stopped()) throw e;
                odd = SourceException.kind(e) == SourceException.Kind.NOT_FOUND;
            } catch (RuntimeException e) {
                // It confuses its source, and nobody can say what is in it.
            }
            synchronized (Duplicates.this) {
                if (known.end(row, begun, sum == null ? BAD : all ? WHOLE : ENDS) && sum != null) {
                    if (is != READS) first.set(row, sum.getLong(0));
                    if (all) {
                        one.set(row, sum.getLong(0));
                        other.set(row, sum.getLong(8));
                        times.set(row, time);
                        reals.set(row, real);
                    }
                }
            }
            if (odd) index.doubt(row);
            news();
        }

        /** What is in the file, as a number of 32 bytes. Null if it isn't as long as it should be. */
        private ByteBuffer sum(FileSource s, String path, int row, long size, boolean all, Stop stop) throws IOException {
            MessageDigest sha = RealFile.sha();
            ByteBuffer b = buffers.get();
            try (SeekableByteChannel c = s.open(path, stop)) {
                for (long done = 0; all && done < size; ) {
                    if (!fill(c, b, Math.min(PIECE, size - done), stop)) return null;
                    done += b.remaining();
                    sha.update(b);
                    at.put(row, done);
                }
                for (int i = 0; !all && i < 3; i++) {
                    c.position((size - END) / 2 * i);
                    if (!fill(c, b, END, stop)) return null;
                    sha.update(b);
                }
            }
            return ByteBuffer.wrap(sha.digest());
        }

        private boolean fill(SeekableByteChannel c, ByteBuffer b, long many, Stop stop) throws IOException {
            b.clear().limit((int) many);
            while (b.hasRemaining()) {
                stop.check();
                int n = c.read(b);
                if (n < 0) return false;
                // Large files take long, and the user wants to see that it goes on.
                if ((read.addAndGet(n) & NEWS - 1) < n) pulse.poke();
            }
            b.flip();
            return true;
        }

        @Override
        protected void lost(Integer row, IOException why) {
            index.lost().putIfAbsent(place(row), why);
            news();
        }

        @Override
        protected void over() {
            news();
        }
    }

    private final Index index;
    private final FileTable table;
    private final Runnable changed;
    private final Reading reading;
    private final Pulse pulse = new Pulse("thorfiles-copies", REST, this::work);
    private final AtomicLong read = new AtomicLong();
    /** How far somebody has come with a file, in bytes. */
    private final Map<Integer, Long> at = new ConcurrentHashMap<>();
    private volatile boolean started, stale = true, anew, hidden;
    private volatile Results results = new Results(true, 0, 0, 0, 0, 0, new int[1], new int[0], new int[0], new long[0], new long[0]);

    // With the lock of this object.
    private final Known known;
    /** What the ends of a file are like, and then all of it, in two parts. */
    private final Column first = new Column(), one = new Column(), other = new Column();
    /** When the file was changed last, and which one it really is. */
    private final Column times = new Column(), reals = new Column();
    private Jobs ends = new Jobs(new Numbers()), wholes = ends;

    // Only on the thread of the pulse.
    private final Times clocks;
    private final ByName names;
    private final Ranking order = new Ranking(Integer::compare), alike = new Ranking(Integer::compare), same = new Ranking(this::real), copies;
    private boolean walked, wasHidden;
    private int seen, changes;
    /** What is left to read for all that it knows, without what has been read of files that somebody is at. */
    private long left;

    Duplicates(Index index, Runnable changed) {
        this.index = index;
        table = index.table;
        this.changed = changed;
        known = new Known(table);
        clocks = new Times(table);
        names = new ByName(table);
        copies = new Ranking(names::original);
        int threads = Walker.threads(index.places());
        reading = new Reading(threads == Walker.FAR ? threads : threads + 1);
        index.join(reading);
    }

    /** There is something new in the index, or somebody has read something. */
    void news() {
        stale = true;
        if (started) pulse.poke();
    }

    /** Begins as soon as everything is there. It reads a lot. */
    public void start() {
        started = true;
        pulse.hurry();
    }

    public boolean isStarted() {
        return started;
    }

    /** Whether hidden files count as well. */
    public void hidden(boolean too) {
        hidden = too;
        stale = true;
        pulse.hurry();
    }

    public boolean hidden() {
        return hidden;
    }

    void again() {
        anew = true;
        news();
    }

    public Results results() {
        return results;
    }

    void close() {
        reading.close();
        clocks.close();
        pulse.end(() -> { });
    }

    private void work() {
        boolean walks = index.runs();
        if (!started || !walked && walks) return;
        walked = true;
        Results now = results;
        if (stale) {
            stale = false;
            sort();
            clocks.begin();
            Look look = new Look();
            look.all();
            synchronized (this) {
                ends = new Jobs(look.ends);
                wholes = new Jobs(look.wholes);
            }
            now = look.results();
            left = look.left;
            reading.wake();
        }
        boolean runs = walks || reading.runs();
        long left = this.left;
        for (long done : at.values()) left -= done;
        results = now.with(runs, read.get(), runs ? Math.max(0, left) : 0);
        changed.run();
    }

    /** All files that count, the largest ones first. */
    private void sort() {
        if (anew) {
            anew = false;
            synchronized (this) {
                known.retry();
                for (int row = 0; row < seen; row++) if (known.get(row) == BAD) known.forget(row);
            }
        }
        int now = table.changes();
        boolean all = hidden;
        if (now != changes || all != wasHidden) {
            changes = now;
            wasHidden = all;
            order.clear();
            seen = 0;
        }
        int never = FileTable.FOLDER | FileTable.LINK | FileTable.GONE | FileTable.TRASH | FileTable.PART | (all ? 0 : FileTable.HIDDEN);
        for (int rows = table.rows(); seen < rows; seen++) {
            long size = table.size(seen);
            if (!table.is(seen, never) && size > 0) order.add(-size, seen);
        }
        order.sort();
    }

    private int real(int a, int b) {
        int c = Long.compare(reals.get(a), reals.get(b));
        return c != 0 ? c : Integer.compare(a, b);
    }

    private static int end(Ranking r, int from) {
        int end = from + 1;
        while (end < r.size() && r.key(end) == r.key(from)) end++;
        return end;
    }

    /** One look at everything that is known by now: which files are the same, and which ones have to be read to know more. */
    private final class Look {
        final Numbers ends = new Numbers(), wholes = new Numbers();
        /** The groups: how large their files are, where they start, how far it is to the oldest one, and what is in them. */
        private final Numbers sizes = new Numbers(), starts = new Numbers(), oldest = new Numbers(), rows = new Numbers();
        long left;
        private int unread;

        void all() {
            for (int i = 0, end; i < order.size(); i = end) {
                end = end(order, i);
                if (end - i > 1) size(i, end, -order.key(i));
            }
        }

        private void size(int from, int to, long size) {
            long few = Math.min(size, SMALL);
            alike.clear();
            same.clear();
            synchronized (Duplicates.this) {
                for (int i = from; i < to; i++) {
                    int row = order.row(i), is = known.get(row);
                    if (is == BAD) unread++;
                    else if (is >= ENDS) alike.add(first.get(row), row);
                    else left += few;
                    if (is == 0) ends.add(row);
                }
            }
            alike.sort();
            synchronized (Duplicates.this) {
                for (int i = 0, end; i < alike.size(); i = end) {
                    end = end(alike, i);
                    for (int k = i; k < end && end - i > 1; k++) {
                        int row = alike.row(k), is = known.get(row);
                        if (is == WHOLE) same.add(one.get(row), row);
                        else left += size;
                        if (is == ENDS) wholes.add(row);
                    }
                }
            }
            same.sort();
            for (int i = 0, end; i < same.size(); i = end) {
                end = end(same, i);
                group(i, end, size);
            }
        }

        private void group(int from, int to, long size) {
            copies.clear();
            for (int i = from; i < to; i++) {
                int row = same.row(i);
                // Another name for the same file is no copy of it.
                if (i > from && reals.get(row) == reals.get(same.row(i - 1)) || other.get(row) != other.get(same.row(from))) continue;
                copies.add(-(times.get(row) / STEP), row);
            }
            if (copies.size() < 2) return;
            copies.sort();
            int last = copies.size() - 1;
            while (last > 0 && times.get(copies.row(last)) < 0) last--;
            int first = original(0), old = original(last);
            sizes.add(size);
            starts.add(rows.size());
            oldest.add(old == first ? 0 : old < first ? old + 1 : old);
            rows.add(copies.row(first));
            for (int i = 0; i < copies.size(); i++) if (i != first) rows.add(copies.row(i));
        }

        /** Of all that can be from the same moment as this one, the one that looks most like the original. */
        private int original(int of) {
            long time = times.get(copies.row(of));
            int place = clocks.place(copies.row(of)), best = of;
            for (int i = 0; i < copies.size(); i++) {
                int row = copies.row(i);
                long other = times.get(row);
                if (i == of || other < 0 != time < 0 || clocks.same(place, time, clocks.place(row), other) == Times.Same.NO) continue;
                if (names.original(row, copies.row(best)) < 0) best = i;
            }
            return best;
        }

        Results results() {
            int n = sizes.size();
            starts.add(rows.size());
            Ranking most = new Ranking(Integer::compare);
            for (int g = 0; g < n; g++) most.add(-sizes.get(g) * (starts.get(g + 1) - starts.get(g) - 1), g);
            most.sort();
            int[] start = new int[n + 1], row = new int[rows.size()], old = new int[n];
            long[] size = new long[n], time = new long[row.length];
            long gain = 0;
            int to = 0;
            for (int i = 0; i < n; i++) {
                int g = most.row(i);
                gain -= most.key(i);
                size[i] = sizes.get(g);
                start[i] = to;
                old[i] = (int) oldest.get(g);
                for (int k = (int) starts.get(g); k < starts.get(g + 1); k++, to++) {
                    row[to] = (int) rows.get(k);
                    time[to] = times.get(row[to]);
                }
            }
            start[n] = to;
            return new Results(true, 0, 0, to - n, gain, unread, start, row, old, size, time);
        }
    }
}
