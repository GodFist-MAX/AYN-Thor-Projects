package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.nio.charset.StandardCharsets;
import java.util.BitSet;

/** The texts of a compiled file, read the way Android does it. Others point to them by number. */
final class Strings {
    private static final int UTF8 = 1 << 8, KEPT = 1 << 18, MOST = 64 << 20;

    private final Raw r;
    private final int count, offsets;
    private final long first;
    private final boolean utf8;
    /** Names come again and again. */
    private final String[] known;
    private final BitSet odd = new BitSet();
    /** How many bytes may still be read. Many long texts can lie in the same place. */
    private long left = MOST;

    Strings(Raw chunk) throws SourceException {
        r = chunk;
        int head = r.u16(2);
        long n = r.u32(8);
        utf8 = (r.i32(16) & UTF8) != 0;
        first = r.u32(20);
        if (n > (r.size() - head) / 4) throw Raw.damaged();
        count = (int) n;
        offsets = head;
        known = new String[Math.min(count, KEPT)];
    }

    /** Null if there is none with this number. */
    String get(int i) throws SourceException {
        if (i < 0 || i >= count) return null;
        if (i < known.length && known[i] != null) return known[i];
        long at = r.u32(offsets + 4L * i);
        String s = utf8 ? utf8(i, first + at) : utf16(first + (at & ~1));
        if (i < known.length) known[i] = s;
        return s;
    }

    /** Whether Android reads this text one way, and takes it for another one where it only compares the bytes. */
    boolean odd(int i) throws SourceException {
        get(i);
        return i >= 0 && odd.get(i);
    }

    private void spend(long n) throws SourceException {
        left -= n + 16;
        if (left < 0) throw Raw.trap();
    }

    private String utf16(long at) throws SourceException {
        long n = r.u16(at);
        at += 2;
        if (n >= 0x8000) {
            n = (n & 0x7FFF) << 16 | r.u16(at);
            at += 2;
        }
        if (n > r.size() / 2) throw Raw.damaged();
        spend(n * 2);
        return r.text(at, (int) n * 2, StandardCharsets.UTF_16LE);
    }

    /** The text goes to the next zero, no matter which length it says. */
    private String utf8(int i, long at) throws SourceException {
        at += r.u8(at) < 0x80 ? 1 : 2;
        int says = r.u8(at++);
        if (says >= 0x80) says = (says & 0x7F) << 8 | r.u8(at++);
        int n = r.toZero(at);
        spend(n);
        boolean simple = true;
        for (int k = 0; k < n && simple; k++) simple = r.u8(at + k) < 0x80;
        odd.set(i, !simple || n != says);
        if (simple) return r.text(at, n, StandardCharsets.US_ASCII);
        // Not what the standard says: signs may be longer than they need to be, and those beyond 0xFFFF come in two ways.
        StringBuilder b = new StringBuilder(n);
        for (long end = at + n; at < end; ) {
            int c = r.u8(at++);
            if (c >= 0xF0) {
                int all = (c & 15) << 18 | next(at++, end) << 12 | next(at++, end) << 6 | next(at++, end);
                b.append((char) ((all >> 10) + 0xD7C0)).append((char) ((all & 0x3FF) + 0xDC00));
            } else if (c >= 0xE0) {
                b.append((char) ((c & 15) << 12 | next(at++, end) << 6 | next(at++, end)));
            } else {
                b.append((char) (c < 0x80 ? c : (c & 31) << 6 | next(at++, end)));
            }
        }
        return b.toString();
    }

    private int next(long at, long end) throws SourceException {
        return at < end ? r.u8(at) & 63 : 0;
    }
}
