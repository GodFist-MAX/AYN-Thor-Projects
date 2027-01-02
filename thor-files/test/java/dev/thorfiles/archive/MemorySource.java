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

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.EnumSet;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Files in memory, all in one folder. It counts what is read from it, and it can be out of reach. */
final class MemorySource implements FileSource {
    final SortedMap<String, byte[]> files = new TreeMap<>();
    final Set<Can> can = EnumSet.noneOf(Can.class);
    final AtomicLong read = new AtomicLong();
    final AtomicInteger open = new AtomicInteger();
    volatile long time = 1_700_000_000_000L;
    volatile boolean offline;
    /** Called before each read. */
    volatile Runnable before = () -> { };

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
        return "memory";
    }

    @Override
    public Set<Can> can() {
        return can;
    }

    private void reach() throws IOException {
        if (offline) throw new SourceException(SourceException.Kind.OFFLINE, "The server doesn't answer.");
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        reach();
        if (path.equals("/")) return FileItem.folder("/", -1);
        byte[] b = files.get(path);
        return b == null ? null : FileItem.file(path, b.length, time);
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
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
                stop.check();
                if (at >= b.length) return -1;
                int n = Math.min(to.remaining(), b.length - (int) at);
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
    public FileSink write(String path, long size, boolean replace, Stop stop) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void makeFolder(String path, Stop stop) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void move(String from, String to, Stop stop) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) {
        throw new UnsupportedOperationException();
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
