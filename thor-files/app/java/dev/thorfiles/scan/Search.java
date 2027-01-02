package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Kind;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.ops.Ops;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds files by their name and by what is in them. One walk through the places is enough for all questions: each new one
 * is answered from the {@link Index} at once, also while the walk goes on. The answer stays right when files change.
 */
public final class Search implements Closeable {
    private static final long REST = 100;
    /** Nobody looks for a text in these, and opening a hundred thousand photos takes its time. */
    private static final Set<Kind> NO_TEXT = EnumSet.of(Kind.IMAGE, Kind.VIDEO, Kind.AUDIO, Kind.ARCHIVE, Kind.APP, Kind.GAME, Kind.DISC, Kind.FONT, Kind.DATABASE);

    /** The first place in a file where the text is. */
    public static final class Find {
        /** The first line is 1. */
        public final int line;
        /** The line, or as much of it as anybody wants to read, and where the text is in it. */
        public final String text;
        public final int from, to;

        Find(int line, String text, int from, int to) {
            this.line = line;
            this.text = text;
            this.from = from;
            this.to = to;
        }

        @Override
        public String toString() {
            return line + ": " + text.substring(0, from) + "[" + text.substring(from, to) + "]" + text.substring(to);
        }
    }

    /** What was found so far. It never changes. A file or folder is known by its row, and keeps it for as long as it is there. */
    public static final class Results {
        public final Query query;
        /** What is wrong with the question, in a sentence for the user, or null. */
        public final String wrong;
        /** Whether there can be more even if nothing changes. */
        public final boolean runs;
        /** How many files and folders it knows, and in how many of the files it has to look for the text and already has. */
        public final int seen, toRead, read;
        private final int[] rows;
        private final Map<Integer, Find> finds;

        private Results(Query query, String wrong, boolean runs, int seen, int toRead, int read, int[] rows, Map<Integer, Find> finds) {
            this.query = query;
            this.wrong = wrong;
            this.runs = runs;
            this.seen = seen;
            this.toRead = toRead;
            this.read = read;
            this.rows = rows;
            this.finds = finds;
        }

        public int size() {
            return rows.length;
        }

        public int row(int i) {
            return rows[i];
        }

        /** Where the text is in this file, or null if nobody asked for one. */
        public Find find(int row) {
            return finds.get(row);
        }
    }

    /** Looks for one text in the files that fit otherwise, in the order of the results. */
    private final class Reading extends Crew<Integer> {
        /** What is known of a row: one of these, and above them which size and time the file had then. */
        private static final int OPEN = 1, WITHOUT = 2, WITH = 3, STATES = 3;

        final TextSearch text;
        final Map<Integer, Find> finds = new ConcurrentHashMap<>();
        private Column known = new Column();
        private final Set<Integer> open = new HashSet<>();
        private int[] order = {};
        private int at, read;

        Reading(String text, Reading before) {
            super("thorfiles-search", far ? Walker.FAR : Walker.HERE);
            this.text = new TextSearch(text);
            if (before == null) return;
            before.close();
            index.part(before);
            if (!this.text.contains(before.text)) return;
            // Somebody has typed on. A file without "ca" has no "cat" either.
            synchronized (before) {
                before.retry();
                known = before.known;
                before.known = null;
            }
            for (int row : before.finds.keySet()) known.set(row, 0);
        }

        /** These files fit otherwise. Returns those of them that have the text, as far as it has read them. */
        synchronized int[] ask(int[] rows) {
            order = rows;
            at = read = 0;
            int[] with = new int[finds.size()];
            int n = 0;
            for (int row : rows) {
                long k = known.get(row);
                if ((k & STATES) < WITHOUT || (k & ~STATES) != stamp(row)) continue;
                read++;
                if ((k & STATES) == WITH) with[n++] = row;
            }
            return Arrays.copyOf(with, n);
        }

        synchronized int read() {
            return read;
        }

        /** What it has begun and not ended has to begin again. */
        synchronized void retry() {
            for (int row : open) known.set(row, 0);
            open.clear();
        }

        private long stamp(int row) {
            return (table.size(row) * 0x9E3779B97F4A7C15L ^ table.time(row) << 2) & ~STATES;
        }

        @Override
        protected synchronized Integer next() {
            while (known != null && at < order.length) {
                int row = order[at++];
                long k = known.get(row), stamp = stamp(row);
                if (k != 0 && (k & ~STATES) == stamp || table.is(row, FileTable.GONE)) continue;
                known.set(row, stamp | OPEN);
                open.add(row);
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
            long mine;
            synchronized (this) {
                mine = known == null ? 0 : known.get(row);
            }
            Find f = null;
            try {
                f = text.in(held.get(table.source(row)), table.path(row), stop);
            } catch (IOException e) {
                if (isGone(e) || stop.stopped()) throw e;
                // Nobody can say what is in this one.
            }
            synchronized (this) {
                // Somebody else has it by now, for a newer text or because the file has changed.
                if (known == null || known.get(row) != mine) return Collections.emptyList();
                if (f == null) finds.remove(row);
                else finds.put(row, f);
                known.set(row, mine & ~STATES | (f == null ? WITHOUT : WITH));
                open.remove(row);
            }
            pulse.poke();
            return Collections.emptyList();
        }

        @Override
        protected void lost(Integer row, IOException why) {
            index.lost().putIfAbsent(place(row), why);
            pulse.poke();
        }

        @Override
        protected void over() {
            pulse.poke();
        }
    }

    private final Index index;
    private final FileTable table;
    private final Runnable changed;
    private final boolean far;
    private final Pulse pulse = new Pulse("thorfiles-search", REST, this::work);
    private volatile Query query = Query.ALL;
    private volatile Results results = new Results(Query.ALL, null, false, 0, 0, 0, new int[0], Collections.emptyMap());
    private volatile boolean started, anew;

    // Only on the thread of the pulse.
    private Query answered;
    private String wrong;
    private Query.Sieve sieve;
    private Ranking ranking;
    private Reading reading;
    private int seen, changes;
    private char[] one = new char[256], other = new char[256];

    /** "changed" comes after each change of the results, on a thread of its own, a few times a second at most. */
    public Search(Collection<Spot> places, Ops ops, Runnable changed) {
        index = new Index(places, false, ops, this::news);
        table = index.table;
        this.changed = changed;
        far = Walker.threads(places) == Walker.FAR;
    }

    private void news() {
        pulse.poke();
    }

    /** Whether looking through these places costs time and maybe money. Then it waits until the user really wants it. */
    public boolean isFar() {
        return far;
    }

    /** Begins to look through the places. */
    public void start() {
        if (started) return;
        started = true;
        index.start();
    }

    public boolean isStarted() {
        return started;
    }

    /** Looks at everything once more. */
    public void again() {
        if (!started) {
            start();
            return;
        }
        anew = true;
        index.again();
    }

    /** Answers this from now on. In far places, looking into files reads all of them, so that is for the user to decide. */
    public void ask(Query q) {
        query = q;
        pulse.hurry();
    }

    /** The last question. The results can still belong to the one before it. */
    public Query query() {
        return query;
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

    public boolean isThere(int row) {
        return !table.is(row, FileTable.GONE);
    }

    public FileItem item(int row) {
        return table.item(row);
    }

    public Spot spot(int row) {
        return table.spot(row);
    }

    /** The user sees these now, so they have to be right. */
    public void watch(int[] rows) {
        Set<Integer> folders = new LinkedHashSet<>();
        for (int r : rows) if (isThere(r) && table.parent(r) != FileTable.NONE) folders.add(table.parent(r));
        index.watch(folders);
    }

    /** Ends everything that works with this source, because it is being taken out. */
    public void leave(String source) {
        index.leave(source);
    }

    @Override
    public void close() {
        index.close();
        pulse.end(() -> {
            if (reading != null) reading.close();
        });
    }

    private void work() {
        Query q = query;
        if (!q.equals(answered)) begin(q);
        boolean runs = index.runs();
        int now = table.changes();
        if (now != changes) {
            changes = now;
            reset();
        }
        int rows = table.rows();
        for (; seen < rows && sieve != null; seen++) {
            // Somebody has typed another letter.
            if ((seen & 4095) == 0 && query != q) return;
            int rank = sieve.rank(seen);
            if (rank >= 0 && (reading == null || hasText(seen))) ranking.add(key(seen, rank), seen);
        }
        if (!ranking.sort(() -> query != q)) {
            reset();
            return;
        }
        int[] fits = ranking.rows();
        int read = 0, toRead = 0;
        if (reading != null) {
            if (anew) reading.retry();
            anew = false;
            toRead = fits.length;
            fits = reading.ask(fits);
            read = reading.read();
            reading.wake();
            runs |= reading.runs();
        }
        results = new Results(q, wrong, started && runs && wrong == null, rows - index.tops().size(), toRead, read, fits,
                reading == null ? Collections.emptyMap() : reading.finds);
        changed.run();
    }

    private void begin(Query q) {
        String text = TextSearch.plain(q.inside()), before = answered == null ? "" : TextSearch.plain(answered.inside());
        if (text.isEmpty() && reading != null) {
            reading.close();
            index.part(reading);
            reading = null;
        } else if (!text.equals(before)) {
            reading = new Reading(text, reading);
            index.join(reading);
        }
        answered = q;
        sieve = null;
        wrong = null;
        try {
            sieve = q.new Sieve(table);
        } catch (Expression.Bad e) {
            wrong = e.getMessage();
        }
        reset();
    }

    private void reset() {
        ranking = new Ranking(this::compare);
        seen = 0;
    }

    private boolean hasText(int row) {
        if (table.is(row, FileTable.FOLDER | FileTable.LINK) || table.size(row) == 0) return false;
        return !answered.groups().isEmpty() || !NO_TEXT.contains(table.kind(row));
    }

    /** What decides in most cases which of two rows comes first. The smallest one does. */
    private long key(int row, int rank) {
        boolean turned = answered.turned();
        long time = table.time(row), size = table.size(row);
        switch (answered.by()) {
            case NAME:
                long start = Natural.start(one, folded(row, true));
                return turned ? ~start : start;
            case TIME:
                return time < 0 ? Long.MAX_VALUE : turned ? time : -time;
            case SIZE:
                return size < 0 ? Long.MAX_VALUE : turned ? size : -size;
            case BEST:
                long newest = (1L << 48) - Math.max(0, Math.min(time, (1L << 48) - 1));
                return (turned ? -rank : rank) * (1L << 50) + (turned ? -newest : newest);
            default:
                throw new AssertionError(answered.by());
        }
    }

    private int compare(int a, int b) {
        int c = Natural.compare(one, folded(a, true), other, folded(b, false));
        if (c == 0) c = table.name(a).compareTo(table.name(b));
        if (c == 0) c = Integer.compare(a, b);
        return answered.by() == Query.By.NAME && answered.turned() ? -c : c;
    }

    private int folded(int row, boolean first) {
        char[] into = first ? one : other;
        if (into.length < table.longest()) {
            into = new char[table.longest() + 256];
            if (first) one = into;
            else other = into;
        }
        return table.folded(row, into);
    }
}
