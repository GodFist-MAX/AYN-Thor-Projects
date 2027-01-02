package dev.thorfiles.apk;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The files in an .apk. It goes by the same rules as Android's own reader, also where a file is built to confuse others:
 * what this app shows has to be what Android installs.
 */
final class ApkFile implements Closeable {
    private static final int END = 0x06054b50, ENTRY = 0x02014b50, FILE = 0x04034b50, END_SIZE = 22, PACKED = 8;
    private static final int LARGEST_LIST = 64 << 20;

    private static final class Entry {
        long head, packed, size;
        int method;
    }

    private final SeekableByteChannel in;
    private final Stop stop;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    final long size;
    /** Where the list of files starts. The signatures stand in front of it. */
    final long list;

    /** Takes the channel over, also if this fails. */
    ApkFile(SeekableByteChannel apk, Stop stop) throws IOException {
        in = apk;
        this.stop = stop;
        try {
            size = in.size();
            if (size < END_SIZE || new Raw(read(0, 4)).i32(0) != FILE) throw foreign();
            int tail = (int) Math.min(size, END_SIZE + 0xFFFF);
            Raw r = new Raw(read(size - tail, tail));
            int at = tail - END_SIZE;
            while (at >= 0 && r.i32(at) != END) at--;
            if (at < 0) throw foreign();
            long end = size - tail + at, length = r.u32(at + 12);
            list = r.u32(at + 16);
            int count = r.u16(at + 10);
            if (end + END_SIZE + r.u16(at + 20) != size || list + length > end) throw Raw.damaged();
            if (length > LARGEST_LIST) throw huge();
            list(new Raw(read(list, (int) length)), count);
        } catch (IOException | RuntimeException | Error e) {
            in.close();
            throw e;
        }
    }

    private static SourceException foreign() {
        return new SourceException(SourceException.Kind.UNSUPPORTED, "This isn't an app package, or only the start of one.");
    }

    private static SourceException huge() {
        return new SourceException(SourceException.Kind.UNSUPPORTED, "A list in this app package is far too long. It looks like a trap.");
    }

    private void list(Raw r, int count) throws IOException {
        long at = 0;
        for (int i = 0; i < count; i++) {
            if (r.i32(at) != ENTRY) throw Raw.damaged();
            Entry e = new Entry();
            e.method = r.u16(at + 10);
            e.packed = r.u32(at + 20);
            e.size = r.u32(at + 24);
            e.head = r.u32(at + 42);
            int name = r.u16(at + 28);
            // Android doesn't install a package that has two files with the same name.
            if (entries.put(r.text(at + 46, name, StandardCharsets.UTF_8), e) != null) {
                throw new SourceException(SourceException.Kind.DAMAGED, "Two files in this app package have the same name. Android doesn't take such a package.");
            }
            at += 46 + name + r.u16(at + 30) + r.u16(at + 32);
        }
    }

    Set<String> names() {
        return Collections.unmodifiableSet(entries.keySet());
    }

    /** Bytes of the package itself. */
    synchronized byte[] read(long from, int n) throws IOException {
        if (from < 0 || n < 0 || from > size - n) throw Raw.damaged();
        ByteBuffer b = ByteBuffer.allocate(n);
        in.position(from);
        while (b.hasRemaining()) {
            stop.check();
            if (in.read(b) < 0) throw Raw.damaged();
        }
        return b.array();
    }

    /** A file in it, or null if there is none with this name. Fails if it has more bytes than that. */
    byte[] file(String name, int most) throws IOException {
        Entry e = entries.get(name);
        if (e == null) return null;
        if (e.size > most || e.packed > most) throw huge();
        Raw head = new Raw(read(e.head, 30));
        if (head.i32(0) != FILE) throw Raw.damaged();
        long from = e.head + 30 + head.u16(26) + head.u16(28);
        // Android takes every method but this one for "not packed", and doesn't look at the sign for a password.
        if (e.method != PACKED) return read(from, (int) e.size);
        byte[] out = new byte[(int) e.size];
        Inflater z = new Inflater(true);
        try {
            z.setInput(read(from, (int) e.packed));
            int n = 0;
            for (int k; n < out.length && (k = z.inflate(out, n, out.length - n)) > 0; ) n += k;
            if (n < out.length) throw Raw.damaged();
            return out;
        } catch (DataFormatException broken) {
            throw Raw.damaged();
        } finally {
            z.end();
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
