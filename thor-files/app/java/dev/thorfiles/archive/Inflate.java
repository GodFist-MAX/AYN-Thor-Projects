package dev.thorfiles.archive;

import java.io.IOException;
import java.util.Arrays;

/**
 * Unpacks Deflate, the method of .zip and .gz, and its rare variant Deflate64. Android's own Inflater is faster, but it
 * can only start at the beginning. This one can stop after any byte and go on from there another time.
 */
final class Inflate extends Decoder {
    private static final int HEADER = 0, STORED = 1, CODES = 2, DONE = 3;
    private static final int CHUNK = 128 << 10;

    // An entry of a decoding table: the length of the code (5 bits), the number of extra bits or of the bits that a
    // second table takes (5 bits), what it stands for (3 bits), and a value.
    private static final int LITERAL = 1 << 10, BASE = 2 << 10, END = 3 << 10, MORE = 4 << 10, KIND = 7 << 10;
    private static final int LIT_BITS = 10, DIST_BITS = 9, LONGEST = 15;
    private static final int[] LENGTHS = new int[32], WIDE_LENGTHS, DISTANCES = new int[32], WIDE_DISTANCES;
    private static final byte[] ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    static {
        int base = 3;
        for (int i = 0; i < 28; i++) {
            int extra = i < 8 ? 0 : i / 4 - 1;
            LENGTHS[i] = BASE | extra << 5 | base << 13;
            base += 1 << extra;
        }
        WIDE_LENGTHS = LENGTHS.clone();
        LENGTHS[28] = BASE | 258 << 13;
        WIDE_LENGTHS[28] = BASE | 16 << 5 | 3 << 13;
        WIDE_DISTANCES = new int[32];
        base = 1;
        for (int i = 0; i < 32; i++) {
            int extra = i < 4 ? 0 : i / 2 - 1;
            WIDE_DISTANCES[i] = BASE | extra << 5 | base << 13;
            if (i < 30) DISTANCES[i] = WIDE_DISTANCES[i];
            base += 1 << extra;
        }
    }

    private final Feed in;
    private final boolean wide;
    private final int window;
    /** What was unpacked last: up to a window of bytes that matches can refer to, then the newest ones. */
    private final byte[] out;
    private int fill;
    private long at;
    private long bits;
    private int count;
    private int state;
    private boolean last;
    /** The rest of a stored block. */
    private int left;
    /** The rest of a match that didn't fit, and how far back it is. */
    private int copy, back;
    /** The lengths of the codes of this block, 288 for bytes and lengths, then 32 for distances. */
    private final byte[] lengths = new byte[320];
    // Each code that doesn't fit the first table gets a second one, at worst one for each symbol.
    private final int[] lit = new int[(1 << LIT_BITS) + (288 << LONGEST - LIT_BITS)];
    private final int[] dist = new int[(1 << DIST_BITS) + (32 << LONGEST - DIST_BITS)];
    private IOException broken;

    /** Starts where the feed is. */
    Inflate(Feed in, boolean wide) {
        this.in = in;
        this.wide = wide;
        window = wide ? 64 << 10 : 32 << 10;
        out = new byte[window + CHUNK];
    }

    /** Goes on at a mark. */
    Inflate(Feed in, boolean wide, Mark m) throws IOException {
        this(in, wide);
        in.seek(m.bit >> 3);
        drop((int) (m.bit & 7));
        System.arraycopy(m.window, 0, out, 0, m.window.length);
        fill = m.window.length;
        at = m.at;
        state = m.state;
        last = m.last;
        left = m.left;
        copy = m.copy;
        back = m.back;
        if (state == CODES) {
            System.arraycopy(m.lengths, 0, lengths, 0, lengths.length);
            tables();
        }
    }

    /** Starts over with the stream that begins where the feed is. */
    void again() {
        fill = 0;
        at = 0;
        bits = 0;
        count = 0;
        state = HEADER;
        last = false;
        copy = 0;
        broken = null;
    }

    static final class Mark extends Decoder.Mark {
        final long bit;
        final byte[] window, lengths;
        final int state, left, copy, back;
        final boolean last;

        Mark(long at, long bit, byte[] window, byte[] lengths, int state, boolean last, int left, int copy, int back) {
            super(at);
            this.bit = bit;
            this.window = window;
            this.lengths = lengths;
            this.state = state;
            this.last = last;
            this.left = left;
            this.copy = copy;
            this.back = back;
        }

        @Override
        int cost() {
            return window.length + 400;
        }
    }

    @Override
    Mark mark() {
        if (broken != null || state == DONE) return null;
        return new Mark(at, in.position() * 8 - count, Arrays.copyOfRange(out, Math.max(0, fill - window), fill),
                state == CODES ? lengths.clone() : null, state, last, left, copy, back);
    }

    @Override
    long at() {
        return at;
    }

    /** Puts the bytes back that were read but not used. To be called at the end of the stream. */
    void giveBack() throws IOException {
        in.seek(in.position() - (count >> 3));
        bits = 0;
        count = 0;
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (broken != null) throw broken;
        if (len <= 0) return 0;
        if (out.length - fill < Math.min(len, CHUNK)) {
            int keep = Math.min(window, fill);
            System.arraycopy(out, fill - keep, out, 0, keep);
            fill = keep;
        }
        int from = fill, limit = fill + Math.min(len, out.length - fill);
        try {
            while (fill < limit && state != DONE) {
                if (copy > 0) repeat(limit);
                else if (state == HEADER) header();
                else if (state == STORED) stored(limit);
                else codes(limit);
            }
        } catch (IOException e) {
            // What came out before the damage still counts.
            if (fill == from) throw e;
            broken = e;
        }
        int got = fill - from;
        if (got == 0) return -1;
        System.arraycopy(out, from, b, off, got);
        at += got;
        return got;
    }

    private void drop(int n) throws IOException {
        if (n > 0) bits(n);
    }

    private int bits(int n) throws IOException {
        while (count < n) {
            int b = in.read();
            if (b < 0) throw Fail.cut();
            bits |= (long) b << count;
            count += 8;
        }
        int v = (int) bits & (1 << n) - 1;
        bits >>>= n;
        count -= n;
        return v;
    }

    private void header() throws IOException {
        last = bits(1) == 1;
        switch (bits(2)) {
            case 0 -> {
                drop(count & 7);
                left = bits(16);
                if ((left ^ 0xFFFF) != bits(16)) throw damaged();
                giveBack();
                if (left == 0) state = last ? DONE : HEADER;
                else state = STORED;
            }
            case 1 -> {
                Arrays.fill(lengths, 0, 144, (byte) 8);
                Arrays.fill(lengths, 144, 256, (byte) 9);
                Arrays.fill(lengths, 256, 280, (byte) 7);
                Arrays.fill(lengths, 280, 288, (byte) 8);
                Arrays.fill(lengths, 288, 320, (byte) 5);
                tables();
                state = CODES;
            }
            case 2 -> {
                lengths();
                tables();
                state = CODES;
            }
            default -> throw damaged();
        }
    }

    /** Reads the code lengths of a block, which are packed with a code of their own. */
    private void lengths() throws IOException {
        int lits = bits(5) + 257, dists = bits(5) + 1, codes = bits(4) + 4;
        if (lits > 286 && !wide) throw damaged();
        byte[] own = new byte[19];
        for (int i = 0; i < codes; i++) own[ORDER[i]] = (byte) bits(3);
        int[] table = new int[1 << 7];
        int[] plain = new int[19];
        for (int i = 0; i < 19; i++) plain[i] = LITERAL | i << 13;
        table(own, 0, 19, plain, table, 7);
        byte[] all = new byte[lits + dists];
        for (int i = 0; i < all.length; ) {
            while (count < 7) {
                int b = in.read();
                if (b < 0) break;
                bits |= (long) b << count;
                count += 8;
            }
            int e = table[(int) bits & 127], n = e & 31;
            if (e == 0) throw damaged();
            if (n > count) throw Fail.cut();
            bits >>>= n;
            count -= n;
            int symbol = e >>> 13;
            if (symbol < 16) {
                all[i++] = (byte) symbol;
                continue;
            }
            int times = symbol == 16 ? 3 + bits(2) : symbol == 17 ? 3 + bits(3) : 11 + bits(7);
            if (i + times > all.length || symbol == 16 && i == 0) throw damaged();
            byte length = symbol == 16 ? all[i - 1] : 0;
            while (times-- > 0) all[i++] = length;
        }
        Arrays.fill(lengths, (byte) 0);
        System.arraycopy(all, 0, lengths, 0, lits);
        System.arraycopy(all, lits, lengths, 288, dists);
        if (lengths[256] == 0) throw damaged();
    }

    private void tables() throws IOException {
        table(lengths, 0, 288, null, lit, LIT_BITS);
        table(lengths, 288, 32, wide ? WIDE_DISTANCES : DISTANCES, dist, DIST_BITS);
    }

    /** Fills a decoding table for the codes that follow from these lengths. Values are null for bytes and lengths. */
    private void table(byte[] lengths, int from, int count, int[] values, int[] table, int bits) throws IOException {
        int[] counts = new int[LONGEST + 1], next = new int[LONGEST + 1];
        for (int i = 0; i < count; i++) counts[lengths[from + i]]++;
        counts[0] = 0;
        int code = 0, room = 1;
        for (int n = 1; n <= LONGEST; n++) {
            code = code + counts[n - 1] << 1;
            next[n] = code;
            room = (room << 1) - counts[n];
            if (room < 0) throw damaged();
        }
        Arrays.fill(table, 0, 1 << bits, 0);
        int used = 1 << bits;
        for (int i = 0; i < count; i++) {
            int n = lengths[from + i];
            if (n == 0) continue;
            int e;
            if (values != null) e = values[i];
            else if (i < 256) e = LITERAL | i << 13;
            else if (i == 256) e = END;
            else e = (wide ? WIDE_LENGTHS : LENGTHS)[i - 257];
            int reversed = Integer.reverse(next[n]++) >>> 32 - n;
            // Symbols that no stream may use keep an empty entry.
            if (e == 0) continue;
            e |= n;
            if (n <= bits) {
                for (int k = reversed; k < 1 << bits; k += 1 << n) table[k] = e;
                continue;
            }
            int head = reversed & (1 << bits) - 1, more = LONGEST - bits;
            if (table[head] == 0) {
                table[head] = MORE | more << 5 | used << 13;
                Arrays.fill(table, used, used + (1 << more), 0);
                used += 1 << more;
            }
            int at = table[head] >>> 13;
            for (int k = reversed >>> bits; k < 1 << more; k += 1 << n - bits) table[at + k] = e;
        }
    }

    private void stored(int limit) throws IOException {
        int n = in.read(out, fill, Math.min(left, limit - fill));
        if (n < 0) throw Fail.cut();
        fill += n;
        left -= n;
        if (left == 0) state = last ? DONE : HEADER;
    }

    private void repeat(int limit) {
        int n = Math.min(copy, limit - fill), from = fill - back;
        for (int i = 0; i < n; i++) out[fill + i] = out[from + i];
        fill += n;
        copy -= n;
    }

    private void codes(int limit) throws IOException {
        final byte[] out = this.out;
        final int[] lit = this.lit, dist = this.dist;
        final Feed in = this.in;
        byte[] src = in.buf;
        int p = in.pos, e = in.end, t = fill, n = count;
        long bits = this.bits;
        String wrong = null;
        while (t < limit) {
            if (n < 32) {
                if (e - p < 4) {
                    in.pos = p;
                    fill = t;
                    this.bits = bits;
                    count = n;
                    in.need(4);
                    src = in.buf;
                    p = in.pos;
                    e = in.end;
                }
                if (e - p >= 4) {
                    bits |= (src[p] & 0xFF | (src[p + 1] & 0xFF) << 8 | (src[p + 2] & 0xFF) << 16 | (long) (src[p + 3] & 0xFF) << 24) << n;
                    p += 4;
                    n += 32;
                } else {
                    while (p < e) {
                        bits |= (src[p++] & 0xFFL) << n;
                        n += 8;
                    }
                }
            }
            int c = lit[(int) bits & (1 << LIT_BITS) - 1];
            if ((c & KIND) == MORE) c = lit[(c >>> 13) + ((int) (bits >>> LIT_BITS) & (1 << LONGEST - LIT_BITS) - 1)];
            int k = c & 31;
            bits >>>= k;
            n -= k;
            if ((c & KIND) == LITERAL && n >= 0) {
                out[t++] = (byte) (c >>> 13);
                continue;
            }
            if (c == 0 || n < 0) {
                wrong = c == 0 && n >= LONGEST ? "" : "cut";
                break;
            }
            if ((c & KIND) == END) {
                state = last ? DONE : HEADER;
                break;
            }
            k = c >>> 5 & 31;
            int length = (c >>> 13) + ((int) bits & (1 << k) - 1);
            bits >>>= k;
            n -= k;
            if (n < 32) {
                if (e - p < 4) {
                    in.pos = p;
                    fill = t;
                    in.need(4);
                    src = in.buf;
                    p = in.pos;
                    e = in.end;
                }
                if (e - p >= 4) {
                    bits |= (src[p] & 0xFF | (src[p + 1] & 0xFF) << 8 | (src[p + 2] & 0xFF) << 16 | (long) (src[p + 3] & 0xFF) << 24) << n;
                    p += 4;
                    n += 32;
                } else {
                    while (p < e) {
                        bits |= (src[p++] & 0xFFL) << n;
                        n += 8;
                    }
                }
            }
            c = dist[(int) bits & (1 << DIST_BITS) - 1];
            if ((c & KIND) == MORE) c = dist[(c >>> 13) + ((int) (bits >>> DIST_BITS) & (1 << LONGEST - DIST_BITS) - 1)];
            k = c & 31;
            bits >>>= k;
            n -= k;
            k = c >>> 5 & 31;
            int far = (c >>> 13) + ((int) bits & (1 << k) - 1);
            bits >>>= k;
            n -= k;
            if (c == 0 || n < 0) {
                wrong = c == 0 && n >= LONGEST ? "" : "cut";
                break;
            }
            if (far > t) {
                wrong = "";
                break;
            }
            int from = t - far, now = Math.min(length, limit - t);
            if (far >= now && now > 16) {
                System.arraycopy(out, from, out, t, now);
                t += now;
            } else {
                for (int stop = t + now; t < stop; ) out[t++] = out[from++];
            }
            if (now < length) {
                copy = length - now;
                back = far;
            }
        }
        in.pos = p;
        fill = t;
        this.bits = bits;
        count = Math.max(0, n);
        if (wrong != null) throw wrong.isEmpty() ? damaged() : Fail.cut();
    }

    private static IOException damaged() {
        return Fail.damaged("This file is damaged: its packed data makes no sense.");
    }
}
