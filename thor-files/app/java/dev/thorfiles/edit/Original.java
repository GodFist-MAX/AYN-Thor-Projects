package dev.thorfiles.edit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetEncoder;
import java.util.Arrays;

/**
 * The file as it was opened. Its parts only know which bytes they are and decode them when someone looks, so a file of
 * many megabytes costs little memory.
 */
final class Original {
    /** About how many bytes one part has. */
    static final int PART = 4096;
    private static final int KEPT = 512;
    /** In known: two bytes that are no character, and bytes that stand for something longer than one char. */
    private static final char NO_PAIR = '\uFFFF', LONG = '\uFFFE';

    final Bytes bytes;
    final Encoding encoding;
    /** For STEPS: what one and two bytes stand for, once it has been looked up. A file with many broken bytes asks for all. */
    private final char[] known;
    /** The parts whose text is in memory. */
    private final Part[] kept = new Part[KEPT];
    private int next;

    Original(Bytes bytes, Encoding encoding) {
        this.bytes = bytes;
        this.encoding = encoding;
        known = encoding.shape == Encoding.Shape.STEPS ? new char[1 << 16] : null;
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

        @Override
        boolean broken() {
            return broken;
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
            return new Cut(this).part(from, to);
        }

        @Override
        Rope.Pieces pieces() {
            return new Cut(this);
        }
    }

    /** Goes through the bytes of a part once and cuts pieces out of it. */
    private final class Cut implements Rope.Pieces {
        private final Part of;
        private final String text;
        private final byte[] b;
        /** How far it is: so many characters in so many bytes. */
        private int chars, bytes;
        /** Whether all of the part would be saved as the same bytes if it were typed. Null until someone asks. */
        private Boolean exact;
        private CharsetEncoder encoder;

        Cut(Part of) {
            this.of = of;
            text = of.text();
            b = of.raw();
        }

        @Override
        public Rope.Leaf next(int from, int to) {
            if (exact == null) exact = exact(text, 0, of.size);
            if (exact) return new Rope.Typed(text.substring(from, to));
            Rope.Leaf piece = part(from, to);
            if (!(piece instanceof Part)) return piece;
            int start = (int) (((Part) piece).at - of.at);
            String t = text.substring(from, to);
            return exact(t, start, start + ((Part) piece).size) ? new Rope.Typed(t) : piece;
        }

        /** Some East Asian characters can be written in two ways, and what can't be read has no way at all. */
        private boolean exact(String t, int from, int to) {
            if (t.indexOf('\uFFFD') >= 0) return false;
            if (encoding.shape == Encoding.Shape.ONE_BYTE || encoding.shape == Encoding.Shape.UTF8) return true;
            if (encoder == null) encoder = encoding.charset.newEncoder();
            try {
                return encoder.encode(CharBuffer.wrap(t)).equals(ByteBuffer.wrap(b, from, to - from));
            } catch (CharacterCodingException e) {
                return false;
            }
        }

        Rope.Leaf part(int from, int to) {
            String piece = text.substring(from, to);
            int start = go(from), end = start < 0 ? -1 : go(to);
            // In the middle of a pair of surrogates there's no byte to cut at.
            if (start < 0 || end < 0) return new Rope.Typed(piece);
            return new Part(of.at + start, end - start, to - from, Rope.breaks(piece),
                    !piece.isEmpty() && piece.charAt(0) == '\n', piece.endsWith("\r"), of.broken);
        }

        /** The byte at which this character starts; -1 for the second half of a pair. */
        private int go(int to) {
            if (to == of.chars) return of.size;
            switch (encoding.shape) {
                case ONE_BYTE: return to;
                case UTF16: return to > 0 && Character.isSurrogatePair(text.charAt(to - 1), text.charAt(to)) ? -1 : to * 2;
                case UTF8: {
                    int n = Utf8.bytesFor(b, bytes, of.size, to - chars);
                    if (n < 0) return -1;
                    chars = to;
                    return bytes += n;
                }
                case STEPS: {
                    while (chars < to) {
                        int n = of.broken ? unit(b, bytes, of.size) : encoding.step(b, bytes, of.size), more = chars(b, bytes, n);
                        if (chars + more > to) return -1;
                        chars += more;
                        bytes += n;
                    }
                    return bytes;
                }
                default: throw new AssertionError(encoding.shape);
            }
        }
    }

    /** For STEPS: how many chars these bytes of one character stand for. */
    private int chars(byte[] b, int i, int n) {
        if (n == 1 && b[i] >= 0) return 1;
        return n <= 2 && look(b, i, n) != LONG ? 1 : new String(b, i, n, encoding.charset).length();
    }

    /** For STEPS: how many bytes the character that starts at i has. A byte that fits no character stands for itself. */
    private int unit(byte[] b, int i, int end) {
        int n = encoding.step(b, i, end);
        if (n == 1 || i + n > end) return 1;
        return n == 2 ? look(b, i, 2) == NO_PAIR ? 1 : 2 : fits(new String(b, i, n, encoding.charset), b, i, n) ? n : 1;
    }

    /** n: 1 or 2. The first byte of two is never 0, so both fit in one table. */
    private char look(byte[] b, int i, int n) {
        int at = n == 1 ? b[i] & 0xFF : (b[i] & 0xFF) << 8 | b[i + 1] & 0xFF;
        char c = known[at];
        if (c != 0) return c;
        String s = new String(b, i, n, encoding.charset);
        c = n == 2 && !fits(s, b, i, 2) ? NO_PAIR : s.length() != 1 || s.charAt(0) >= LONG ? LONG : s.charAt(0);
        known[at] = c;
        return c;
    }

    private boolean fits(String s, byte[] b, int i, int n) {
        return s.indexOf('\uFFFD') < 0 || Arrays.equals(s.getBytes(encoding.charset), Arrays.copyOfRange(b, i, i + n));
    }

    /**
     * Decodes one character after the other, with one replacement character for each byte that fits none. The charset's own
     * decoder would say something else about the same bytes, depending on where it starts.
     */
    private String byUnits(byte[] b, int from, int to) {
        StringBuilder out = new StringBuilder(to - from);
        for (int i = from, n; i < to; i += n) {
            n = unit(b, i, to);
            char c = n == 1 && b[i] >= 0 ? (char) b[i] : n <= 2 ? look(b, i, n) : LONG;
            if (c == LONG) out.append(new String(b, i, n, encoding.charset));
            else out.append(c);
        }
        return out.toString();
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
                return broken ? byUnits(b, from, to) : new String(b, from, to - from, encoding.charset);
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
                        if (end > to) break;
                        i = end;
                    }
                    // Half a character at the very end of the file.
                    if (last) i = to;
                    String s = decode(b, from, i, false);
                    if (s.indexOf('\uFFFD') >= 0) {
                        bad = true;
                        for (i = from; i < to; ) {
                            int end = i + unit(b, i, last ? to : filled);
                            if (end > to) break;
                            i = end;
                        }
                        s = decode(b, from, i, true);
                        for (int k = s.indexOf('\uFFFD'); k >= 0; k = s.indexOf('\uFFFD', k + 1)) broken++;
                        if (firstBroken < 0) firstBroken = at;
                    }
                    to = i;
                    chars = s.length();
                    breaks = Rope.breaks(s);
                    count(b, from, to, 1, 0);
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
