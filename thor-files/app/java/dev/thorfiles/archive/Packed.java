package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * One compressed stream that any number of readers can read from any position. Unpacking runs only forward, so it
 * remembers places on the way, and a reader starts at the last one before the place it wants.
 */
final class Packed implements Closeable {
    private static final int SKIP = 64 << 10;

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

    private static final class Idle {
        final Decoder decoder;
        final Relay stop;

        Idle(Decoder decoder, Relay stop) {
            this.decoder = decoder;
            this.stop = stop;
        }
    }

    /** Told how far a long way to a place is, in unpacked bytes. */
    interface Way {
        void on(long done, long all);
    }

    /** The marks take about as much memory as the budget says, at most. */
    Packed(Decoder.Codec codec, int budget, int mostIdle) {
        this.codec = codec;
        this.budget = budget;
        this.mostIdle = mostIdle;
        gap = codec.gap();
    }

    long size(Stop stop) throws IOException {
        return codec.size(stop);
    }

    double speed() {
        return speed;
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
                if ((decoder == null || decoder.at() != at) && !go(at)) return -1;
                int n = decoder.read(b, off, len);
                if (decoder.at() >= nextMark) nextMark = remember(decoder, stop);
                return n;
            } catch (IOException | RuntimeException | Error e) {
                // After a fault or a stop, the decoder is of no use to anybody.
                if (decoder != null) decoder.close();
                decoder = null;
                throw e;
            }
        }

        /** False if the stream ends before the place. */
        private boolean go(long to) throws IOException {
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
            long all = to - here, began = System.nanoTime(), told = began;
            if (skipped == null && all > 0) skipped = new byte[SKIP];
            while (decoder.at() < to) {
                stop.check();
                int n = decoder.read(skipped, 0, (int) Math.min(SKIP, to - decoder.at()));
                if (n < 0) return false;
                if (decoder.at() >= nextMark) nextMark = remember(decoder, stop);
                long now = System.nanoTime();
                if (way != null && now - told > 100_000_000) {
                    way.on(decoder.at() - here, all);
                    told = now;
                }
            }
            long took = System.nanoTime() - began;
            if (all > 1 << 20 && took > 0) learn(all * 1e9 / took);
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
