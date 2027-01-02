package dev.thorfiles.archive;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Files in memory. It counts what is read from it, and it can be out of reach or full. */
public class MemorySource implements FileSource {
    private static final AtomicInteger MADE = new AtomicInteger();

    private final String id = "memory-" + MADE.incrementAndGet();
    public final SortedMap<String, byte[]> files = new TreeMap<>();
    /** Folders besides the top one. */
    final Set<String> folders = new TreeSet<>();
    /** Times of single files and folders. All others have the same. */
    final Map<String, Long> times = new HashMap<>();
    public final Set<Can> can = EnumSet.noneOf(Can.class);
    public final AtomicLong read = new AtomicLong();
    public final AtomicInteger open = new AtomicInteger();
    volatile long time = 1_700_000_000_000L;
    public volatile boolean offline;
    /** Files that are open can't be read any further, but they can be opened again. */
    volatile boolean breaks;
    /** So many bytes can still be written. */
    volatile long room = Long.MAX_VALUE;
    /** So many bytes come at once. */
    volatile int most = Integer.MAX_VALUE;
    /** Called before each read. */
    volatile Runnable before = () -> { };
    /** What is wrong with single files: it is thrown after so many bytes. */
    public final Map<String, SourceException> wrong = new HashMap<>();
    public volatile int wrongAfter;

    /** One file at the top of a source of its own, as the archive that a test opens. */
    static ArchiveSource archive(byte[] file, String name) {
        MemorySource s = new MemorySource();
        s.files.put("/" + name, file);
        return new ArchiveSource(new Spot(s, "/" + name));
    }

    /** A sample, and everything that lies next to it under the same name. */
    static ArchiveSource sample(String name, String... others) throws IOException {
        MemorySource s = new MemorySource();
        s.files.put("/" + name, Mem.sample(name));
        for (String o : others) s.files.put("/" + o, Mem.sample(o));
        return new ArchiveSource(new Spot(s, "/" + name));
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Set<Can> can() {
        return can;
    }

    private void reach() throws IOException {
        if (offline) throw new SourceException(SourceException.Kind.OFFLINE, "The server doesn't answer.");
    }

    @Override
    public synchronized FileItem stat(String path, Stop stop) throws IOException {
        reach();
        if (path.equals("/")) return FileItem.folder("/", -1);
        long t = times.getOrDefault(path, time);
        if (folders.contains(path)) return FileItem.folder(path, t);
        byte[] b = files.get(path);
        return b == null ? null : FileItem.file(path, b.length, t);
    }

    @Override
    public synchronized void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        for (String p : folders) if (FilePath.parent(p).equals(folder)) out.accept(stat(p, stop));
        for (String p : files.keySet()) if (FilePath.parent(p).equals(folder)) out.accept(stat(p, stop));
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        reach();
        byte[] b = files.get(path);
        if (b == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "There is no " + path + ".");
        open.incrementAndGet();
        return new ReadChannel() {
            @Override
            public int read(ByteBuffer to) throws IOException {
                before.run();
                reach();
                if (breaks) throw new SourceException(SourceException.Kind.OFFLINE, "The connection broke.");
                stop.check();
                int end = wrong.containsKey(path) ? Math.min(b.length, wrongAfter) : b.length;
                if (at >= end && wrong.containsKey(path)) throw wrong.get(path);
                if (at >= end) return -1;
                int n = Math.min(most, Math.min(to.remaining(), end - (int) at));
                to.put(b, (int) at, n);
                at += n;
                read.addAndGet(n);
                return n;
            }

            @Override
            public long size() {
                return b.length;
            }

            @Override
            void closed() {
                open.decrementAndGet();
            }
        };
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        reach();
        if (!replace && stat(path, stop) != null) throw new SourceException(SourceException.Kind.EXISTS, path + " is there already.");
        if (stat(FilePath.parent(path), stop) == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "There is no folder for " + path + ".");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        open.incrementAndGet();
        return new FileSink() {
            private boolean closed;

            @Override
            public void write(int v) throws IOException {
                write(new byte[] {(byte) v}, 0, 1);
            }

            @Override
            public void write(byte[] from, int off, int len) throws IOException {
                reach();
                stop.check();
                if ((room -= len) < 0) throw new SourceException(SourceException.Kind.NO_SPACE, "It's full.");
                b.write(from, off, len);
            }

            @Override
            public void commit() {
                synchronized (MemorySource.this) {
                    files.put(path, b.toByteArray());
                }
            }

            @Override
            public void close() {
                if (!closed) open.decrementAndGet();
                closed = true;
            }
        };
    }

    @Override
    public synchronized void makeFolder(String path, Stop stop) throws IOException {
        reach();
        folders.add(path);
    }

    @Override
    public synchronized void move(String from, String to, Stop stop) throws IOException {
        reach();
        if (stat(to, stop) != null) throw new SourceException(SourceException.Kind.EXISTS, to + " is there already.");
        files.put(to, files.remove(from));
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public synchronized void delete(String path, Stop stop) throws IOException {
        reach();
        files.remove(path);
        folders.remove(path);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Space space(String path, Stop stop) {
        return null;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }
}
