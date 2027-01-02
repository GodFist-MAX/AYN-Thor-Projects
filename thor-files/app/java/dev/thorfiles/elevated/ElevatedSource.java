package dev.thorfiles.elevated;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StopSwitch;
import dev.thorfiles.fs.StoppedException;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The whole device from "/", as Shizuku's or root's rights show it. A {@link Worker} in another process does the work,
 * and everything goes through its {@link Line}. Before something outside the user's own files and those of apps is
 * changed, it asks.
 */
final class ElevatedSource implements FileSource {
    /** The way to a worker. */
    interface Way {
        /** The line to it. Starts the worker first if there is none, and throws a SourceException that says why it can't. */
        Line line(Stop stop) throws IOException;
    }

    /** Asks the user. The area is the part of the device that the yes counts for, such as "/system". */
    interface Question {
        boolean may(String area, String path, Stop stop) throws IOException;
    }

    private static final Set<Can> CAN = Collections.unmodifiableSet(EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.SPACE));
    /** The folder that the trash of a volume lies in. */
    private static final String OWN = ".thorfiles";
    /** So many messages with a piece of a file fit into the room that Android has for them, with some left for others. */
    private static final Semaphore BIG = new Semaphore(4, true);

    private final String id, name, lost;
    private final Way way;
    private final Question question;
    /** Held while a question is open, so that there is one at a time. Nothing else waits for it. */
    private final Object asking = new Object();
    /** What the user has agreed to, for as long as some long work goes on. Guarded by itself, as is the next one. */
    private final Set<String> allowed = new HashSet<>();
    private int working;

    /** Lost is the sentence for a worker that doesn't answer any more. */
    ElevatedSource(String id, String name, String lost, Way way, Question question) {
        this.id = id;
        this.name = name;
        this.lost = lost;
        this.way = way;
        this.question = question;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public Set<Can> can() {
        return CAN;
    }

    // Calls.

    /** The worker wants the user's yes first. */
    private static final class Asked extends IOException {
        final String area, path;

        Asked(String area, String path) {
            this.area = area;
            this.path = path;
        }
    }

    private interface Pages {
        void page(DataInputStream page) throws IOException;
    }

    private DataInputStream call(Line line, int what, Wire.Body body, Pages pages, Stop stop) throws IOException {
        stop.check();
        byte[] call = Wire.message(what, body), answer;
        boolean big = what == Wire.READ || what == Wire.WRITE;
        Throwable[] failed = {null};
        if (big) BIG.acquireUninterruptibly();
        try {
            answer = line.send(call, pages == null ? null : page -> {
                if (stop.stopped() || failed[0] != null) return false;
                try {
                    pages.page(new DataInputStream(new ByteArrayInputStream(page)));
                } catch (IOException | RuntimeException | Error e) {
                    // It belongs to the one who called, and not into the other process.
                    failed[0] = e;
                }
                return failed[0] == null;
            });
        } catch (IOException e) {
            throw new SourceException(SourceException.Kind.OFFLINE, lost, e);
        } finally {
            if (big) BIG.release();
        }
        if (failed[0] instanceof IOException) throw (IOException) failed[0];
        if (failed[0] instanceof RuntimeException) throw (RuntimeException) failed[0];
        if (failed[0] instanceof Error) throw (Error) failed[0];
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(answer));
        int how = in.readByte();
        switch (how) {
            case Wire.DONE:
                return in;
            case Wire.FAILED:
                throw new SourceException(SourceException.Kind.valueOf(in.readUTF()), in.readUTF());
            case Wire.ASK:
                throw new Asked(in.readUTF(), in.readUTF());
            case Wire.STOPPED:
                throw new StoppedException();
            default:
                throw new IOException("no such answer: " + how);
        }
    }

    private DataInputStream call(int what, Wire.Body body, Stop stop) throws IOException {
        return call(way.line(stop), what, body, null, stop);
    }

    /** A call that changes something. The body doesn't bring what is allowed, that goes behind it. */
    private DataInputStream change(Line line, int what, Wire.Body body, Stop stop) throws IOException {
        Set<String> may;
        synchronized (allowed) {
            may = new HashSet<>(allowed);
        }
        while (true) {
            try {
                return call(line, what, out -> {
                    body.to(out);
                    Wire.texts(out, may);
                }, null, stop);
            } catch (Asked e) {
                if (!may.add(e.area)) throw new IOException("asked twice about " + e.area);
                agree(e.area, e.path, stop);
            }
        }
    }

    private void agree(String area, String path, Stop stop) throws IOException {
        synchronized (asking) {
            synchronized (allowed) {
                // Another file of the same work has asked meanwhile.
                if (allowed.contains(area)) return;
            }
            if (!question.may(area, path, stop)) {
                throw new SourceException(SourceException.Kind.DENIED, "“" + FilePath.name(path) + "” was left as it is, because you said no.");
            }
            synchronized (allowed) {
                if (working > 0) allowed.add(area);
            }
        }
    }

    /** One yes is enough for all the files of one piece of work. */
    @Override
    public Closeable busy() {
        synchronized (allowed) {
            working++;
        }
        AtomicBoolean over = new AtomicBoolean();
        return () -> {
            if (over.getAndSet(true)) return;
            synchronized (allowed) {
                if (--working == 0) allowed.clear();
            }
        };
    }

    // Reading.

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        DataInputStream in = call(Wire.STAT, out -> out.writeUTF(path), stop);
        return in.readBoolean() ? Wire.item(in, path) : null;
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        call(way.line(stop), Wire.LIST, o -> o.writeUTF(folder), page -> {
            while (page.available() > 0) {
                stop.check();
                out.accept(Wire.item(page, FilePath.join(folder, page.readUTF())));
            }
        }, stop);
        stop.check();
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        Line line = way.line(stop);
        DataInputStream in = call(line, Wire.OPEN, out -> out.writeUTF(path), null, stop);
        return new Opened(line, in.readInt(), in.readLong(), stop);
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        DataInputStream in = call(Wire.SPACE, out -> out.writeUTF(path), stop);
        Space s = new Space(in.readLong(), in.readLong(), in.readLong());
        return s.total <= 0 ? null : s;
    }

    /** Nobody tells about changes that others make. */
    @Override
    public Closeable watch(String folder, Runnable changed) {
        return null;
    }

    @Override
    public String volume(String path) {
        return Free.volume(path);
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        DataInputStream in = call(Wire.FOLLOW, out -> out.writeUTF(link), stop);
        return in.readBoolean() ? in.readUTF() : null;
    }

    /** Closes a file in the other process. If that is gone, its files are closed already. */
    private void shut(Line line, int number) {
        try {
            call(line, Wire.CLOSE, out -> out.writeInt(number), null, Stop.NEVER);
        } catch (IOException ignored) {
            // Nothing is left to close.
        }
    }

    private final class Opened implements SeekableByteChannel {
        private final Line line;
        private final int number;
        private final long size;
        private final Stop stop;
        /** What was read last, and where in the file it starts. */
        private ByteBuffer piece = ByteBuffer.allocate(0);
        private long start, at;
        private boolean closed;

        Opened(Line line, int number, long size, Stop stop) {
            this.line = line;
            this.number = number;
            this.size = size;
            this.stop = stop;
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            need();
            stop.check();
            if (!to.hasRemaining()) return 0;
            if (at < start || at >= start + piece.limit()) {
                // Whoever goes on where the last piece ended wants a lot. Everybody else gets what they ask for.
                int length = at == start + piece.limit() ? Wire.PIECE : Math.min(Wire.PIECE, Math.max(to.remaining(), 16 * 1024));
                DataInputStream in = call(line, Wire.READ, out -> {
                    out.writeInt(number);
                    out.writeLong(at);
                    out.writeInt(length);
                }, null, stop);
                byte[] got = new byte[in.available()];
                in.readFully(got);
                piece = ByteBuffer.wrap(got);
                start = at;
                if (got.length == 0) return -1;
            }
            piece.position((int) (at - start));
            int n = Math.min(to.remaining(), piece.remaining());
            ByteBuffer part = piece.slice();
            part.limit(n);
            to.put(part);
            at += n;
            return n;
        }

        private void need() throws ClosedChannelException {
            if (closed) throw new ClosedChannelException();
        }

        @Override
        public int write(ByteBuffer from) {
            throw new NonWritableChannelException();
        }

        @Override
        public long position() throws IOException {
            need();
            return at;
        }

        @Override
        public SeekableByteChannel position(long to) throws IOException {
            need();
            if (to < 0) throw new IllegalArgumentException("position " + to);
            at = to;
            return this;
        }

        @Override
        public long size() throws IOException {
            need();
            return size;
        }

        @Override
        public SeekableByteChannel truncate(long to) {
            throw new NonWritableChannelException();
        }

        @Override
        public boolean isOpen() {
            return !closed;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            shut(line, number);
        }
    }

    // Changing.

    /**
     * Locks what keeps its files where something is about to change, or below that, such as an open vault. It can't notice
     * the change by itself: Android's shared storage goes on showing what was there. Nobody can unlock it until the
     * result is closed.
     */
    private static Closeable lockKept(String... paths) throws IOException {
        List<Closeable> locks = new ArrayList<>();
        Closeable all = () -> {
            for (Closeable c : locks) c.close();
        };
        // This may be part of the very work that uses it, so it never waits.
        StopSwitch now = new StopSwitch();
        now.stop();
        try {
            for (FileSource s : Sources.open()) {
                File kept = s.keptIn();
                if (kept == null || !isNear(kept.getPath(), paths)) continue;
                try {
                    locks.add(s.lock(now));
                } catch (StoppedException e) {
                    throw new SourceException(SourceException.Kind.DENIED, "“" + s.name() + "” keeps its files there and is in use. Try it again when that is done.", e);
                }
            }
        } catch (IOException | RuntimeException e) {
            all.close();
            throw e;
        }
        return all;
    }

    /** Whether one of the paths is the folder, lies in it, or is one above it. */
    private static boolean isNear(String folder, String... paths) {
        String f = same(folder);
        if (f == null) return false;
        for (String path : paths) {
            String p = same(path);
            if (p != null && (FilePath.isIn(f, p) || FilePath.isIn(p, f))) return true;
        }
        return false;
    }

    /** The same text for all the ways to one place. Cards and the shared storage don't tell capitals from small letters. */
    private static String same(String path) {
        String shown = Free.shown(path);
        return shown == null ? null : shown.toLowerCase(Locale.ROOT);
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        Line line = way.line(stop);
        Closeable kept = lockKept(path);
        try {
            DataInputStream in = change(line, Wire.PUT, out -> {
                out.writeUTF(path);
                out.writeLong(size);
                out.writeBoolean(replace);
            }, stop);
            return new Sink(line, in.readInt(), FilePath.join(FilePath.parent(path), in.readUTF()), stop, kept);
        } catch (IOException | RuntimeException e) {
            kept.close();
            throw e;
        }
    }

    private final class Sink extends FileSink {
        private final Line line;
        private final int number;
        private final String part;
        private final Stop stop;
        private final Closeable kept;
        private final byte[] piece = new byte[Wire.PIECE];
        private int filled;
        private boolean closed;

        Sink(Line line, int number, String part, Stop stop, Closeable kept) {
            this.line = line;
            this.number = number;
            this.part = part;
            this.stop = stop;
            this.kept = kept;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            stop.check();
            while (len > 0) {
                int n = Math.min(len, piece.length - filled);
                System.arraycopy(b, off, piece, filled, n);
                filled += n;
                off += n;
                len -= n;
                if (filled == piece.length) send();
            }
        }

        private void send() throws IOException {
            if (filled == 0) return;
            call(line, Wire.WRITE, out -> {
                out.writeInt(number);
                out.write(piece, 0, filled);
            }, null, stop);
            filled = 0;
        }

        @Override
        public void setTime(long modified) throws IOException {
            call(line, Wire.TIME_OF_NEW, out -> {
                out.writeInt(number);
                out.writeLong(modified);
            }, null, stop);
        }

        @Override
        public String part() {
            return part;
        }

        @Override
        public void commit() throws IOException {
            send();
            call(line, Wire.COMMIT, out -> out.writeInt(number), null, stop);
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            shut(line, number);
            kept.close();
        }
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        // Only the user's own storage has a trash. Android's folders stay free of it, and a question about it would puzzle.
        if (FilePath.name(path).equals(OWN) && Free.shared(path) == null) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, "There is no trash in this part of the device.");
        }
        Line line = way.line(stop);
        try (Closeable kept = lockKept(path)) {
            change(line, Wire.MAKE_FOLDER, out -> out.writeUTF(path), stop);
        }
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        Line line = way.line(stop);
        try (Closeable kept = lockKept(from, to)) {
            change(line, Wire.MOVE, out -> {
                out.writeUTF(from);
                out.writeUTF(to);
            }, stop);
        }
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        Line line = way.line(stop);
        try (Closeable kept = lockKept(path)) {
            change(line, Wire.DELETE, out -> out.writeUTF(path), stop);
        }
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        change(way.line(stop), Wire.SET_TIME, out -> {
            out.writeUTF(path);
            out.writeLong(modified);
        }, stop);
    }
}
