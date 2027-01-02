package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;

/**
 * The filter for programs that 7-Zip uses at its highest setting. The program comes in four streams: the code without
 * the addresses, those of calls, those of jumps, and bits that say where an address was taken out.
 */
final class Bcj2 extends Decoder {
    private static final int CODE = 0, CALLS = 1, JUMPS = 2, BITS = 3;

    private static final class In {
        final Decoder from;
        byte[] b;
        int pos, end;

        In(Decoder from, int size) {
            this.from = from;
            b = new byte[size];
        }

        boolean more() throws IOException {
            if (pos < end) return true;
            pos = 0;
            end = Math.max(0, from.read(b, 0, b.length));
            return end > 0;
        }

        int next() throws IOException {
            if (!more()) throw Fail.cut();
            return b[pos++] & 0xFF;
        }
    }

    private final In[] in = new In[4];
    private final long size;
    private final short[] probs;
    private int range, code;
    /** The last byte, and the one in front of it. */
    private int last, before;
    /** The rest of an address, lowest byte first, and how many bytes of it are left. */
    private int address, bytes;
    /** The last byte can be the start of a call, and the bit for it hasn't been read yet. */
    private boolean ask;
    private long at;

    private Bcj2(Decoder[] from, long size, Mark m) throws IOException {
        for (int i = 0; i < 4; i++) in[i] = new In(from[i], i == CODE ? 16 << 10 : 4 << 10);
        this.size = size;
        if (m == null) {
            probs = new short[258];
            Arrays.fill(probs, (short) 1024);
            if (in[BITS].next() != 0) throw damaged();
            for (int i = 0; i < 4; i++) code = code << 8 | in[BITS].next();
            range = -1;
            return;
        }
        for (int i = 0; i < 4; i++) {
            System.arraycopy(m.open[i], 0, in[i].b, 0, m.open[i].length);
            in[i].end = m.open[i].length;
        }
        probs = m.probs.clone();
        range = m.range;
        code = m.code;
        last = m.last;
        before = m.before;
        address = m.address;
        bytes = m.bytes;
        ask = m.ask;
        at = m.at;
    }

    static final class Mark extends Decoder.Mark {
        private final Decoder.Mark[] below = new Decoder.Mark[4];
        private final byte[][] open = new byte[4][];
        private short[] probs;
        private int range, code, last, before, address, bytes;
        private boolean ask;

        private Mark(long at) {
            super(at);
        }

        @Override
        int cost() {
            int all = 700;
            for (int i = 0; i < 4; i++) all += below[i].cost() + open[i].length;
            return all;
        }
    }

    @Override
    Decoder.Mark mark() throws IOException {
        Mark m = new Mark(at);
        for (int i = 0; i < 4; i++) {
            m.below[i] = in[i].from.mark();
            if (m.below[i] == null) return null;
            m.open[i] = Arrays.copyOfRange(in[i].b, in[i].pos, in[i].end);
        }
        m.probs = probs.clone();
        m.range = range;
        m.code = code;
        m.last = last;
        m.before = before;
        m.address = address;
        m.bytes = bytes;
        m.ask = ask;
        return m;
    }

    /** The four streams as one. */
    static Decoder.Codec over(Decoder.Codec[] from, long size) {
        return new Decoder.Codec() {
            @Override
            public Decoder start(Stop stop) throws IOException {
                return open(null, stop);
            }

            @Override
            public Decoder resume(Decoder.Mark mark, Stop stop) throws IOException {
                return open((Mark) mark, stop);
            }

            private Decoder open(Mark m, Stop stop) throws IOException {
                Decoder[] all = new Decoder[4];
                try {
                    for (int i = 0; i < 4; i++) all[i] = m == null ? from[i].start(stop) : from[i].resume(m.below[i], stop);
                    return new Bcj2(all, size, m);
                } catch (IOException | RuntimeException | Error e) {
                    for (Closeable c : all) if (c != null) c.close();
                    throw e;
                }
            }

            @Override
            public long gap() {
                return from[CODE].gap();
            }
        };
    }

    private static IOException damaged() {
        return Fail.damaged("This file is damaged: its packed data makes no sense.");
    }

    @Override
    long weight() {
        long all = 0;
        for (In i : in) all += i.from.weight();
        return all;
    }

    @Override
    long at() {
        return at;
    }

    @Override
    long taken() {
        return in[CODE].from.taken();
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (at >= size) return -1;
        len = (int) Math.min(len, size - at);
        int n = 0;
        while (n < len) {
            if (ask) {
                ask = false;
                if (bit(last == 0xE8 ? 2 + before : last == 0xE9 ? 1 : 0)) {
                    In from = in[last == 0xE8 ? CALLS : JUMPS];
                    int to = from.next() << 24 | from.next() << 16 | from.next() << 8 | from.next();
                    address = to - (int) (at + n + 4);
                    bytes = 4;
                }
            }
            if (bytes > 0) {
                last = address & 0xFF;
                b[off + n++] = (byte) address;
                address >>>= 8;
                bytes--;
                continue;
            }
            In main = in[CODE];
            if (!main.more()) {
                if (n > 0) break;
                throw Fail.cut();
            }
            int p = main.pos, end = Math.min(main.end, p + len - n), prev = last;
            byte[] from = main.b;
            while (p < end) {
                int c = from[p++] & 0xFF;
                b[off + n++] = (byte) c;
                if ((c & 0xFE) == 0xE8 || prev == 0x0F && (c & 0xF0) == 0x80) {
                    before = prev;
                    ask = true;
                    prev = c;
                    break;
                }
                prev = c;
            }
            main.pos = p;
            last = prev;
        }
        at += n;
        return n;
    }

    private boolean bit(int i) throws IOException {
        if ((range & 0xFF000000) == 0) {
            range <<= 8;
            code = code << 8 | in[BITS].next();
        }
        int t = probs[i], bound = (range >>> 11) * t;
        boolean set = (code ^ 0x80000000) >= (bound ^ 0x80000000);
        if (set) {
            range -= bound;
            code -= bound;
            probs[i] = (short) (t - (t >>> 5));
        } else {
            range = bound;
            probs[i] = (short) (t + (2048 - t >>> 5));
        }
        return set;
    }

    @Override
    public void close() throws IOException {
        for (In i : in) i.from.close();
    }
}
