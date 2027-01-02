package dev.thorfiles.view;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The files in a zip, as far as documents need them: those of a book, a letter, a sheet. Nothing that the zip says about
 * sizes is believed before it is checked. Belongs to one thread.
 */
final class Zip implements Closeable {
    static final class Entry {
        final String name;
        final long size;
        private final long packed, at;
        private final int method;
        final boolean locked;

        Entry(String name, long size, long packed, long at, int method, boolean locked) {
            this.name = name;
            this.size = size;
            this.packed = packed;
            this.at = at;
            this.method = method;
            this.locked = locked;
        }
    }

    private static final int MOST_FILES = 50_000, MOST_LIST = 32 << 20;
    /** All that one document may unpack. */
    private static final long MOST_ALL = 1L << 30;

    private final SeekableByteChannel in;
    private final Map<String, Entry> all = new LinkedHashMap<>();
    private Map<String, Entry> lower;
    private long unpacked;

    Zip(SeekableByteChannel in, Stop stop) throws IOException {
        this.in = in;
        long size = in.size();
        int tail = (int) Math.min(size, 65_557);
        byte[] b = read(size - tail, tail);
        int end = -1;
        for (int i = tail - 22; i >= 0 && end < 0; i--) if (b[i] == 'P' && b[i + 1] == 'K' && b[i + 2] == 5 && b[i + 3] == 6) end = i;
        if (end < 0) throw damaged();
        ByteBuffer e = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        int count = e.getShort(end + 10) & 0xFFFF;
        long length = e.getInt(end + 12) & 0xFFFFFFFFL, from = e.getInt(end + 16) & 0xFFFFFFFFL;
        if (length > MOST_LIST || count > MOST_FILES) throw new SourceException(SourceException.Kind.TOO_BIG, "This document has too many parts.");
        if (from + length > size) throw damaged();
        ByteBuffer d = ByteBuffer.wrap(read(from, (int) length)).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < count && d.remaining() >= 46; i++) {
            stop.check();
            int p = d.position();
            if (d.getInt(p) != 0x02014B50) throw damaged();
            int n = d.getShort(p + 28) & 0xFFFF, more = (d.getShort(p + 30) & 0xFFFF) + (d.getShort(p + 32) & 0xFFFF);
            if (d.remaining() < 46 + n + more) throw damaged();
            String name = new String(d.array(), p + 46, n, StandardCharsets.UTF_8).replace('\\', '/');
            all.putIfAbsent(name, new Entry(name, d.getInt(p + 24) & 0xFFFFFFFFL, d.getInt(p + 20) & 0xFFFFFFFFL, d.getInt(p + 42) & 0xFFFFFFFFL, d.getShort(p + 10) & 0xFFFF, (d.getShort(p + 8) & 1) != 0));
            d.position(p + 46 + n + more);
        }
    }

    Collection<Entry> entries() {
        return Collections.unmodifiableCollection(all.values());
    }

    /** Null if it isn't there. Some writers mix up large and small letters, so those don't count if nothing else fits. */
    Entry get(String name) {
        Entry e = all.get(name);
        if (e != null) return e;
        if (lower == null) {
            lower = new LinkedHashMap<>();
            for (Entry x : all.values()) lower.putIfAbsent(x.name.toLowerCase(Locale.ROOT), x);
        }
        return lower.get(name.toLowerCase(Locale.ROOT));
    }

    byte[] bytes(Entry e, int most, Stop stop) throws IOException {
        if (e.size > most) throw new SourceException(SourceException.Kind.TOO_BIG, "A part of this document is too large to show.");
        ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(e.size, 1 << 20));
        byte[] b = new byte[1 << 14];
        try (InputStream s = stream(e, most, stop)) {
            for (int n; (n = s.read(b)) > 0; ) out.write(b, 0, n);
        }
        return out.toByteArray();
    }

    /** Reads a part bit by bit. Fails when more comes out than most, whatever the zip said before. */
    InputStream stream(Entry e, long most, Stop stop) throws IOException {
        if (e.locked) throw new SourceException(SourceException.Kind.LOCKED, "This document is locked with a password.");
        if (e.method != 0 && e.method != 8) throw new SourceException(SourceException.Kind.UNSUPPORTED, "This document is packed in a way that can't be read here.");
        ByteBuffer h = ByteBuffer.wrap(read(e.at, 30)).order(ByteOrder.LITTLE_ENDIAN);
        if (h.getInt(0) != 0x04034B50) throw damaged();
        long start = e.at + 30 + (h.getShort(26) & 0xFFFF) + (h.getShort(28) & 0xFFFF);
        return new Unpack(start, e, most, stop);
    }

    private final class Unpack extends InputStream {
        private long at, left;
        private final long most;
        private final Inflater inflater;
        private final byte[] packed = new byte[1 << 15];
        private final Stop stop;
        private long out;
        private boolean over;

        Unpack(long start, Entry e, long most, Stop stop) {
            at = start;
            left = e.packed;
            this.most = most;
            this.stop = stop;
            inflater = e.method == 8 ? new Inflater(true) : null;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (over) return -1;
            int n = 0;
            if (inflater == null) {
                if (left == 0) return end();
                n = (int) Math.min(len, Math.min(left, packed.length));
                fill(n);
                System.arraycopy(packed, 0, b, off, n);
            } else {
                try {
                    while (n == 0) {
                        if (inflater.finished() || inflater.needsDictionary()) return end();
                        if (inflater.needsInput()) {
                            if (left == 0) throw damaged();
                            int more = (int) Math.min(left, packed.length);
                            fill(more);
                            inflater.setInput(packed, 0, more);
                        }
                        n = inflater.inflate(b, off, len);
                    }
                } catch (DataFormatException e) {
                    throw damaged();
                }
            }
            out += n;
            unpacked += n;
            if (out > most || unpacked > MOST_ALL) throw new SourceException(SourceException.Kind.TOO_BIG, "This document is too large to show.");
            return n;
        }

        private int end() {
            over = true;
            return -1;
        }

        private void fill(int n) throws IOException {
            stop.check();
            Zip.this.read(at, ByteBuffer.wrap(packed, 0, n));
            at += n;
            left -= n;
        }

        @Override
        public void close() {
            over = true;
            if (inflater != null) inflater.end();
        }
    }

    private byte[] read(long at, int n) throws IOException {
        byte[] b = new byte[n];
        read(at, ByteBuffer.wrap(b));
        return b;
    }

    private void read(long at, ByteBuffer b) throws IOException {
        in.position(at);
        while (b.hasRemaining()) if (in.read(b) < 0) throw new EOFException("The document ends too early.");
    }

    static SourceException damaged() {
        return new SourceException(SourceException.Kind.DAMAGED, "This document is damaged.");
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
