package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * One compressed stream that any number of readers can read from any position. Unpacking runs only forward, so it
 * remembers places on the way, and a reader starts at the last one before the place it wants.
 */
final class Packed implements Closeable {
    private static final int SKIP = 64 << 10;
    /** All of them, for when memory runs out. */
    private static final Set<Packed> ALL = Collections.newSetFromMap(new WeakHashMap<>());

    private final Decoder.Codec codec;
    private final int budget;
    /** Places to start from, in their order, and about how much memory they take. */
    private final List<Decoder.Mark> marks = new ArrayList<>();
    private long cost, gap;
    /** Decoders that nobody uses right now. The next file often starts where the last one ended. */
    private final ArrayDeque<Idle> idle = new ArrayDeque<>();
    private final int mostIdle;
    private boolean closed;
    /** How fast it unpacks, in bytes per second, or 0 if it isn't known yet. */
    private volatile double speed;
    /** The size of everything that comes out, once somebody has come to the end, or -1. */
    private volatile long length = -1;
    /** How many packed bytes the one who got the furthest has taken. */
    private volatile long taken;
    /** Up to here, checksums have vouched for everything. */
    private long sure;
    private volatile boolean damaged;

    private static final class Idle {
        final Decoder decoder;
        final Relay stop;

        Idle(Decoder decoder, Relay stop) {
            this.decoder = decoder;
            this.stop = stop;
        }
    }

    /**
     * Told how far a long way to a place is, in unpacked bytes, and for how many nanoseconds it has been going on. All is
     * -1 if the way goes to an end that nobody knows. When it's over, however it ends, both numbers are the same.
     */
    interface Way {
        void on(long done, long all, long time);
    }

    /**
     * The marks take about as much memory as the budget says, at most. Idle decoders keep the archive open, so whoever
     * allows any has to close this.
     */
    Packed(Decoder.Codec codec, int budget, int mostIdle) {
        this.codec = codec;
        this.budget = budget;
        this.mostIdle = mostIdle;
        gap = codec.gap();
        synchronized (ALL) {
            ALL.add(this);
        }
    }

    /** Lets go of everything that only makes the next look faster. */
    static void free() {
        List<Packed> all;
        synchronized (ALL) {
            all = new ArrayList<>(ALL);
        }
        for (Packed p : all) {
            List<Idle> idle;
            synchronized (p) {
                idle = new ArrayList<>(p.idle);
                p.idle.clear();
                if (!p.marks.isEmpty()) p.thin();
            }
            for (Idle i : idle) {
                try {
                    i.decoder.close();
                } catch (IOException ignored) {
                    // Nobody reads from it any more.
                }
            }
        }
    }

    /** The size of everything that comes out if the format says it or somebody has come to the end, else -1. */
    long size(Stop stop) throws IOException {
        if (length < 0) length = codec.size(stop);
        return length;
    }

    /** The same, but goes to the end for it. Still -1 if that takes more than these nanoseconds; the next call goes on from there. */
    long measure(Stop stop, Way way, long most) throws IOException {
        if (size(stop) >= 0) return length;
        try (Reader in = reader(stop, way)) {
            in.toEnd(most);
        }
        return length;
    }

    /** How many packed bytes were read, as far as anybody has come. */
    long taken() {
        return taken;
    }

    double speed() {
        return speed;
    }

    /** Whether something in the stream is wrong. One that is only cut off is right up to there. */
    boolean damaged() {
        return damaged;
    }

    /** Whether checksums have vouched for everything before this place. */
    synchronized boolean sure(long to) {
        return to <= sure;
    }

    private synchronized void sure(Decoder.Sure s) {
        if (s != null && s.from >= 0 && s.from <= sure) sure = Math.max(sure, s.to);
    }

    /** How many bytes have to be unpacked and thrown away before the ones at this place come. */
    long way(long to, Stop stop) throws IOException {
        long best = start(to, stop);
        synchronized (this) {
            for (Idle i : idle) if (i.decoder.at() <= to) best = Math.max(best, i.decoder.at());
        }
        return to - best;
    }

    private long start(long to, Stop stop) throws IOException {
        Decoder.Mark m = mark(to), e = codec.entry(to, stop);
        return Math.max(m == null ? 0 : m.at, e == null ? 0 : e.at);
    }

    private synchronized Decoder.Mark mark(long to) {
        int low = 0, high = marks.size();
        while (low < high) {
            int mid = low + high >>> 1;
            if (marks.get(mid).at <= to) low = mid + 1;
            else high = mid;
        }
        return low == 0 ? null : marks.get(low - 1);
    }

    /** Remembers where this decoder is, if no other mark is near. Returns the next place where that makes sense. */
    private long remember(Decoder d, Stop stop) throws IOException {
        long at = d.at(), last = start(at, stop);
        synchronized (this) {
            if (closed || at - last < gap) return last + gap;
        }
        if (d.weight() > budget) return at + gap;
        Decoder.Mark m;
        try {
            m = d.mark();
        } catch (OutOfMemoryError e) {
            synchronized (this) {
                thin();
                return at + gap;
            }
        }
        if (m == null) return at + Math.max(SKIP, gap / 16);
        synchronized (this) {
            int i = marks.size();
            while (i > 0 && marks.get(i - 1).at > m.at) i--;
            if (i > 0 && marks.get(i - 1).at == m.at) return at + gap;
            marks.add(i, m);
            cost += m.cost();
            while (cost > budget && marks.size() > 1) thin();
            return m.at + gap;
        }
    }

    /** Forgets every other mark. */
    private void thin() {
        gap *= 2;
        List<Decoder.Mark> keep = new ArrayList<>();
        cost = 0;
        for (int i = 1; i < marks.size(); i += 2) {
            keep.add(marks.get(i));
            cost += marks.get(i).cost();
        }
        marks.clear();
        marks.addAll(keep);
    }

    synchronized List<Decoder.Mark> marks() {
        return new ArrayList<>(marks);
    }

    synchronized void marks(List<Decoder.Mark> from) {
        marks.clear();
        cost = 0;
        for (Decoder.Mark m : from) {
            marks.add(m);
            cost += m.cost();
        }
    }

    Reader reader(Stop stop, Way way) {
        return new Reader(stop, way);
    }

    /** One reader with a place of its own. Not for several threads at once. */
    final class Reader implements Closeable {
        private final Stop stop;
        private final Way way;
        private Decoder decoder;
        private Relay relay;
        private long nextMark;
        private byte[] skipped;

        private Reader(Stop stop, Way way) {
            this.stop = stop;
            this.way = way;
        }

        /** Up to len bytes from this place on, or -1 if the stream ends before it. */
        int read(long at, byte[] b, int off, int len) throws IOException {
            if (len <= 0) return 0;
            try {
                if ((decoder == null || decoder.at() != at) && !go(at, Long.MAX_VALUE)) return -1;
                return next(b, off, len);
            } catch (IOException | RuntimeException | Error e) {
                drop(e);
                throw e;
            }
        }

        private void toEnd(long most) throws IOException {
            try {
                go(Long.MAX_VALUE, most);
            } catch (IOException | RuntimeException | Error e) {
                drop(e);
                throw e;
            }
        }

        /** After a fault or a stop, the decoder is of no use to anybody. */
        private void drop(Throwable e) throws IOException {
            if (e instanceof SourceException && ((SourceException) e).kind == SourceException.Kind.DAMAGED && !(e instanceof Fail.Cut && !codec.ends())) damaged = true;
            Decoder d = decoder;
            decoder = null;
            if (d == null) return;
            sure(d.sure());
            d.close();
        }

        private int next(byte[] b, int off, int len) throws IOException {
            int n = decoder.read(b, off, len);
            long at = decoder.at();
            if (n < 0) length = at;
            if (at >= nextMark || n < 0) {
                taken = Math.max(taken, decoder.taken());
                sure(decoder.sure());
                nextMark = remember(decoder, stop);
            }
            return n;
        }

        /** False if the stream ends before the place, or if the way there takes more than these nanoseconds. */
        private boolean go(long to, long most) throws IOException {
            if (length >= 0 && to >= length) return false;
            long here = decoder != null && decoder.at() <= to ? decoder.at() : -1;
            if (here < 0 || to - here > SKIP) {
                Idle i = idle(to, here);
                if (i != null) {
                    leave();
                    take(i);
                    here = decoder.at();
                }
                Decoder.Mark m = mark(to), e = codec.entry(to, stop);
                if (e != null && (m == null || e.at > m.at)) m = e;
                long best = m == null ? 0 : m.at;
                if (here < 0 || best - here > SKIP) {
                    leave();
                    Relay r = new Relay(stop);
                    take(new Idle(m == null ? codec.start(r) : codec.resume(m, r), r));
                    here = decoder.at();
                }
            }
            long all = to == Long.MAX_VALUE ? -1 : to - here, began = System.nanoTime(), told = began;
            if (skipped == null && all != 0) skipped = new byte[SKIP];
            try {
                while (decoder.at() < to) {
                    stop.check();
                    if (next(skipped, 0, (int) Math.min(SKIP, to - decoder.at())) < 0) return false;
                    long now = System.nanoTime();
                    if (way != null && now - told > 100_000_000) {
                        told = now;
                        way.on(decoder.at() - here, all, now - began);
                    }
                    if (now - began > most) return false;
                }
            } finally {
                if (told != began) way.on(0, 0, System.nanoTime() - began);
            }
            long took = System.nanoTime() - began, done = decoder.at() - here;
            if (done > 1 << 20 && took > 0) learn(done * 1e9 / took);
            return true;
        }

        private void take(Idle i) throws IOException {
            i.stop.use(stop);
            decoder = i.decoder;
            relay = i.stop;
            nextMark = remember(decoder, stop);
        }

        /** Gives the decoder back, so that somebody else can go on from there. */
        private void leave() throws IOException {
            if (decoder == null) return;
            Decoder d = decoder;
            Relay r = relay;
            decoder = null;
            relay = null;
            sure(d.sure());
            Idle out = new Idle(d, r);
            synchronized (Packed.this) {
                if (!closed && mostIdle > 0 && !r.stopped()) {
                    r.use(Stop.NEVER);
                    idle.addLast(out);
                    out = idle.size() > mostIdle ? idle.removeFirst() : null;
                }
            }
            if (out != null) out.decoder.close();
        }

        @Override
        public void close() throws IOException {
            leave();
            skipped = null;
        }
    }

    void learn(double bytesPerSecond) {
        speed = speed == 0 ? bytesPerSecond : speed * 0.7 + bytesPerSecond * 0.3;
    }

    /** The idle decoder closest before the place, if it is closer than the reader's own one and every mark. */
    private Idle idle(long to, long here) {
        synchronized (this) {
            Idle best = null;
            for (Idle i : idle) {
                long at = i.decoder.at();
                if (at <= to && at > here && (best == null || at > best.decoder.at())) best = i;
            }
            if (best != null) idle.remove(best);
            return best;
        }
    }

    @Override
    public void close() throws IOException {
        List<Idle> all;
        synchronized (this) {
            closed = true;
            all = new ArrayList<>(idle);
            idle.clear();
            marks.clear();
            cost = 0;
        }
        for (Idle i : all) i.decoder.close();
    }
}
