package dev.thorfiles.archive;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;

/** Finds out what a file is, whatever its name says, and picks the reader for it. */
final class Opening implements Closeable {
    /** Enough to recognize everything, and the first head of a .tar. */
    private static final int START = 512;
    /** Files of this size and more are slow to read if they have to be read from their start. */
    private static final long LARGE = 32 << 20;

    final Reader reader;
    /** What it is, such as "zip" or "tar.gz". */
    final String kind;
    /** The file's size and time when it was opened. They tell later whether it is still the same one. */
    final long size, modified;
    /** Null if the archive is a single file. */
    final Parts parts;
    /** Everything in it has to be unpacked from the start on, or null. */
    final Packed stream;
    /** The size of all parts together. */
    final long packed;
    /** What ended the list before its end, or null. */
    volatile IOException fault;
    /** Whoever has this reads on in the list. */
    private final ReentrantLock reading = new ReentrantLock();
    private volatile boolean unwanted;
    private boolean closed;
    /** For how many nanoseconds the list was read so far. */
    volatile long spent;

    private Opening(Reader reader, String kind, FileItem item, Parts parts, Packed stream, long packed) {
        this.reader = reader;
        this.kind = kind;
        size = item.size;
        modified = item.modified;
        this.parts = parts;
        this.stream = stream;
        this.packed = packed;
        String lack = parts == null ? null : parts.lack();
        if (lack != null) reader.note(lack + (stream != null ? ". What comes after it can't be read." : ". Files in it can't be opened."));
    }

    /**
     * Reads on in the list for a moment, or waits while another thread does. Returns at the latest when more has been
     * found than these changes.
     */
    void more(long changes, Stop stop) throws IOException {
        if (!reading.tryLock()) {
            synchronized (reader.tree) {
                if (reader.tree.changes() != changes || reader.done()) return;
                try {
                    reader.tree.wait(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new StoppedException();
                }
            }
            return;
        }
        try {
            long start = System.nanoTime(), now = start;
            while (!unwanted && !reader.done() && now - start < 50_000_000) {
                reader.more(stop);
                long then = now;
                now = System.nanoTime();
                spent += now - then;
            }
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            String next = e instanceof Fail.Cut && parts != null ? parts.next : null;
            fault = next == null ? e : Fail.damaged(e.getMessage() + " It goes on in " + (parts.hidden() ? "a part that isn't here." : "“" + next + "”, and that part isn't here."));
        } finally {
            reading.unlock();
            if (unwanted) close();
        }
    }

    /** How far the list has been read, in bytes of the archive. */
    long read() {
        return stream != null ? stream.taken() : reader.place();
    }

    /** Whether looking at any of its files can take long. */
    boolean slow() {
        return stream != null && packed >= LARGE;
    }

    static Opening open(FileSource source, String path, Reader.Setup setup, Stop stop) throws IOException {
        FileItem item = source.stat(path, stop);
        if (item == null || item.folder) throw new SourceException(SourceException.Kind.NOT_FOUND, "This archive isn't there any more.");
        String name = item.name;
        setup.modified = item.modified;
        setup.hidden = source.can().contains(Can.PRIVATE);
        Bytes file = new FileBytes(source, path, item.size);
        Parts parts = Parts.whole(name) == null ? null : Parts.of(source, path, stop);
        int disks = 0;
        // A .zip says at its end how many parts it has, so those can be named that are missing.
        if (parts != null && parts.zip) {
            disks = disks(parts, stop);
            parts = parts.with(disks);
        } else if (parts == null) {
            byte[] first = first(file, stop);
            if (Zip.fits(first) || !known(first) && name.toLowerCase(Locale.ROOT).matches(".*\\.(zipx?|exe)")) disks = disks(file, stop);
            if (disks > 1 && !Zip.begins(first)) {
                parts = Parts.of(source, path, stop);
                if (parts != null) parts = parts.with(disks);
            }
        }
        if (parts != null) {
            file = parts;
            name = parts.name;
        }
        setup.name = name;
        long size = file.size();
        byte[] first;
        try {
            first = first(file, stop);
        } catch (SourceException e) {
            // Without its first part, a .zip still has its list, and the files in the other parts.
            if (e.kind != SourceException.Kind.NOT_FOUND || parts == null || !parts.zip) throw e;
            first = new byte[0];
        }
        if (Zip.fits(first) || disks > 0 || parts != null && parts.zip) return new Opening(new Zip(file, parts, setup), "zip", item, parts, null, size);
        if (SevenZip.fits(first)) return new Opening(new SevenZip(file, setup), "7z", item, parts, null, size);

        String ending = FilePath.ending(name);
        Decoder.Codec c = codec(first, file, ending, stop);
        if (c != null) {
            Packed stream = new Packed(c, budget(c), 2);
            try {
                String kind = Gunzip.fits(first) ? "gz" : Bunzip.fits(first) ? "bz2" : Xz.fits(first) ? "xz" : "lzma";
                Bytes all = new PackedBytes(stream, -1, setup.way);
                byte[] inner = first(all, stop);
                if (Tar.fits(inner) || Tar.empty(inner) && tar(name)) return new Opening(new Tar(all, stream, setup), "tar." + kind, item, parts, stream, size);
                Gunzip.Head head = null;
                if (kind.equals("gz")) {
                    try (Feed in = file.feed(stop)) {
                        head = Gunzip.head(in);
                    }
                }
                return new Opening(new Single(all, stream, head, setup), kind, item, parts, stream, size);
            } catch (IOException | RuntimeException | Error e) {
                stream.close();
                throw e;
            }
        }
        if (Tar.fits(first) || Tar.empty(first) && ending.equals("tar")) return new Opening(new Tar(file, null, setup), "tar", item, parts, null, size);
        throw unknown(first, size);
    }

    private static int disks(Bytes file, Stop stop) throws IOException {
        try (Feed in = file.feed(stop)) {
            return Zip.disks(in);
        } catch (SourceException e) {
            // The last part is missing itself.
            if (e.kind != SourceException.Kind.NOT_FOUND) throw e;
            return 0;
        }
    }

    private static boolean tar(String name) {
        String low = name.toLowerCase(Locale.ROOT);
        return low.contains(".tar.") || FilePath.ending(low).startsWith("t");
    }

    private static boolean known(byte[] first) {
        return SevenZip.fits(first) || Gunzip.fits(first) || Bunzip.fits(first) || Xz.fits(first) || Tar.fits(first);
    }

    private static byte[] first(Bytes file, Stop stop) throws IOException {
        try (Feed in = file.feed(stop)) {
            byte[] b = new byte[START];
            int n = 0;
            for (int k; n < START && (k = in.read(b, n, START - n)) > 0; n += k) stop.check();
            return n == START ? b : Arrays.copyOf(b, n);
        }
    }

    private static Decoder.Codec codec(byte[] first, Bytes file, String ending, Stop stop) throws IOException {
        if (Gunzip.fits(first)) return Codecs.gunzip(file);
        if (Bunzip.fits(first)) return Codecs.bunzip(file);
        if (Xz.fits(first)) return Codecs.xz(file);
        // .lzma has nothing that would mark it, so its name has to say it too.
        if (!ending.equals("lzma") && !ending.equals("tlz") || first.length < 13) return null;
        long dictionary = Feed.u32(first, 1), size = Feed.i64(first, 5);
        if ((first[0] & 0xFF) >= 225 || size < -1) return null;
        return Codecs.lzma(file.piece(13, Math.max(0, file.size() - 13)), first[0] & 0xFF, (int) Math.min(dictionary, Integer.MAX_VALUE - 64), size);
    }

    /** Marks of LZMA hold megabytes each, those of the others a few ten thousand bytes. */
    private static int budget(Decoder.Codec c) {
        long memory = Runtime.getRuntime().maxMemory();
        return (int) (c.gap() > 1 << 20 ? Math.min(48 << 20, memory / 10) : Math.min(16 << 20, memory / 20));
    }

    private static SourceException unknown(byte[] b, long size) {
        String what = Feed.starts(b, 'R', 'a', 'r', '!', 0x1A, 7) ? "a RAR archive" : Feed.starts(b, 0x28, 0xB5, 0x2F, 0xFD) ? "a file packed with Zstandard"
                : Feed.starts(b, 4, 0x22, 0x4D, 0x18) ? "a file packed with LZ4" : Feed.starts(b, 'M', 'S', 'C', 'F') ? "a CAB archive"
                : Feed.starts(b, '!', '<', 'a', 'r', 'c', 'h', '>') ? "an AR archive" : Feed.starts(b, 0x1F, 0x9D) ? "a file packed with “compress”"
                : Feed.starts(b, 0x60, 0xEA) ? "an ARJ archive" : b.length > 6 && b[2] == '-' && b[3] == 'l' && b[6] == '-' ? "an LHA archive" : null;
        if (size == 0) return Fail.damaged("This file is empty.");
        if (what != null) return Fail.unsupported("This is " + what + ". This app can't read those.");
        return Fail.unsupported("This isn't an archive that this app knows, or its start is damaged.");
    }

    /** If somebody is reading the list right now, that one closes it. Files that are open stay so. */
    @Override
    public void close() {
        unwanted = true;
        if (!reading.tryLock()) return;
        try {
            if (closed) return;
            closed = true;
            reader.close();
            if (stream != null) stream.close();
        } catch (IOException ignored) {
            // It was only read from.
        } finally {
            reading.unlock();
        }
    }
}
