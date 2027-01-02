package dev.thorfiles.archive;

import org.tukaani.xz.FilterOptions;
import org.tukaani.xz.IA64Options;
import org.tukaani.xz.RISCVOptions;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Undoes the filters that .xz and .7z put in front of the real packing. In programs they turn the addresses of calls
 * from "so far from here" into the address itself, because the same function is then the same bytes everywhere.
 */
final class Filters extends Decoder {
    static final int DELTA = 3, X86 = 4, POWER = 5, ITANIUM = 6, ARM = 7, THUMB = 8, SPARC = 9, ARM64 = 10, RISC_V = 11;
    private static final int WINDOW = 16 << 10;

    private final Decoder below;
    private final int kind, distance;
    private final byte[] buf = new byte[WINDOW];
    /** From here to ready, the bytes are done. Those up to filled need more bytes behind them. */
    private int from, ready, filled;
    private boolean ended;
    private long at;
    /** The address of the first byte that isn't done. */
    private int place;
    /** What the last bytes were, for the filters that look back. */
    private int recent;
    private final byte[] last;

    private Filters(Decoder below, int kind, int place, int distance) {
        this.below = below;
        this.kind = kind;
        this.place = place;
        this.distance = distance;
        last = kind == DELTA ? new byte[256] : null;
    }

    /** Undoes one filter, by its number in .xz. The mark says where to go on, or is null for the start. */
    static Decoder undo(Decoder packed, int filter, byte[] properties, Decoder.Mark mark) throws IOException {
        if (filter == DELTA ? properties.length != 1 : properties.length != 0 && properties.length != 4) {
            throw Fail.damaged("This archive is damaged: a filter has wrong settings.");
        }
        int offset = properties.length == 4 ? (int) Feed.u32(properties, 0) : 0;
        if (filter == ITANIUM || filter == RISC_V) return new Through(library(filter, offset).getInputStream(new DecoderStream(packed)), packed);
        if (filter < DELTA || filter > RISC_V) throw Fail.unsupported("This archive uses a filter that this app doesn't know.");
        Filters f = new Filters(packed, filter, offset, filter == DELTA ? (properties[0] & 0xFF) + 1 : 0);
        if (mark != null) f.resume((Mark) mark);
        return f;
    }

    private static FilterOptions library(int filter, int offset) throws IOException {
        if (filter == RISC_V) {
            RISCVOptions o = new RISCVOptions();
            o.setStartOffset(offset);
            return o;
        }
        IA64Options o = new IA64Options();
        o.setStartOffset(offset);
        return o;
    }

    static final class Mark extends Decoder.Mark {
        final Decoder.Mark below;
        private final byte[] open, last;
        private final int ready, place, recent;

        private Mark(Filters f, Decoder.Mark below) {
            super(f.at);
            this.below = below;
            open = Arrays.copyOfRange(f.buf, f.from, f.filled);
            ready = f.ready - f.from;
            place = f.place;
            recent = f.recent;
            last = f.last == null ? null : f.last.clone();
        }

        @Override
        int cost() {
            return below.cost() + open.length + 100;
        }
    }

    private void resume(Mark m) {
        at = m.at;
        System.arraycopy(m.open, 0, buf, 0, m.open.length);
        ready = m.ready;
        filled = m.open.length;
        place = m.place;
        recent = m.recent;
        if (last != null) System.arraycopy(m.last, 0, last, 0, last.length);
    }

    @Override
    Decoder.Mark mark() throws IOException {
        Decoder.Mark m = ended ? null : below.mark();
        return m == null ? null : new Mark(this, m);
    }

    @Override
    long weight() {
        return below.weight();
    }

    @Override
    long at() {
        return at;
    }

    @Override
    long taken() {
        return below.taken();
    }

    @Override
    int read(byte[] b, int off, int len) throws IOException {
        if (len <= 0) return 0;
        while (from == ready) {
            if (ended) return -1;
            System.arraycopy(buf, ready, buf, 0, filled - ready);
            filled -= ready;
            from = ready = 0;
            int n = below.read(buf, filled, WINDOW - filled);
            if (n < 0) {
                // The last few bytes are too few for an address and were never changed.
                ended = true;
                ready = filled;
            } else {
                filled += n;
                ready = turn(buf, filled);
                place += ready;
            }
        }
        int n = Math.min(len, ready - from);
        System.arraycopy(buf, from, b, off, n);
        from += n;
        at += n;
        return n;
    }

    /** Turns as many of the first n bytes as it can, and returns how many that are. */
    private int turn(byte[] b, int n) {
        int i = 0;
        switch (kind) {
            case DELTA:
                for (; i < n; i++) {
                    b[i] += last[recent - distance & 255];
                    last[recent++ & 255] = b[i];
                }
                return i;
            case X86:
                return x86(b, n);
            case POWER:
                for (; i + 4 <= n; i += 4) {
                    if ((b[i] & 0xFC) != 0x48 || (b[i + 3] & 3) != 1) continue;
                    int a = big(b, i) - (place + i);
                    put(b, i, 0x48000001 | a & 0x03FFFFFC);
                }
                return i;
            case ARM:
                for (; i + 4 <= n; i += 4) {
                    if (b[i + 3] != (byte) 0xEB) continue;
                    int a = ((b[i] & 0xFF | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16) << 2) - (place + i + 8) >>> 2;
                    b[i] = (byte) a;
                    b[i + 1] = (byte) (a >>> 8);
                    b[i + 2] = (byte) (a >>> 16);
                }
                return i;
            case THUMB:
                for (; i + 4 <= n; i += 2) {
                    if ((b[i + 1] & 0xF8) != 0xF0 || (b[i + 3] & 0xF8) != 0xF8) continue;
                    int a = (b[i + 1] & 7) << 19 | (b[i] & 0xFF) << 11 | (b[i + 3] & 7) << 8 | b[i + 2] & 0xFF;
                    a = (a << 1) - (place + i + 4) >>> 1;
                    b[i + 1] = (byte) (0xF0 | a >>> 19 & 7);
                    b[i] = (byte) (a >>> 11);
                    b[i + 3] = (byte) (0xF8 | a >>> 8 & 7);
                    b[i + 2] = (byte) a;
                    i += 2;
                }
                return i;
            case SPARC:
                for (; i + 4 <= n; i += 4) {
                    if ((b[i] != 0x40 || (b[i + 1] & 0xC0) != 0) && (b[i] != 0x7F || (b[i + 1] & 0xC0) != 0xC0)) continue;
                    int a = (big(b, i) << 2) - (place + i) >>> 2;
                    put(b, i, 0 - (a >>> 22 & 1) << 22 & 0x3FFFFFFF | a & 0x3FFFFF | 0x40000000);
                }
                return i;
            case ARM64:
                for (; i + 4 <= n; i += 4) {
                    int c = (int) Feed.u32(b, i);
                    if (c >>> 26 == 0x25) {
                        // A call.
                        little(b, i, 0x94000000 | c - (place + i >>> 2) & 0x03FFFFFF);
                    } else if ((c & 0x9F000000) == 0x90000000) {
                        // The page of a faraway address. Only the near ones were changed.
                        int a = c >>> 29 & 3 | c >>> 3 & 0x1FFFFC;
                        if ((a + 0x020000 & 0x1C0000) != 0) continue;
                        a -= place + i >>> 12;
                        little(b, i, c & 0x9000001F | (a & 3) << 29 | (a & 0x03FFFC) << 3 | 0 - (a & 0x020000) & 0xE00000);
                    }
                }
                return i;
            default:
                throw new IllegalStateException();
        }
    }

    /**
     * A call or a jump is E8 or E9 and four bytes of distance. Programs for these processors have such bytes in other
     * places too, so the filter only changed those whose last byte is 00 or FF, and not where the three bytes in front
     * look like the start of another one.
     */
    private int x86(byte[] b, int n) {
        int i = 0, before = -1, mask = recent;
        for (; i + 5 <= n; i++) {
            if ((b[i] & 0xFE) != 0xE8) continue;
            int gap = i - before;
            before = i;
            if ((gap & ~3) != 0) {
                mask = 0;
            } else {
                mask = mask << gap - 1 & 7;
                if (mask != 0 && (mask == 3 || mask > 4 || edge(b[i + 4 - bits(mask)]))) {
                    mask = mask << 1 | 1;
                    continue;
                }
            }
            if (!edge(b[i + 4])) {
                mask = mask << 1 | 1;
                continue;
            }
            int a = (int) Feed.u32(b, i + 1);
            while (true) {
                a -= place + i + 5;
                if (mask == 0) break;
                int shift = bits(mask) * 8;
                if (!edge((byte) (a >>> 24 - shift))) break;
                a ^= (1 << 32 - shift) - 1;
            }
            little(b, i + 1, a & 0x01FFFFFF | 0 - (a >>> 24 & 1) << 24);
            i += 4;
        }
        int gap = i - before;
        recent = (gap & ~3) != 0 ? 0 : mask << gap - 1;
        return i;
    }

    private static boolean edge(byte b) {
        return b == 0 || b == -1;
    }

    private static int bits(int mask) {
        return mask < 3 ? mask : mask < 4 ? 2 : 3;
    }

    private static int big(byte[] b, int i) {
        return (b[i] & 0xFF) << 24 | (b[i + 1] & 0xFF) << 16 | (b[i + 2] & 0xFF) << 8 | b[i + 3] & 0xFF;
    }

    private static void put(byte[] b, int i, int v) {
        b[i] = (byte) (v >>> 24);
        b[i + 1] = (byte) (v >>> 16);
        b[i + 2] = (byte) (v >>> 8);
        b[i + 3] = (byte) v;
    }

    private static void little(byte[] b, int i, int v) {
        b[i] = (byte) v;
        b[i + 1] = (byte) (v >>> 8);
        b[i + 2] = (byte) (v >>> 16);
        b[i + 3] = (byte) (v >>> 24);
    }

    @Override
    public void close() throws IOException {
        below.close();
        ended = true;
    }

    /** A decoder as the stream that libraries expect. */
    static final class DecoderStream extends InputStream {
        private final Decoder from;

        DecoderStream(Decoder from) {
            this.from = from;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return from.read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return from.read(b, off, len);
        }
    }

    /** A library's stream as a decoder. It can't be marked. */
    static final class Through extends Decoder {
        private final InputStream in;
        private final Decoder below;
        private long at;

        Through(InputStream in, Decoder below) {
            this.in = in;
            this.below = below;
        }

        @Override
        int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, len);
            if (n > 0) at += n;
            return n;
        }

        @Override
        long at() {
            return at;
        }

        @Override
        long taken() {
            return below.taken();
        }

        @Override
        public void close() throws IOException {
            below.close();
        }
    }
}
