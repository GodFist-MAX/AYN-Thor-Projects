package dev.thorfiles.edit;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * The file as it was opened. Its parts only know which bytes they are and decode them when someone looks, so a file of
 * many megabytes costs little memory.
 */
final class Original {
    /** About how many bytes one part has. */
    static final int PART = 4096;
    private static final int KEPT = 512;

    final Bytes bytes;
    final Encoding encoding;
    /** The parts whose text is in memory. */
    private final Part[] kept = new Part[KEPT];
    private int next;

    Original(Bytes bytes, Encoding encoding) {
        this.bytes = bytes;
        this.encoding = encoding;
    }

    final class Part extends Rope.Leaf {
        final long at;
        final int size;
        /** Has bytes that aren't valid in this encoding. */
        final boolean broken;
        private volatile String text;

        Part(long at, int size, int chars, int breaks, boolean lf, boolean cr, boolean broken) {
            super(chars, breaks, lf, cr);
            this.at = at;
            this.size = size;
            this.broken = broken;
        }

        Original original() {
            return Original.this;
        }

        @Override
        String text() {
            String t = text;
            if (t != null) return t;
            t = once();
            synchronized (kept) {
                Part old = kept[next];
                if (old != null) old.text = null;
                kept[next] = this;
                next = (next + 1) % KEPT;
                text = t;
            }
            return t;
        }

        @Override
        String once() {
            String t = text;
            if (t != null) return t;
            byte[] b = raw();
            t = decode(b, 0, size, broken);
            if (t.length() != chars) throw new IllegalStateException("text changed at " + at);
            return t;
        }

        byte[] raw() {
            byte[] b = new byte[size];
            try {
                bytes.read(at, b, 0, size);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return b;
        }

        @Override
        Rope.Leaf part(int from, int to) {
            String t = text();
            String piece = t.substring(from, to);
            byte[] b = raw();
            int start = bytesFor(b, 0, from), end = bytesFor(b, 0, to);
            // In the middle of a pair of surrogates there's no byte to cut at.
            if (start < 0 || end < 0) return new Rope.Typed(piece);
            return new Part(at + start, end - start, to - from, Rope.breaks(piece),
                    !piece.isEmpty() && piece.charAt(0) == '\n', piece.endsWith("\r"), broken);
        }

        private int bytesFor(byte[] b, int from, int count) {
            if (count == 0) return 0;
            if (count == chars) return size;
            switch (encoding.shape) {
                case ONE_BYTE: return count;
                case UTF16: return Character.isHighSurrogate(text().charAt(count - 1)) && Character.isLowSurrogate(text().charAt(count)) ? -1 : count * 2;
                case UTF8: return Utf8.bytesFor(b, from, size, count);
                case STEPS: return stepBytes(b, count);
                default: throw new AssertionError(encoding.shape);
            }
        }

        private int stepBytes(byte[] b, int count) {
            int i = 0, n = 0;
            while (i < size && n < count) {
                int end = Math.min(size, i + encoding.step(b, i, size));
                n += b[i] >= 0 && end == i + 1 ? 1 : decode(b, i, end, false).length();
                i = end;
            }
            return n == count ? i : -1;
        }
    }

    String decode(byte[] b, int from, int to, boolean broken) {
        switch (encoding.shape) {
            case ONE_BYTE: {
                char[] table = encoding.table, c = new char[to - from];
                for (int i = from; i < to; i++) c[i - from] = table[b[i] & 0xFF];
                return new String(c);
            }
            case UTF16: {
                int n = (to - from) / 2;
                char[] c = new char[n + (to - from & 1)];
                int hi = encoding.bigEndian ? 0 : 1, lo = 1 - hi;
                for (int i = 0; i < n; i++) c[i] = (char) ((b[from + 2 * i + hi] & 0xFF) << 8 | b[from + 2 * i + lo] & 0xFF);
                if (c.length > n) c[n] = '\uFFFD';
                return new String(c);
            }
            case UTF8:
                return broken ? Utf8.text(b, from, to) : new String(b, from, to - from, encoding.charset);
            case STEPS:
                return new String(b, from, to - from, encoding.charset);
            default:
                throw new AssertionError(encoding.shape);
        }
    }

    // ---------- cutting a file into parts ----------

    /** Takes the file's bytes in order and makes parts of them. */
    final class Scan {
        private byte[] buffer = new byte[1 << 16];
        private int filled;
        private long at;
        private final Stack stack = new Stack();
        long broken, firstBroken = -1, wide;
        /** How often each kind of line break appears: \n, \r\n, \r. */
        final long[] ends = new long[3];
        private boolean lastCr;

        Scan(long from) {
            at = from;
        }

        void add(byte[] b, int off, int len) {
            if (filled + len > buffer.length) {
                byte[] more = new byte[Math.max(buffer.length * 2, filled + len)];
                System.arraycopy(buffer, 0, more, 0, filled);
                buffer = more;
            }
            System.arraycopy(b, off, buffer, filled, len);
            filled += len;
            cut(false);
        }

        /** The text so far. */
        Rope soFar() {
            return stack.all();
        }

        Rope end() {
            cut(true);
            return stack.all();
        }

        private void cut(boolean last) {
            int i = 0;
            // The end of what's here may be in the middle of a character, so some bytes wait for the next block.
            while (filled - i >= PART + 8 || last && i < filled) {
                int n = part(i, Math.min(filled, i + PART), last && filled - i <= PART);
                i += n;
            }
            System.arraycopy(buffer, i, buffer, 0, filled - i);
            filled -= i;
        }

        /** Makes one part from the bytes between from and about to, and returns its size. */
        private int part(int from, int to, boolean last) {
            byte[] b = buffer;
            int chars, breaks = 0;
            boolean bad = false;
            switch (encoding.shape) {
                case ONE_BYTE:
                    breaks = count(b, from, to, 1, 0);
                    chars = to - from;
                    break;
                case UTF16: {
                    if (!last || (to - from & 1) == 0) to -= to - from & 1;
                    int n = (to - from) / 2, hi = encoding.bigEndian ? 0 : 1;
                    // Keep a pair of surrogates in one part.
                    if (!last && n > 1 && (b[from + 2 * (n - 1) + hi] & 0xFC) == 0xD8) {
                        n--;
                        to -= 2;
                    }
                    breaks = count(b, from, from + 2 * n, 2, hi);
                    chars = n + (to - from & 1);
                    bad = (to - from & 1) != 0;
                    break;
                }
                case UTF8: {
                    if (!last) while (to > from + PART - 4 && (b[to] & 0xC0) == 0x80) to--;
                    chars = 0;
                    for (int i = from; i < to; ) {
                        int c = b[i];
                        if (c >= 0) {
                            chars++;
                            i++;
                            continue;
                        }
                        int len = Utf8.length(b, i, to);
                        if (len > 0) {
                            wide++;
                            chars += len == 4 ? 2 : 1;
                            i += len;
                        } else {
                            if (firstBroken < 0) firstBroken = at + (i - from);
                            broken++;
                            bad = true;
                            chars++;
                            i -= len;
                        }
                    }
                    breaks = count(b, from, to, 1, 0);
                    break;
                }
                case STEPS: {
                    int i = from;
                    while (i < to) {
                        int end = i + encoding.step(b, i, filled);
                        if (end > to && !(last && i == from)) break;
                        i = Math.min(end, filled);
                    }
                    // Half a character at the very end of the file.
                    if (last) i = to;
                    to = i;
                    String s = decode(b, from, to, false);
                    chars = s.length();
                    breaks = Rope.breaks(s);
                    count(b, from, to, 1, 0);
                    if (s.indexOf('\uFFFD') >= 0) {
                        if (firstBroken < 0) firstBroken = at;
                        broken++;
                    }
                    break;
                }
                default:
                    throw new AssertionError(encoding.shape);
            }
            int unit = encoding.shape == Encoding.Shape.UTF16 ? 2 : 1, hi = encoding.bigEndian ? 0 : 1;
            boolean lf = isAt(b, from, to, unit, hi, '\n'), cr = to - from >= unit && isAt(b, to - unit, to, unit, hi, '\r');
            stack.add(new Rope(new Part(at, to - from, chars, breaks, lf, cr, bad)));
            at += to - from;
            return to - from;
        }

        private boolean isAt(byte[] b, int i, int end, int unit, int hi, char c) {
            if (i + unit > end) return false;
            return unit == 1 ? b[i] == c : b[i + hi] == 0 && b[i + 1 - hi] == c;
        }

        /** Counts line breaks by their bytes. */
        private int count(byte[] b, int from, int to, int unit, int hi) {
            int n = 0;
            boolean cr = false;
            for (int i = from; i + unit <= to; i += unit) {
                int c = unit == 1 ? b[i] : b[i + hi] == 0 ? b[i + 1 - hi] : -1;
                if (c > '\r' || c < '\n') {
                    if (lastCr) {
                        ends[2]++;
                        lastCr = false;
                    }
                    cr = false;
                    continue;
                }
                if (c == '\n') {
                    if (lastCr) ends[1]++;
                    else ends[0]++;
                    lastCr = false;
                    if (!cr) n++;
                    cr = false;
                } else {
                    if (lastCr) {
                        ends[2]++;
                        lastCr = false;
                    }
                    if (c == '\r') {
                        n++;
                        lastCr = true;
                    }
                    cr = c == '\r';
                }
            }
            return n;
        }

        void finishEnds() {
            if (lastCr) ends[2]++;
            lastCr = false;
        }
    }

    /** Trees of growing size, joined like the digits of a binary counter, so that adding stays cheap. */
    private static final class Stack {
        private final Rope[] trees = new Rope[40];
        private int depth;

        void add(Rope r) {
            while (depth > 0 && trees[depth - 1].height() <= r.height()) r = Rope.join(trees[--depth], r);
            trees[depth++] = r;
        }

        Rope all() {
            Rope r = Rope.EMPTY;
            for (int i = depth - 1; i >= 0; i--) r = Rope.join(trees[i], r);
            return r;
        }
    }
}
