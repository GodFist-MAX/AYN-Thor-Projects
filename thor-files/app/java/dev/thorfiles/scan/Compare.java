package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Job;
import dev.thorfiles.ops.Ops;
import dev.thorfiles.ops.Way;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntPredicate;

/**
 * Two folders side by side, each in any place: what only one of them has, and which of two files with the same name is
 * newer. The results come while it still looks, and stay right when files change.
 */
public final class Compare implements Engine {
    private static final long REST = 200;
    private static final int PIECE = 1 << 17, LARGE = 4 << 20;
    /** What is known of the content of two files: somebody reads them, they are the same, they aren't, nobody can read them. */
    private static final int READS = 1, ALIKE = 2, OTHER = 3, BAD = 4;
    /** A state and its reason share a byte. */
    private static final int STATES = 7, SHIFT = 3;

    public enum State {
        ONLY_LEFT, NEWER_LEFT,
        /** They aren't the same, and nobody can say which one is newer. */
        DIFFERENT,
        NEWER_RIGHT, ONLY_RIGHT, SAME,
        /** They have the same size, and nobody has looked into them yet. */
        OPEN,
        /** Nobody can compare them. {@link Results#why} says why. */
        UNKNOWN
    }

    private enum Why {
        NOTHING(null),
        KIND("One is a file, and the other one is a folder."),
        VAULT("This folder belongs to a vault. Its files only work together, so nothing in it is compared or copied here."),
        LEFT("The left folder can't be read."),
        RIGHT("The right folder can't be read."),
        LINK("This is a link. Compare by content to see whether it leads to the same."),
        SIZE("Nobody knows how large it is. Compare by content to see whether it is the same."),
        CLOCK("The times are as far apart as after a change of the clock. Compare by content to see whether it is the same."),
        BAD("It can't be read.");

        final String text;

        Why(String text) {
            this.text = text;
        }

        /** Whether nothing can be done about it here, whatever the user wants. */
        boolean isFinal() {
            return this == KIND || this == VAULT || this == LEFT || this == RIGHT;
        }

        /** Whether only a look into the files can say more. */
        boolean isOpen() {
            return this == LINK || this == SIZE || this == CLOCK;
        }
    }

    private static final Why[] WHYS = Why.values();
    private static final State[] ALL = State.values();

    /**
     * What is known so far, in lines: the name of a folder that is on both sides, and below it what is different in it. Then
     * comes the next folder. It never changes.
     */
    public static final class Results {
        /** Why there is nothing to compare, in words for the user, or null. */
        public final String wrong;
        /** Whether there can be more even if nothing changes. */
        public final boolean runs;
        /** Whether all of both sides is known, so that nothing that looks missing is only not seen. */
        public final boolean complete;
        /** False if one of the folders lies in the other one. Then nothing can be copied between them. */
        public final boolean apart;
        /** How much it has read so far to compare by content, and how much is left as far as it knows, in bytes of one side. */
        public final long read, left;
        private final FileTable table;
        private final Pairs pairs;
        private final byte[] states;
        /** A pair, or for a folder its number turned around. */
        private final int[] lines;
        private final int[] many;
        /** So many of the unknown ones can be compared by what is in them. */
        public final int open;
        /** How many files there are in each state, and how large they are, on the left and then on the right. */
        private final Analysis.Sum[] sums;

        private Results(Compare c, String wrong, boolean runs, boolean complete, long left, Pairs pairs, byte[] states, int[] lines, int[] many, int open, Analysis.Sum[] sums) {
            this.wrong = wrong;
            this.runs = runs;
            this.complete = complete;
            this.apart = c.apart;
            this.read = c.read.get();
            this.left = left;
            this.table = c.table;
            this.pairs = pairs;
            this.states = states;
            this.lines = lines;
            this.many = many;
            this.open = open;
            this.sums = sums;
        }

        /** How many lines there are. */
        public int size() {
            return lines.length;
        }

        /** Whether this line only says in which folder the next ones are. */
        public boolean isFolder(int line) {
            return lines[line] < 0;
        }

        private long pair(int line) {
            return lines[line] < 0 ? pairs.folder(~lines[line]) : pairs.get(lines[line]);
        }

        /** The row of what is on the left, or {@link FileTable#NONE}. */
        public int left(int line) {
            return Pairs.left(pair(line));
        }

        public int right(int line) {
            return Pairs.right(pair(line));
        }

        /** One row that stands for the line, for as long as its files are there. */
        public int id(int line) {
            return Compare.id(pair(line));
        }

        /** Null for a folder that is on both sides. */
        public State state(int line) {
            return lines[line] < 0 ? null : Compare.state(states[lines[line]]);
        }

        /** What there is to say about it, in words for the user, or null. */
        public String why(int line) {
            return lines[line] < 0 ? null : Compare.why(states[lines[line]]).text;
        }

        /** What is in a folder that is taken as a whole. Null for a file, and if nobody has looked into it. */
        public Analysis.Sum in(int row) {
            return row == FileTable.NONE ? null : pairs.sum(row);
        }

        /** Whether nobody can say that this can go: a vault is in it, or maybe one is, since nobody has looked into all of it. */
        private boolean isKept(int row) {
            return table.is(row, FileTable.FOLDER) && (pairs.sum(row) == null || pairs.hasVault(row) || pairs.hasClosed(row));
        }

        /** So many files and whole folders are in this state, whether they show or not. */
        public int count(State s) {
            return many[s.ordinal()];
        }

        /** The files with this state on one side, with all that are in whole folders. */
        public Analysis.Sum sum(State s, boolean right) {
            return sums[2 * s.ordinal() + (right ? 1 : 0)];
        }
    }

    /** What the queue has to do. */
    public static final class Plan {
        /** What to copy, each to its own place on the other side. */
        public final List<Way> ways;
        /** How many files that are, with those in whole folders. */
        public final Analysis.Sum sum;
        /** So many whole folders come on top of that, and nobody has looked how much is in them. */
        public final int folders;
        /** So many of them take the place of another file. */
        public final int replaces;
        /** Where the copies go, and what is too much there. */
        public final String to;
        public final List<String> extra;
        /** So many files and folders are different and stay as they are all the same, because nobody can compare them or because of a vault. */
        public final int kept;
        /** So many files stay as they are because only what is in them can say whether they are the same, and nobody has looked. */
        public final int open;

        private Plan(List<Way> ways, Analysis.Sum sum, int folders, int replaces, String to, List<String> extra, int kept, int open) {
            this.ways = ways;
            this.sum = sum;
            this.folders = folders;
            this.replaces = replaces;
            this.to = to;
            this.extra = extra;
            this.kept = kept;
            this.open = open;
        }
    }

    /** Pairs that somebody has to read, in this order. */
    private static final class Jobs {
        final long[] pairs;
        int at;

        Jobs(Numbers pairs) {
            this.pairs = pairs.longs();
        }
    }

    private final class Reading extends Crew<Long> {
        private final int threads;
        private final ThreadLocal<ByteBuffer[]> buffers = ThreadLocal.withInitial(() -> new ByteBuffer[]{ByteBuffer.allocate(PIECE), ByteBuffer.allocate(PIECE)});
        /** Large files that somebody reads now. */
        private final Set<Long> busy = new HashSet<>();

        Reading(int threads) {
            super("thorfiles-compare", threads);
            this.threads = threads;
        }

        /** While there can still be more small files, a few huge ones don't hold them up. */
        @Override
        protected Long next() {
            synchronized (Compare.this) {
                Long pair = next(small);
                return pair != null || walks && busy.size() >= threads - 1 ? pair : next(large);
            }
        }

        private Long next(Jobs jobs) {
            while (jobs.at < jobs.pairs.length) {
                long pair = jobs.pairs[jobs.at++];
                int l = Pairs.left(pair);
                if (known.get(l) != 0 || partners.get(l) != Pairs.right(pair) || table.is(l, FileTable.GONE)) continue;
                known.begin(l, READS);
                if (isLarge(l)) busy.add(pair);
                return pair;
            }
            return null;
        }

        @Override
        protected String place(Long pair) {
            return table.source(Pairs.left(pair)).id() + "\n" + table.source(Pairs.right(pair)).id();
        }

        @Override
        protected Collection<Long> work(Long pair, Held held, Stop stop) throws IOException {
            try {
                read(pair, held, stop);
            } finally {
                at.remove(pair);
                synchronized (Compare.this) {
                    busy.remove(pair);
                }
            }
            return Collections.emptyList();
        }

        private void read(Long pair, Held held, Stop stop) throws IOException {
            int l = Pairs.left(pair), r = Pairs.right(pair), is = BAD;
            long begun;
            synchronized (Compare.this) {
                if (known.get(l) != READS) return; // It has changed since, and is asked for again.
                begun = known.begun(l);
            }
            boolean odd = false;
            try {
                FileSource a = held.get(table.source(l)), b = held.get(table.source(r));
                String from = table.path(l), to = table.path(r);
                // What is compared have to be the files as they are known, also if somebody writes to them meanwhile.
                FileItem first = Ticks.settled(a, from, stop), second = Ticks.settled(b, to, stop);
                odd = !isAsKnown(l, first) || !isAsKnown(r, second);
                if (!odd) {
                    is = same(a, from, b, to, pair, stop) ? ALIKE : OTHER;
                    odd = !isLike(first, a.stat(from, stop)) || !isLike(second, b.stat(to, stop));
                }
            } catch (IOException e) {
                if (isGone(e) || stop.stopped()) throw e;
                odd = SourceException.kind(e) == SourceException.Kind.NOT_FOUND;
            } catch (RuntimeException e) {
                // It confuses its source, and nobody can say what is in it.
            }
            synchronized (Compare.this) {
                known.end(l, begun, odd ? BAD : is);
            }
            if (odd) doubt(l, r);
            news();
        }

        private boolean isAsKnown(int row, FileItem now) {
            return now != null && (table.size(row) < 0 || table.is(row, FileTable.LINK) || now.size == table.size(row));
        }

        private boolean isLike(FileItem before, FileItem after) {
            return after != null && after.size == before.size && after.modified == before.modified;
        }

        private boolean same(FileSource a, String from, FileSource b, String to, Long pair, Stop stop) throws IOException {
            byte[] one = buffers.get()[0].array(), other = buffers.get()[1].array();
            try (SeekableByteChannel c = a.open(from, stop); SeekableByteChannel d = b.open(to, stop)) {
                for (long done = 0; ; ) {
                    int n = fill(c, buffers.get()[0], stop), m = fill(d, buffers.get()[1], stop);
                    read.addAndGet(n);
                    if (!Arrays.equals(one, 0, n, other, 0, m)) return false;
                    if (n < PIECE) return true;
                    at.put(pair, done += n);
                    // Large files take long, and the user wants to see that it goes on.
                    if (done % LARGE == 0) pulse.poke();
                }
            }
        }

        /** Returns how much there was, which is less than it takes only at the end. */
        private int fill(SeekableByteChannel c, ByteBuffer b, Stop stop) throws IOException {
            b.clear();
            while (b.hasRemaining()) {
                stop.check();
                if (c.read(b) < 0) break;
            }
            return b.position();
        }

        /** Nobody knows which side it is. Whoever walks there finds out. */
        @Override
        protected void lost(Long pair, IOException why) {
            doubt(Pairs.left(pair), Pairs.right(pair));
            news();
        }

        private void doubt(int l, int r) {
            index.doubt(l);
            index.doubt(r);
        }

        @Override
        protected void over() {
            news();
        }
    }

    /** Where the rows of the results are, for both sides. */
    public final FileTable table;
    private final Spot left, right;
    private final boolean content, apart;
    private final Index index;
    private final Reading reading;
    private final Runnable changed;
    private final Pulse pulse = new Pulse("thorfiles-compare", REST, this::work);
    private final AtomicLong read = new AtomicLong();
    /** How far somebody has come with two files, in bytes. */
    private final Map<Long, Long> at = new ConcurrentHashMap<>();
    private volatile Set<State> wanted = EnumSet.complementOf(EnumSet.of(State.SAME, State.OPEN));
    private volatile boolean hidden = true, started, walks = true, anew;
    private volatile Results results;

    // With the lock of this object.
    /** The file on the right that belongs to one on the left. */
    private final Column partners = new Column();
    /** By the one on the left. It only holds for as long as both stay the same. */
    private final Known known;
    private Jobs small = new Jobs(new Numbers()), large = small;

    // Only on the thread of the pulse.
    private final Pairs.Maker maker;
    private Pairs pairs;
    private String same;
    private boolean paired, wasHidden;
    private int seen, changes;
    private final Times times;
    /** How each side keeps its times, and whether a later one says something there. */
    private final int[] clocks = new int[2];
    private final boolean[] keeps = new boolean[2];

    /**
     * With "deep", everything in the folders counts, otherwise only the files right in them. With "content", it reads files of
     * the same size, otherwise their times decide. "changed" comes after each change of the results, on a thread of its
     * own, a few times a second at most.
     */
    public Compare(Spot left, Spot right, boolean deep, boolean content, Ops ops, Runnable changed) {
        this.left = left;
        this.right = right;
        this.content = content;
        this.changed = changed;
        apart = !left.source.id().equals(right.source.id()) || !FilePath.isIn(left.path, right.path) && !FilePath.isIn(right.path, left.path);
        Set<Index.With> with = EnumSet.of(Index.With.WHOLES, Index.With.TWICE);
        if (!deep) with.add(Index.With.TOP);
        index = new Index(Arrays.asList(left, right), with, ops, this::news);
        table = index.table;
        times = new Times(table);
        maker = new Pairs.Maker(table, index.wholes);
        known = new Known(l -> (Known.stamp(table, l) * 31 + partners.get(l)) * 31 + Known.stamp(table, (int) partners.get(l)));
        reading = new Reading(Walker.threads(index.places()));
        index.join(reading);
        pairs = maker.make(FileTable.NONE, FileTable.NONE, true);
        results = new Results(this, null, true, false, 0, pairs, new byte[0], new int[0], new int[ALL.length], 0, sums(new long[4 * ALL.length]));
    }

    private void news() {
        if (started) pulse.poke();
    }

    /** Begins to look through both folders. */
    public void start() {
        if (started) return;
        started = true;
        index.start();
    }

    public boolean isStarted() {
        return started;
    }

    /** Looks at everything once more, also into the files. */
    public void again() {
        if (!started) {
            start();
            return;
        }
        anew = true;
        index.again();
    }

    /** Only these show from now on. At first it is what isn't the same. */
    public void show(Set<State> states) {
        wanted = EnumSet.copyOf(states);
        pulse.hurry();
    }

    /** Whether hidden files count. They do until somebody says something else. */
    public void hidden(boolean too) {
        hidden = too;
        pulse.hurry();
    }

    public Results results() {
        return results;
    }

    /** Why a place can't be read any more, by the id of its source. */
    public Map<String, IOException> lost() {
        return index.lost();
    }

    /** Whether there are more files than it can take. */
    public boolean isFull() {
        return table.isFull();
    }

    /** Whether the times of one side say nothing about when a file was made, because a copy gets a new one there. */
    public static boolean losesTimes(FileSource s) {
        return s.can().contains(Can.WRITE) && !s.can().contains(Can.SET_TIME);
    }

    /** The user sees these lines now, so they have to be right. */
    public void watch(Results r, int from, int to) {
        Numbers rows = new Numbers();
        for (int i = from; i < to; i++) {
            if (r.left(i) != FileTable.NONE) rows.add(r.left(i));
            if (r.right(i) != FileTable.NONE) rows.add(r.right(i));
        }
        index.see(rows.ints());
    }

    @Override
    public void rest(boolean on) {
        index.rest(on);
    }

    @Override
    public void leave(String source) {
        index.leave(source);
    }

    @Override
    public void close() {
        index.close();
        reading.close();
        times.close();
        pulse.end(() -> { });
    }

    private void work() {
        if (!started) return;
        walks = index.runs();
        int l = top(left), r = top(right);
        String wrong = wrong(l, r);
        boolean any = wrong == null && l != FileTable.NONE && r != FileTable.NONE;
        pair(l, r, any);
        times.begin();
        for (int side = 0; side < 2 && any; side++) clocks[side] = times.place(side == 0 ? l : r);
        byte[] states = states();
        long toRead = ask(states);
        reading.wake();
        results = results(wrong, walks || reading.runs(), states, toRead);
        changed.run();
    }

    private int top(Spot s) {
        for (int t : index.tops()) if (table.source(t).id().equals(s.source.id()) && table.name(t).equals(s.path)) return t;
        return FileTable.NONE;
    }

    /** What makes it useless to compare them. */
    private String wrong(int l, int r) {
        if (same == null) same = RealFile.number(left.source, left.path) == RealFile.number(right.source, right.path) ? "Both sides are the same folder." : "";
        if (!same.isEmpty()) return same;
        for (int side = 0; side < 2; side++) {
            int top = side == 0 ? l : r;
            String name = side == 0 ? "The left folder" : "The right folder";
            if (top == FileTable.NONE || table.is(top, FileTable.GONE)) continue;
            if (table.is(top, FileTable.WHOLE)) return name + " belongs to a vault. Its files only work together, so they can't be compared one by one.";
            if (table.is(top, FileTable.CLOSED)) return name + (index.isMissing(top) ? " isn't there." : " can't be read.");
        }
        return null;
    }

    private void pair(int l, int r, boolean any) {
        int now = table.changes() + index.wholes.changes(), rows = table.rows();
        boolean all = hidden;
        if (any == paired && rows == seen && now == changes && all == wasHidden) return;
        paired = any;
        seen = rows;
        changes = now;
        wasHidden = all;
        pairs = maker.make(any ? l : FileTable.NONE, any ? r : FileTable.NONE, all);
        for (int side = 0; side < 2 && any; side++) keeps[side] = !losesTimes(table.source(side == 0 ? l : r));
        for (int i = 0; i < pairs.size(); ) {
            synchronized (this) {
                for (int end = Math.min(pairs.size(), i + 4096); i < end; i++) {
                    long p = pairs.get(i);
                    if (Pairs.left(p) != FileTable.NONE && Pairs.right(p) != FileTable.NONE) partners.set(Pairs.left(p), Pairs.right(p));
                }
            }
        }
    }

    private byte[] states() {
        boolean again = anew;
        if (again) {
            anew = false;
            synchronized (this) {
                known.retry();
            }
        }
        byte[] states = new byte[pairs.size()];
        for (int i = 0; i < states.length; ) {
            synchronized (this) {
                for (int end = Math.min(states.length, i + 4096); i < end; i++) {
                    int l = Pairs.left(pairs.get(i)), r = Pairs.right(pairs.get(i));
                    // Nobody hears of it when the file behind a link changes.
                    if (again && l != FileTable.NONE && r != FileTable.NONE && (known.get(l) == BAD || ((table.flags(l) | table.flags(r)) & FileTable.LINK) != 0)) known.forget(l);
                    states[i] = (byte) compare(l, r);
                }
            }
        }
        return states;
    }

    private static int with(State s, Why why) {
        return why.ordinal() << SHIFT | s.ordinal();
    }

    private static State state(byte b) {
        return ALL[b & STATES];
    }

    private static Why why(byte b) {
        return WHYS[b >> SHIFT];
    }

    private static int id(long pair) {
        return Pairs.left(pair) != FileTable.NONE ? Pairs.left(pair) : Pairs.right(pair);
    }

    private int compare(int l, int r) {
        if (l == FileTable.NONE) return table.is(r, FileTable.CLOSED) ? with(State.UNKNOWN, Why.RIGHT) : State.ONLY_RIGHT.ordinal();
        if (r == FileTable.NONE) return table.is(l, FileTable.CLOSED) ? with(State.UNKNOWN, Why.LEFT) : State.ONLY_LEFT.ordinal();
        int f = table.flags(l), g = table.flags(r);
        if (((f ^ g) & FileTable.FOLDER) != 0) return with(State.DIFFERENT, Why.KIND);
        if ((f & FileTable.FOLDER) != 0) return folders(l, f, r, g);
        long a = table.size(l), b = table.size(r);
        boolean link = ((f | g) & FileTable.LINK) != 0, sized = !link && a >= 0 && b >= 0;
        if (sized && a != b) return newer(l, r, State.DIFFERENT);
        if (!content) return sized ? newer(l, r, State.SAME) : with(State.UNKNOWN, link ? Why.LINK : Why.SIZE);
        if (a == 0 && sized) return State.SAME.ordinal();
        switch (known.get(l)) {
            case ALIKE:
                return State.SAME.ordinal();
            case OTHER:
                return newer(l, r, State.DIFFERENT);
            case BAD:
                return with(State.UNKNOWN, Why.BAD);
            default:
                return State.OPEN.ordinal();
        }
    }

    /** Folders that are on both sides, and that nobody goes into. */
    private int folders(int l, int f, int r, int g) {
        if (((f | g) & FileTable.CLOSED) != 0) return with(State.UNKNOWN, (f & FileTable.CLOSED) != 0 ? Why.LEFT : Why.RIGHT);
        Analysis.Sum a = pairs.sum(l), b = pairs.sum(r);
        boolean other = ((f ^ g) & FileTable.WHOLE) != 0 || a == null || b == null || a.bytes != b.bytes || a.files != b.files;
        return with(other && !index.wholes.runs() ? State.DIFFERENT : State.UNKNOWN, Why.VAULT);
    }

    /**
     * Where a place can't set times, a copy has the time when it was made. So there, a later time says nothing. But a later
     * one on the other side still means that somebody has changed that file since.
     */
    private int newer(int l, int r, State otherwise) {
        long a = table.time(l), b = table.time(r);
        Times.Same same = times.same(clocks[0], a, clocks[1], b);
        if (same == Times.Same.YES || !keeps[a > b ? 0 : 1]) return otherwise.ordinal();
        // A saved game always has the same size. So if nobody has looked into it, it must not count as the same.
        if (same == Times.Same.MAYBE) return otherwise == State.SAME ? with(State.UNKNOWN, Why.CLOCK) : otherwise.ordinal();
        return (a > b ? State.NEWER_LEFT : State.NEWER_RIGHT).ordinal();
    }

    private boolean isLarge(int row) {
        return table.size(row) > LARGE;
    }

    /** Says what has to be read, and returns how much that is. */
    private long ask(byte[] states) {
        if (!content) return 0;
        Numbers few = new Numbers(), many = new Numbers();
        long left = 0;
        for (int i = 0; i < states.length; i++) {
            if (state(states[i]) != State.OPEN) continue;
            int l = Pairs.left(pairs.get(i));
            (isLarge(l) ? many : few).add(pairs.get(i));
            left += Math.max(0, table.size(l));
        }
        for (long done : at.values()) left -= done;
        synchronized (this) {
            small = new Jobs(few);
            large = new Jobs(many);
        }
        return Math.max(0, left);
    }

    private Results results(String wrong, boolean runs, byte[] states, long toRead) {
        boolean[] shows = new boolean[ALL.length];
        for (State s : wanted) shows[s.ordinal()] = true;
        int[] many = new int[ALL.length];
        int open = 0;
        long[] sums = new long[4 * ALL.length];
        Numbers lines = new Numbers();
        for (int f = 0; f < pairs.folders(); f++) {
            boolean named = false;
            for (int i = pairs.start(f); i < pairs.start(f + 1); i++) {
                int s = states[i] & STATES;
                long p = pairs.get(i);
                many[s]++;
                if (why(states[i]).isOpen()) open++;
                add(sums, 4 * s, Pairs.left(p));
                add(sums, 4 * s + 2, Pairs.right(p));
                if (!shows[s]) continue;
                if (!named) lines.add(~f);
                named = true;
                lines.add(i);
            }
        }
        boolean complete = paired && !runs && many[State.OPEN.ordinal()] == 0 && index.lost().isEmpty() && !table.isFull();
        return new Results(this, wrong, wrong == null && runs, complete, runs ? toRead : 0, pairs, states, lines.ints(), many, open, sums(sums));
    }

    private void add(long[] sums, int at, int row) {
        if (row == FileTable.NONE) return;
        Analysis.Sum in = pairs.sum(row);
        boolean folder = table.is(row, FileTable.FOLDER);
        sums[at] += in != null ? in.bytes : Math.max(0, table.size(row));
        sums[at + 1] += in != null ? in.files : folder ? 0 : 1;
    }

    private static Analysis.Sum[] sums(long[] from) {
        Analysis.Sum[] all = new Analysis.Sum[from.length / 2];
        for (int i = 0; i < all.length; i++) all[i] = new Analysis.Sum(from[2 * i], from[2 * i + 1]);
        return all;
    }

    /**
     * Copies to the right or to the left: what is missing or older there, out of all that shows. Or exactly what was chosen,
     * by {@link Results#id}, also if it is older. Takes a while with many files, so it isn't for the main thread.
     */
    public Plan copy(Results r, boolean toRight, IntPredicate chosen) {
        State only = toRight ? State.ONLY_LEFT : State.ONLY_RIGHT, newer = toRight ? State.NEWER_LEFT : State.NEWER_RIGHT;
        Planner p = new Planner(r, toRight);
        for (int line : r.lines) {
            if (line < 0) continue;
            State s = state(r.states[line]);
            if (chosen == null ? s == only || s == newer : s != State.SAME && chosen.test(id(r.pairs.get(line)))) p.copy(line);
        }
        return p.plan();
    }

    /**
     * Makes one side like the other. What is too much there is for the trash, except for folders with a vault in them. All
     * that is known counts, whether it shows or not, so it only makes sense once that is {@link Results#complete}.
     */
    public Plan mirror(Results r, boolean toRight) {
        Planner p = new Planner(r, toRight);
        State extra = toRight ? State.ONLY_RIGHT : State.ONLY_LEFT;
        for (int i = 0; i < r.pairs.size(); i++) {
            State s = state(r.states[i]);
            if (s == extra) p.drop(i);
            else if (s == State.OPEN || why(r.states[i]).isOpen()) p.open++;
            else if (s == State.UNKNOWN) p.kept++;
            else if (s != State.SAME) p.copy(i);
        }
        return p.plan();
    }

    private final class Planner {
        private final Results r;
        private final boolean toRight;
        private final List<Way> ways = new ArrayList<>();
        private final List<String> extra = new ArrayList<>();
        private long bytes, files;
        private int folders, replaces, kept, open;

        Planner(Results r, boolean toRight) {
            this.r = r;
            this.toRight = toRight;
        }

        private int from(long pair) {
            return toRight ? Pairs.left(pair) : Pairs.right(pair);
        }

        private int to(long pair) {
            return toRight ? Pairs.right(pair) : Pairs.left(pair);
        }

        void copy(int i) {
            int from = from(r.pairs.get(i)), to = to(r.pairs.get(i));
            if (from == FileTable.NONE || table.is(from, FileTable.GONE)) return;
            if (why(r.states[i]).isFinal()) {
                kept++;
                return;
            }
            String target = to != FileTable.NONE ? table.path(to) : FilePath.join(table.path(to(r.pairs.folder(r.pairs.folderOf(i)))), table.name(from));
            ways.add(Way.of(table.source(from).id(), table.path(from)).to((toRight ? right : left).source.id(), target));
            if (to != FileTable.NONE) replaces++;
            Analysis.Sum in = r.in(from);
            if (in == null && table.is(from, FileTable.FOLDER)) {
                folders++;
                return;
            }
            bytes += in != null ? in.bytes : Math.max(0, table.size(from));
            files += in != null ? in.files : 1;
        }

        void drop(int i) {
            int row = to(r.pairs.get(i));
            if (table.is(row, FileTable.GONE)) return;
            if (r.isKept(row)) kept++;
            else extra.add(table.path(row));
        }

        Plan plan() {
            return new Plan(ways, new Analysis.Sum(bytes, files), folders, replaces, (toRight ? right : left).source.id(), extra, kept, open);
        }
    }

    /**
     * Has the queue do it. What is too much only goes into the trash once everything was copied, so a copy that fails costs
     * nothing. If that is why it stays, "kept" says so, on any thread.
     */
    public static void go(Ops ops, Plan p, Runnable kept) {
        if (p.ways.isEmpty()) {
            if (!p.extra.isEmpty()) ops.trash(p.to, p.extra);
            return;
        }
        Job copy = ops.transfer(Job.Kind.COPY, p.ways);
        if (!p.extra.isEmpty()) new Then(ops, copy, p, kept).begin();
    }

    /** Waits for the end of the copy. */
    private static final class Then implements Ops.Listener {
        private final Ops ops;
        private final Job copy;
        private final Plan plan;
        private final Runnable kept;
        private final AtomicBoolean over = new AtomicBoolean();
        private Closeable ear;

        Then(Ops ops, Job copy, Plan plan, Runnable kept) {
            this.ops = ops;
            this.copy = copy;
            this.plan = plan;
            this.kept = kept;
        }

        synchronized void begin() {
            ear = ops.listen(this);
            job(copy); // It can be over already.
        }

        @Override
        public void job(Job job) {
            if (job != copy || !copy.state().ended() || over.getAndSet(true)) return;
            synchronized (this) {
                try {
                    ear.close();
                } catch (IOException e) {
                    throw new AssertionError(e); // It only leaves a list.
                }
            }
            if (copy.state() == Job.State.DONE && copy.failed() == 0) ops.trash(plan.to, plan.extra);
            else kept.run();
        }
    }
}
