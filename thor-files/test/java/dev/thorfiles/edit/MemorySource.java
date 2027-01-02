package dev.thorfiles.edit;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

/** Files in memory, to test what reads and writes through the storage interface. */
public class MemorySource implements FileSource {
    private final String id;
    private final Map<String, byte[]> files = new TreeMap<>();
    private final Map<String, Long> times = new TreeMap<>();
    private long clock = 1_700_000_000_000L;
    /** Writing fails after this many bytes; -1: never. */
    public int breakAfter = -1;
    /** At most this many bytes come back from one read, as from a server. */
    public int most = 1 << 20;

    public MemorySource(String id) {
        this.id = id;
    }

    public void put(String path, byte[] b) {
        files.put(path, b);
        times.put(path, clock += 1000);
    }

    public byte[] get(String path) {
        return files.get(path);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Set<Can> can() {
        return EnumSet.of(Can.WRITE);
    }

    private FileItem item(String path) {
        return FileItem.file(path, files.get(path).length, times.get(path));
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        return files.containsKey(path) ? item(path) : null;
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) {
        String start = folder.endsWith("/") ? folder : folder + "/";
        for (String p : files.keySet()) if (p.startsWith(start) && p.indexOf('/', start.length()) < 0) out.accept(item(p));
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        byte[] b = files.get(path);
        if (b == null) throw new SourceException(SourceException.Kind.NOT_FOUND, path);
        return new Channel(b, most);
    }

    /** Reads from bytes in memory. */
    public static final class Channel implements SeekableByteChannel {
        private final byte[] b;
        private final int most;
        private long at;
        private boolean open = true;

        public Channel(byte[] b, int most) {
            this.b = b;
            this.most = most;
        }

        @Override
        public int read(ByteBuffer into) {
            if (at >= b.length) return -1;
            int n = (int) Math.min(Math.min(into.remaining(), most), b.length - at);
            into.put(b, (int) at, n);
            at += n;
            return n;
        }

        @Override
        public int write(ByteBuffer from) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long position() {
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) {
            at = to;
            return this;
        }

        @Override
        public long size() {
            return b.length;
        }

        @Override
        public SeekableByteChannel truncate(long size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isOpen() {
            return open;
        }

        @Override
        public void close() {
            open = false;
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        if (!replace && files.containsKey(path)) throw new SourceException(SourceException.Kind.EXISTS, path);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        return new FileSink() {
            @Override
            public void write(int c) throws IOException {
                write(new byte[]{(byte) c}, 0, 1);
            }

            @Override
            public void write(byte[] c, int off, int len) throws IOException {
                if (breakAfter >= 0 && b.size() + len > breakAfter) throw new SourceException(SourceException.Kind.NO_SPACE, path);
                b.write(c, off, len);
            }

            @Override
            public void commit() {
                put(path, b.toByteArray());
            }
        };
    }

    @Override
    public void makeFolder(String path, Stop stop) {
    }

    @Override
    public void move(String from, String to, Stop stop) {
        files.put(to, files.remove(from));
        times.put(to, times.remove(from));
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) {
        files.remove(path);
        times.remove(path);
    }

    @Override
    public void setTime(String path, long modified, Stop stop) {
        times.put(path, modified);
    }

    @Override
    public Space space(String path, Stop stop) {
        return null;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }

    @Override
    public void close() {
    }
}
