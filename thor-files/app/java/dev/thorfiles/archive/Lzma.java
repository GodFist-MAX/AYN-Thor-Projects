package dev.thorfiles.archive;

import java.io.IOException;
import java.util.Arrays;

/**
 * Unpacks LZMA and LZMA2, the methods of .xz, .lzma and .7z. It can stop after any byte and go on from there another
 * time, but then it needs its dictionary back: the last megabytes that came out.
 */
final class Lzma extends Decoder {
    /** The most bytes that one step reads. */
    private static final int STEP = 24;
    private static final int TOP = 1 << 24;

    // Where each group of probabilities starts.
    private static final int MATCH = 0, REP = 192, REP_0 = 204, REP_1 = 216, REP_2 = 228, REP_LONG = 240, SLOT = 432,
            SPECIAL = 688, ALIGN = 804, LENGTH = 820, REP_LENGTH = 1334, LITERAL = 1848;
    // Inside the two groups for lengths.
    private static final int SHORT = 2, MIDDLE = 130, LONG = 258;

    private final Feed in;
    private final boolean two;
    private final int dictionary;
    /** A ring with the last bytes. It grows to the dictionary's size as they come. */
    private byte[] ring;
    private int pos;
    private long at;
    /** How many bytes came since the dictionary was last emptied. Matches can't refer to older ones. */
    private long since;

    private int lc, lp, pb;
    private short[] probs;
    private int range, code, state, rep0, rep1, rep2, rep3;
    /** The rest of a match that didn't fit. */
    private int copy;

    /** What is left of this chunk or of the whole stream, in unpacked bytes. */
    private long left;
    private boolean raw, ended;
    /** LZMA2: where the chunk ends in the file, and what the next chunk has to bring along. */
    private long chunkEnd;
    private boolean needDictionary = true, needProperties = true, needState = true;
    private IOException broken;

    /** LZMA2, starting where the feed is. */
    static Lzma two(Feed in, int dictionary) throws IOException {
        return new Lzma(in, true, dictionary);
    }

    /** LZMA, starting where the feed is, with the properties from the archive. Size -1: up to the end mark. */
    static Lzma one(Feed in, int properties, int dictionary, long size) throws IOException {
        Lzma d = new Lzma(in, false, dictionary);
        d.properties(properties, 12);
        d.reset();
        d.left = size < 0 ? Long.MAX_VALUE : size;
        if (size != 0) d.range();
        return d;
    }

    private Lzma(Feed in, boolean two, int dictionary) throws IOException {
        this.in = in;
        this.two = two;
        this.dictionary = Math.max(4096, dictionary);
        ring = new byte[Math.min(this.dictionary, 256 << 10)];
    }

    Lzma(Feed in, Mark m) throws IOException {
        this.in = in;
        two = m.two;
        dictionary = m.dictionary;
        byte[] window = m.window();
        ring = window.length < dictionary ? Arrays.copyOf(window, (int) Math.min(dictionary, Math.max(256 << 10, window.length * 2L))) : window;
        pos = window.length == ring.length ? 0 : window.length;
        at = m.at;
        since = m.since;
        lc = m.lc;
        lp = m.lp;
        pb = m.pb;
        probs = m.probs == null ? null : m.probs.clone();
        range = m.range;
        code = m.code;
        state = m.state;
        rep0 = m.rep0;
        rep1 = m.rep1;
        rep2 = m.rep2;
        rep3 = m.rep3;
        copy = m.copy;
        left = m.left;
        raw = m.raw;
        chunkEnd = m.chunkEnd;
        needDictionary = m.needDictionary;
        needProperties = m.needProperties;
        needState = m.needState;
        in.seek(m.position);
    }

    /** Everything but the packed data itself. */
    static final class Mark extends Decoder.Mark {
        private byte[] window;
        private boolean two, raw, needDictionary, needProperties, needState;
        private int dictionary, lc, lp, pb, range, code, state, rep0, rep1, rep2, rep3, copy;
        private long since, left, chunkEnd, position;
        private short[] probs;

        Mark(long at) {
            super(at);
        }

        byte[] window() {
            return window.clone();
        }

        @Override
        int cost() {
            return window.length + 20_000;
        }
    }

    @Override
    Mark mark() {
        if (broken != null || ended) return null;
        Mark m = new Mark(at);
        int n = (int) Math.min(since, ring.length);
        m.window = new byte[n];
        int first = Math.min(pos, n);
        System.arraycopy(ring, pos - first, m.window, n - first, first);
        if (first < n) System.arraycopy(ring, ring.length - (n - first), m.window, 0, n - first);
        m.two = two;
        m.dictionary = dictionary;
        m.since = since;
        m.lc = lc;
        m.lp = lp;
        m.pb = pb;
        m.probs = probs == null ? null : probs.clone();
        m.range = range;
        m.code = code;
        m.state = state;
        m.rep0 = rep0;
        m.rep1 = rep1;
        m.rep2 = rep2;
        m.rep3 = rep3;
        m.copy = copy;
        m.left = left;
        m.raw = raw;
        m.chunkEnd = chunkEnd;
        m.needDictionary = needDictionary;
        m.needProperties = needProperties;
        m.needState = needState;
        m.position = in.position();
        return m;
    }

    @Override
    long weight() {
        return Math.min(since, ring.length);
    }

    @Override
    long at() {
        return at;
    }

    private void properties(int b, int most) throws IOException {
        if (b < 0 || b >= 9 * 5 * 5) throw damaged();
        lc = b % 9;
        lp = b / 9 % 5;
        pb = b / 45;
        if (lc + lp > most) throw damaged();
        int size = LITERAL + (0x300 << lc + lp);
        if (probs == null || probs.length != size) probs = new short[size];
    }

    private void reset() {
        Arrays.fill(probs, (short) 1024);
        state = rep0 = rep1 = rep2 = rep3 = 0;
    }

    private void range() throws IOException {
        if (in.u8() != 0) throw damaged();
        code = in.u8() << 24 | in.u8() << 16 | in.u8() << 8 | in.u8();
        range = -1;
    }

    /** Starts the next chunk of LZMA2. False at the end. */
    private boolean chunk() throws IOException {
        int control = in.u8();
        if (control == 0) return false;
        if (control >= 0xE0 || control == 1) {
            needProperties = true;
            needDictionary = false;
            since = 0;
            // The first byte after this has none before it, which counts as a zero.
            ring[pos > 0 ? pos - 1 : ring.length - 1] = 0;
        } else if (needDictionary) {
            throw damaged();
        }
        if (control < 0x80) {
            if (control > 2) throw damaged();
            raw = true;
            left = (in.u8() << 8 | in.u8()) + 1;
            return true;
        }
        raw = false;
        left = (control & 31) << 16;
        left += (in.u8() << 8 | in.u8()) + 1;
        int packed = (in.u8() << 8 | in.u8()) + 1;
        if (control >= 0xC0) {
            properties(in.u8(), 4);
            needProperties = false;
            needState = false;
            reset();
        } else if (needProperties) {
            throw damaged();
        } else if (control >= 0xA0) {
            needState = false;
            reset();
        } else if (needState) {
            throw damaged();
        }
        chunkEnd = in.position() + packed;
        range();
        return true;
    }

    /** A chunk has to end exactly where its packed bytes end. */
    private void chunkEnds() throws IOException {
        if ((range & 0xFF000000) == 0) {
            range <<= 8;
            code = code << 8 | in.u8();
        }
        if (code != 0 || in.position() != chunkEnd || copy != 0) throw damaged();
    }

    /** The dictionary takes memory only as it fills up, because an archive can claim any size for it. */
    private void grow() throws IOException {
        int size = (int) Math.min(dictionary, pos * 2L);
        try {
            ring = Arrays.copyOf(ring, size);
            return;
        } catch (OutOfMemoryError e) {
            Packed.free();
        }
        try {
            ring = Arrays.copyOf(ring, size);
        } catch (OutOfMemoryError e) {
            throw Fail.unsupported("Unpacking this takes " + (dictionary >> 20) + " MB of memory, more than an app gets on this device.");
        }
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (broken != null) throw broken;
        if (len <= 0) return 0;
        if (ended) return -1;
        while (left == 0) {
            if (!two || !chunk()) {
                ended = true;
                return -1;
            }
        }
        if (pos == ring.length) {
            if (pos < dictionary) grow();
            else pos = 0;
        }
        int from = pos, n = (int) Math.min(Math.min(len, left), ring.length - pos);
        if (raw) {
            n = in.read(ring, pos, n);
            if (n < 0) throw Fail.cut();
            pos += n;
            since += n;
        } else {
            try {
                symbols(pos + n);
            } catch (IOException e) {
                // What came out before the damage still counts.
                if (pos == from) throw e;
                broken = e;
            }
            n = pos - from;
        }
        left -= n;
        System.arraycopy(ring, from, b, off, n);
        at += n;
        if (left == 0 && two && !raw && broken == null) {
            try {
                chunkEnds();
            } catch (IOException e) {
                broken = e;
            }
        }
        return n == 0 ? read(b, off, len) : n;
    }

    /**
     * Unpacks until the ring is filled up to the limit, or up to the end mark. All of it is one method with the range
     * decoder written out at each place, because this makes it almost twice as fast.
     */
    private void symbols(int limit) throws IOException {
        final Feed in = this.in;
        final byte[] ring = this.ring;
        final short[] probs = this.probs;
        final int posMask = (1 << pb) - 1, litMask = (1 << lp) - 1, lc = this.lc, size = ring.length;
        final int first = pos;
        final long before = since - first;
        final int skew = (int) before;
        byte[] src = in.buf;
        int p = in.pos, e = in.end, pos = first, range = this.range, code = this.code, state = this.state;
        int rep0 = this.rep0, rep1 = this.rep1, rep2 = this.rep2, rep3 = this.rep3, copy = this.copy;
        String wrong = null;
        while (true) {
            if (copy > 0) {
                int n = Math.min(copy, limit - pos), from = pos - rep0 - 1;
                copy -= n;
                if (from < 0) from += size;
                if (n > 16 && rep0 >= n && from + n <= size) {
                    System.arraycopy(ring, from, ring, pos, n);
                    pos += n;
                } else if (from + n <= size) {
                    for (int stop = pos + n; pos < stop; ) ring[pos++] = ring[from++];
                } else {
                    for (; n > 0; n--) {
                        ring[pos++] = ring[from++];
                        if (from == size) from = 0;
                    }
                }
            }
            if (pos >= limit) break;
            if (e - p < STEP) {
                if (p > e) {
                    wrong = "cut";
                    break;
                }
                in.pos = p;
                in.need(STEP);
                src = in.buf;
                p = in.pos;
                e = in.end;
            }

            int place = pos + skew & posMask, i = MATCH + (state << 4) + place, t = probs[i], bound;
            if ((range & 0xFF000000) == 0) {
                range <<= 8;
                code = code << 8 | src[p++] & 0xFF;
            }
            bound = (range >>> 11) * t;
            if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                // One byte as it is.
                range = bound;
                probs[i] = (short) (t + (2048 - t >>> 5));
                int last = ring[pos > 0 ? pos - 1 : size - 1] & 0xFF;
                int base = LITERAL + 0x300 * (((pos + skew & litMask) << lc) + (last >>> 8 - lc)), s = 1;
                if (state < 7) {
                    do {
                        i = base + s;
                        t = probs[i];
                        if ((range & 0xFF000000) == 0) {
                            range <<= 8;
                            code = code << 8 | src[p++] & 0xFF;
                        }
                        bound = (range >>> 11) * t;
                        if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                            range = bound;
                            probs[i] = (short) (t + (2048 - t >>> 5));
                            s <<= 1;
                        } else {
                            range -= bound;
                            code -= bound;
                            probs[i] = (short) (t - (t >>> 5));
                            s = s << 1 | 1;
                        }
                    } while (s < 0x100);
                } else {
                    // After a match, the byte that would have continued it is a hint.
                    int from = pos - rep0 - 1;
                    int hint = ring[from < 0 ? from + size : from] & 0xFF, part = 0x100;
                    do {
                        hint <<= 1;
                        int bit = hint & part;
                        i = base + part + bit + s;
                        t = probs[i];
                        if ((range & 0xFF000000) == 0) {
                            range <<= 8;
                            code = code << 8 | src[p++] & 0xFF;
                        }
                        bound = (range >>> 11) * t;
                        if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                            range = bound;
                            probs[i] = (short) (t + (2048 - t >>> 5));
                            s <<= 1;
                            part &= ~bit;
                        } else {
                            range -= bound;
                            code -= bound;
                            probs[i] = (short) (t - (t >>> 5));
                            s = s << 1 | 1;
                            part &= bit;
                        }
                    } while (s < 0x100);
                }
                ring[pos++] = (byte) s;
                state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6;
                continue;
            }
            range -= bound;
            code -= bound;
            probs[i] = (short) (t - (t >>> 5));

            int lengths;
            i = REP + state;
            t = probs[i];
            if ((range & 0xFF000000) == 0) {
                range <<= 8;
                code = code << 8 | src[p++] & 0xFF;
            }
            bound = (range >>> 11) * t;
            boolean repeated = (code ^ 0x80000000) >= (bound ^ 0x80000000);
            if (!repeated) {
                range = bound;
                probs[i] = (short) (t + (2048 - t >>> 5));
                lengths = LENGTH;
            } else {
                range -= bound;
                code -= bound;
                probs[i] = (short) (t - (t >>> 5));
                i = REP_0 + state;
                t = probs[i];
                if ((range & 0xFF000000) == 0) {
                    range <<= 8;
                    code = code << 8 | src[p++] & 0xFF;
                }
                bound = (range >>> 11) * t;
                if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                    range = bound;
                    probs[i] = (short) (t + (2048 - t >>> 5));
                    i = REP_LONG + (state << 4) + place;
                    t = probs[i];
                    if ((range & 0xFF000000) == 0) {
                        range <<= 8;
                        code = code << 8 | src[p++] & 0xFF;
                    }
                    bound = (range >>> 11) * t;
                    if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                        range = bound;
                        probs[i] = (short) (t + (2048 - t >>> 5));
                        int from = pos - rep0 - 1;
                        if (rep0 >= before + pos) {
                            wrong = "";
                            break;
                        }
                        ring[pos++] = ring[from < 0 ? from + size : from];
                        state = state < 7 ? 9 : 11;
                        continue;
                    }
                    range -= bound;
                    code -= bound;
                    probs[i] = (short) (t - (t >>> 5));
                } else {
                    range -= bound;
                    code -= bound;
                    probs[i] = (short) (t - (t >>> 5));
                    int far;
                    i = REP_1 + state;
                    t = probs[i];
                    if ((range & 0xFF000000) == 0) {
                        range <<= 8;
                        code = code << 8 | src[p++] & 0xFF;
                    }
                    bound = (range >>> 11) * t;
                    if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                        range = bound;
                        probs[i] = (short) (t + (2048 - t >>> 5));
                        far = rep1;
                    } else {
                        range -= bound;
                        code -= bound;
                        probs[i] = (short) (t - (t >>> 5));
                        i = REP_2 + state;
                        t = probs[i];
                        if ((range & 0xFF000000) == 0) {
                            range <<= 8;
                            code = code << 8 | src[p++] & 0xFF;
                        }
                        bound = (range >>> 11) * t;
                        if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                            range = bound;
                            probs[i] = (short) (t + (2048 - t >>> 5));
                            far = rep2;
                        } else {
                            range -= bound;
                            code -= bound;
                            probs[i] = (short) (t - (t >>> 5));
                            far = rep3;
                            rep3 = rep2;
                        }
                        rep2 = rep1;
                    }
                    rep1 = rep0;
                    rep0 = far;
                }
                lengths = REP_LENGTH;
            }

            // The length of the match.
            int tree, leaves, length;
            i = lengths;
            t = probs[i];
            if ((range & 0xFF000000) == 0) {
                range <<= 8;
                code = code << 8 | src[p++] & 0xFF;
            }
            bound = (range >>> 11) * t;
            if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                range = bound;
                probs[i] = (short) (t + (2048 - t >>> 5));
                tree = lengths + SHORT + (place << 3);
                leaves = 8;
                length = 2;
            } else {
                range -= bound;
                code -= bound;
                probs[i] = (short) (t - (t >>> 5));
                i = lengths + 1;
                t = probs[i];
                if ((range & 0xFF000000) == 0) {
                    range <<= 8;
                    code = code << 8 | src[p++] & 0xFF;
                }
                bound = (range >>> 11) * t;
                if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                    range = bound;
                    probs[i] = (short) (t + (2048 - t >>> 5));
                    tree = lengths + MIDDLE + (place << 3);
                    leaves = 8;
                    length = 10;
                } else {
                    range -= bound;
                    code -= bound;
                    probs[i] = (short) (t - (t >>> 5));
                    tree = lengths + LONG;
                    leaves = 256;
                    length = 18;
                }
            }
            int s = 1;
            do {
                i = tree + s;
                t = probs[i];
                if ((range & 0xFF000000) == 0) {
                    range <<= 8;
                    code = code << 8 | src[p++] & 0xFF;
                }
                bound = (range >>> 11) * t;
                if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                    range = bound;
                    probs[i] = (short) (t + (2048 - t >>> 5));
                    s <<= 1;
                } else {
                    range -= bound;
                    code -= bound;
                    probs[i] = (short) (t - (t >>> 5));
                    s = s << 1 | 1;
                }
            } while (s < leaves);
            length += s - leaves;

            if (repeated) {
                state = state < 7 ? 8 : 11;
            } else {
                // How far back it is.
                state = state < 7 ? 7 : 10;
                rep3 = rep2;
                rep2 = rep1;
                rep1 = rep0;
                tree = SLOT + (Math.min(length - 2, 3) << 6);
                s = 1;
                do {
                    i = tree + s;
                    t = probs[i];
                    if ((range & 0xFF000000) == 0) {
                        range <<= 8;
                        code = code << 8 | src[p++] & 0xFF;
                    }
                    bound = (range >>> 11) * t;
                    if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                        range = bound;
                        probs[i] = (short) (t + (2048 - t >>> 5));
                        s <<= 1;
                    } else {
                        range -= bound;
                        code -= bound;
                        probs[i] = (short) (t - (t >>> 5));
                        s = s << 1 | 1;
                    }
                } while (s < 64);
                s -= 64;
                if (s < 4) {
                    rep0 = s;
                } else {
                    int more = (s >> 1) - 1;
                    rep0 = 2 | s & 1;
                    if (s < 14) {
                        rep0 <<= more;
                        tree = SPECIAL + rep0 - s;
                    } else {
                        // The bits in the middle are as good as random and aren't modelled.
                        for (int k = more - 4; k > 0; k--) {
                            if ((range & 0xFF000000) == 0) {
                                range <<= 8;
                                code = code << 8 | src[p++] & 0xFF;
                            }
                            range >>>= 1;
                            int below = code - range >>> 31;
                            code -= range & below - 1;
                            rep0 = rep0 << 1 | 1 - below;
                        }
                        rep0 <<= 4;
                        tree = ALIGN;
                        more = 4;
                    }
                    s = 1;
                    for (int k = 0; k < more; k++) {
                        i = tree + s;
                        t = probs[i];
                        if ((range & 0xFF000000) == 0) {
                            range <<= 8;
                            code = code << 8 | src[p++] & 0xFF;
                        }
                        bound = (range >>> 11) * t;
                        if ((code ^ 0x80000000) < (bound ^ 0x80000000)) {
                            range = bound;
                            probs[i] = (short) (t + (2048 - t >>> 5));
                            s <<= 1;
                        } else {
                            range -= bound;
                            code -= bound;
                            probs[i] = (short) (t - (t >>> 5));
                            s = s << 1 | 1;
                            rep0 |= 1 << k;
                        }
                    }
                }
                if (rep0 == -1) {
                    // The end mark of LZMA.
                    if (two) wrong = "";
                    else left = pos - first;
                    break;
                }
            }
            if (rep0 < 0 || rep0 >= before + pos || rep0 >= dictionary) {
                wrong = "";
                break;
            }
            copy = length;
        }
        in.pos = Math.min(p, e);
        since += pos - first;
        this.pos = pos;
        this.range = range;
        this.code = code;
        this.state = state;
        this.rep0 = rep0;
        this.rep1 = rep1;
        this.rep2 = rep2;
        this.rep3 = rep3;
        this.copy = copy;
        if (wrong == null && p > e) wrong = "cut";
        if (wrong != null) throw wrong.isEmpty() ? damaged() : Fail.cut();
    }

    private static IOException damaged() {
        return Fail.damaged("This file is damaged: its packed data makes no sense.");
    }

    @Override
    public void close() {
        ring = new byte[0];
        probs = null;
        ended = true;
    }
}
