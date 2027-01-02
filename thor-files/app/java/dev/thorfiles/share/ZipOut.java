package dev.thorfiles.share;

import dev.thorfiles.net.Names;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Writes a ZIP whose size is known before its first byte, so that a browser can show how far the download is. For that,
 * nothing is compressed: most big files are already, and a Wi-Fi is slower than the storage anyway. The data goes into
 * "deflate" blocks without compression, which every program reads, also one that unpacks while the file still arrives.
 */
final class ZipOut {
    private static final int BLOCK = 65_535;
    private static final long FULL = 0xffffffffL;

    static final class Entry {
        final String name;
        final boolean folder;
        final long size, modified;
        private long crc, at;

        /** The name can have "/" in it. A time of -1 isn't known. */
        Entry(String name, boolean folder, long size, long modified) {
            this.name = name;
            this.folder = folder;
            this.size = folder ? 0 : size;
            this.modified = modified;
        }

        private long packed() {
            return folder ? 0 : size + 5 * Math.max(1, (size + BLOCK - 1) / BLOCK);
        }

        private boolean big() {
            return packed() >= FULL;
        }
    }

    /** Collects a header. */
    private static final class Head {
        private byte[] b = new byte[128];
        private int n;

        Head put(long v, int bytes) {
            if (n + bytes > b.length) b = Arrays.copyOf(b, b.length * 2);
            for (int i = 0; i < bytes; i++) b[n++] = (byte) (v >> 8 * i);
            return this;
        }
    }

    /** Null while only the size is counted. */
    private final OutputStream out;
    private final List<Entry> all = new ArrayList<>();
    private final CRC32 crc = new CRC32();
    private Entry open;
    private long at, left;
    private int block;

    ZipOut(OutputStream out) {
        this.out = out;
    }

    /** How big the ZIP with these files will be. */
    static long size(List<Entry> entries) {
        try {
            ZipOut z = new ZipOut(null);
            for (Entry e : entries) {
                z.begin(e);
                z.at += e.packed();
                z.left = 0;
                z.close(e);
            }
            z.finish();
            return z.at;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void raw(byte[] b, int from, int length) throws IOException {
        if (out != null) out.write(b, from, length);
        at += length;
    }

    private void raw(Head h) throws IOException {
        raw(h.b, 0, h.n);
    }

    void begin(Entry e) throws IOException {
        open = e;
        e.at = at;
        left = e.size;
        block = 0;
        crc.reset();
        byte[] name = name(e);
        Head h = new Head().put(0x04034b50, 4);
        common(h, e);
        long size = e.big() ? FULL : 0;
        h.put(0, 4).put(size, 4).put(size, 4).put(name.length, 2).put((e.big() ? 20 : 0) + stamp(e), 2);
        raw(h);
        raw(name, 0, name.length);
        Head extra = new Head();
        if (e.big()) extra.put(1, 2).put(16, 2).put(0, 8).put(0, 8);
        stamp(extra, e);
        raw(extra);
        if (!e.folder && e.size == 0 && out != null) startBlock(0);
    }

    private static byte[] name(Entry e) {
        return Names.encode(e.folder ? e.name + "/" : e.name);
    }

    /** Version, flags, method and time are the same in both headers. */
    private static void common(Head h, Entry e) {
        // The sum and the sizes come after the data. Names are UTF-8.
        h.put(e.big() || e.at >= FULL ? 45 : 20, 2).put(e.folder ? 0x0800 : 0x0808, 2).put(e.folder ? 0 : 8, 2);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(Math.max(0, e.modified));
        int year = Math.min(2107, c.get(Calendar.YEAR));
        if (year < 1980) {
            h.put(0, 2).put(1 << 5 | 1, 2);
        } else {
            h.put(c.get(Calendar.HOUR_OF_DAY) << 11 | c.get(Calendar.MINUTE) << 5 | c.get(Calendar.SECOND) / 2, 2);
            h.put((year - 1980) << 9 | (c.get(Calendar.MONTH) + 1) << 5 | c.get(Calendar.DAY_OF_MONTH), 2);
        }
    }

    /** The exact time, which doesn't depend on a time zone as the other one does. */
    private static int stamp(Entry e) {
        return e.modified >= 0 && e.modified / 1000 <= Integer.MAX_VALUE ? 9 : 0;
    }

    private static void stamp(Head h, Entry e) {
        if (stamp(e) > 0) h.put(0x5455, 2).put(5, 2).put(1, 1).put(e.modified / 1000, 4);
    }

    private void startBlock(int length) throws IOException {
        boolean last = left == length;
        raw(new Head().put(last ? 1 : 0, 1).put(length, 2).put(~length & 0xffff, 2));
        block = length;
    }

    void write(byte[] b, int from, int length) throws IOException {
        if (length > left) throw new IOException("The file has grown.");
        crc.update(b, from, length);
        while (length > 0) {
            if (block == 0) startBlock((int) Math.min(BLOCK, left));
            int n = Math.min(block, length);
            raw(b, from, n);
            from += n;
            length -= n;
            block -= n;
            left -= n;
        }
    }

    void end() throws IOException {
        if (left != 0) throw new IOException("The file has shrunk.");
        close(open);
    }

    private void close(Entry e) throws IOException {
        e.crc = crc.getValue();
        int w = e.big() ? 8 : 4;
        if (!e.folder) raw(new Head().put(0x08074b50, 4).put(e.crc, 4).put(e.packed(), w).put(e.size, w));
        all.add(e);
    }

    void finish() throws IOException {
        long start = at;
        for (Entry e : all) {
            byte[] name = name(e);
            Head more = new Head();
            if (e.big()) more.put(e.size, 8).put(e.packed(), 8);
            if (e.at >= FULL) more.put(e.at, 8);
            Head extra = new Head();
            if (more.n > 0) {
                extra.put(1, 2).put(more.n, 2);
                for (int i = 0; i < more.n; i++) extra.put(more.b[i], 1);
            }
            stamp(extra, e);
            Head h = new Head().put(0x02014b50, 4).put(3 << 8 | 45, 2);
            common(h, e);
            h.put(e.crc, 4).put(e.big() ? FULL : e.packed(), 4).put(e.big() ? FULL : e.size, 4);
            h.put(name.length, 2).put(extra.n, 2).put(0, 2).put(0, 2).put(0, 2);
            // Who may do what, as Unix writes it, and the sign for a folder from MS-DOS.
            h.put(e.folder ? 040755L << 16 | 0x10 : 0100644L << 16, 4).put(Math.min(e.at, FULL), 4);
            raw(h);
            raw(name, 0, name.length);
            raw(extra);
        }
        long end = at, size = end - start;
        int count = all.size();
        if (count >= 0xffff || size >= FULL || start >= FULL) {
            raw(new Head().put(0x06064b50, 4).put(44, 8).put(3 << 8 | 45, 2).put(45, 2).put(0, 4).put(0, 4)
                .put(count, 8).put(count, 8).put(size, 8).put(start, 8));
            raw(new Head().put(0x07064b50, 4).put(0, 4).put(end, 8).put(1, 4));
        }
        int n = Math.min(count, 0xffff);
        raw(new Head().put(0x06054b50, 4).put(0, 2).put(0, 2).put(n, 2).put(n, 2)
            .put(Math.min(size, FULL), 4).put(Math.min(start, FULL), 4).put(0, 2));
    }
}
