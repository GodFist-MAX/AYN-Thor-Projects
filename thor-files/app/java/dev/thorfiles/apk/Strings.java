package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;

import java.nio.charset.StandardCharsets;

/** The texts of a compiled file. Others point to them by number. */
final class Strings {
    private static final int UTF8 = 1 << 8;

    private final Raw r;
    private final int count, offsets;
    private final long first;
    private final boolean utf8;
    /** Names come again and again. */
    private final String[] known;

    Strings(Raw chunk) throws SourceException {
        r = chunk;
        int head = r.u16(2);
        long n = r.u32(8);
        utf8 = (r.i32(16) & UTF8) != 0;
        first = r.u32(20);
        if (n > (r.size() - head) / 4) throw Raw.damaged();
        count = (int) n;
        offsets = head;
        known = new String[Math.min(count, 4096)];
    }

    /** Null if there is none with this number. */
    String get(int i) throws SourceException {
        if (i < 0 || i >= count) return null;
        if (i < known.length && known[i] != null) return known[i];
        long at = first + r.u32(offsets + 4L * i);
        String s;
        if (utf8) {
            at += r.u8(at) < 0x80 ? 1 : 2;
            int n = r.u8(at++);
            if (n >= 0x80) n = (n & 0x7F) << 8 | r.u8(at++);
            s = r.text(at, n, StandardCharsets.UTF_8);
        } else {
            long n = r.u16(at);
            at += 2;
            if (n >= 0x8000) {
                n = (n & 0x7FFF) << 16 | r.u16(at);
                at += 2;
            }
            if (n > r.size() / 2) throw Raw.damaged();
            s = r.text(at, (int) n * 2, StandardCharsets.UTF_16LE);
        }
        if (i < known.length) known[i] = s;
        return s;
    }
}
