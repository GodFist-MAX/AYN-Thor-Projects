package dev.thorfiles.net;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Consumer;

/** A server with SSH's file transfer. */
public final class SftpSource extends NetSource implements Pool.Maker<SftpLink> {
    private interface Job<T> {
        T on(SftpLink link) throws IOException;
    }

    /** How much may be on its way at once. */
    private static final int AHEAD = 4 << 20;
    private static final int BEHIND = 2 << 20;
    /** The server copies inside itself in pieces of this size, so that it can do other things in between. */
    private static final long COPY = 64L << 20;

    private final Shared<SftpLink> shared = new Shared<>(this);
    private final Ssh ssh;

    public SftpSource(Server server, Secrets secrets) {
        super(server, secrets);
        ssh = new Ssh(this.server, secrets);
    }

    @Override
    public Set<Can> can() {
        return Collections.unmodifiableSet(EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.SET_TIME, Can.SPACE, Can.FAR));
    }

    @Override
    public SftpLink make(Stop stop) throws IOException {
        try {
            return ssh.connect(stop);
        } catch (IOException e) {
            throw explain(e, stop);
        }
    }

    @Override
    public boolean alive(SftpLink link) {
        if (!link.works()) return false;
        try {
            link.path(link.ask(new SshPacket(SftpLink.REALPATH, 8), "."), Stop.NEVER);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** @param again the call changes nothing, so that it can run once more if the connection breaks */
    private <T> T with(Stop stop, boolean again, String path, Job<T> job) throws IOException {
        for (int n = 0;; n++) {
            SftpLink link = shared.take(stop);
            try {
                return job.on(link);
            } catch (IOException e) {
                IOException known = explain(path, e, stop);
                if (!Wire.lost(known)) throw known;
                shared.drop(link);
                if (!again || n > 0) throw known;
            } finally {
                shared.give(link);
            }
        }
    }

    private IOException explain(String path, IOException e, Stop stop) {
        return explain(e instanceof SftpLink.Refused && !stop.stopped() ? said((SftpLink.Refused) e, path) : e, stop);
    }

    private static SourceException said(SftpLink.Refused e, String path) {
        switch (e.code) {
            case SftpLink.NO_FILE:
            case 10:
                return missing(path);
            case SftpLink.DENIED:
            case 12:
                return new SourceException(Kind.DENIED, "The server doesn't allow this for " + quoted(path) + ".", e);
            case SftpLink.BAD_MESSAGE:
            case 20:
                return new SourceException(Kind.BAD_NAME, "The server doesn't take the name " + quoted(path) + ".", e);
            case SftpLink.UNKNOWN:
                return new SourceException(Kind.UNSUPPORTED, "This server can't do that.", e);
            case 11:
                return exists(path);
            case 14:
            case 15:
                return full(e);
            case 18:
                return notEmpty(path);
            default:
                return new SourceException(Kind.UNSUPPORTED, "The server couldn't do this for " + quoted(path) + ".", e);
        }
    }

    private static SourceException full(Throwable e) {
        return new SourceException(Kind.NO_SPACE, "The server has no room left.", e);
    }

    private static SshPacket packet(int type) {
        return new SshPacket(type, 256);
    }

    private static void run(SftpLink link, int type, String path) throws IOException {
        link.run(link.ask(packet(type), path), Stop.NEVER);
    }

    private static FileItem item(String path, SftpLink.Attributes a) {
        if (a.folder()) return FileItem.folder(path, a.modified);
        return new FileItem(path, false, a.link(), a.special() ? 0 : a.size, a.modified);
    }

    /** What is there, without following a link. Null if nothing is. */
    private static SftpLink.Attributes look(SftpLink link, String path, boolean follow, Stop stop) throws IOException {
        try {
            return link.attributes(link.ask(packet(follow ? SftpLink.STAT : SftpLink.LSTAT), path), stop);
        } catch (SftpLink.Refused e) {
            if (e.code == SftpLink.NO_FILE || e.code == 10) return null;
            throw e;
        }
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        String p = clean(path);
        return with(stop, true, p, link -> {
            SftpLink.Attributes a = look(link, p, false, stop);
            return a == null ? null : item(p, a);
        });
    }

    @Override
    public void list(String folder, Consumer<FileItem> each, Stop stop) throws IOException {
        String f = clean(folder);
        with(stop, true, f, link -> {
            try {
                link.list(f, (name, a) -> {
                    if (!name.equals(".") && !name.equals("..") && FilePath.isName(name)) each.accept(item(FilePath.join(f, name), a));
                }, stop);
            } catch (SftpLink.Refused e) {
                SftpLink.Attributes a = look(link, f, true, stop);
                if (a != null && !a.folder()) throw new SourceException(Kind.NOT_FOUND, quoted(f) + " isn't a folder.");
                throw e;
            }
            return null;
        });
    }

    @Override
    public String follow(String path, Stop stop) throws IOException {
        String p = clean(path);
        return with(stop, true, p, link -> {
            SftpLink.Attributes a = look(link, p, false, stop);
            if (a == null || !a.link()) return null;
            try {
                String real = FilePath.clean(link.path(link.ask(packet(SftpLink.REALPATH), p), stop));
                return real == null || real.equals(p) || look(link, real, false, stop) == null ? null : real;
            } catch (SftpLink.Refused e) {
                return null;
            }
        });
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        String p = clean(path);
        SftpLink.Attributes at = with(stop, true, p, link -> {
            SftpLink.Attributes a = look(link, p, true, stop);
            if (a == null) throw missing(p);
            if (a.folder()) throw isFolder(p);
            if (a.special()) throw new SourceException(Kind.UNSUPPORTED, quoted(p) + " isn't a real file.");
            return a;
        });
        int block = with(stop, true, p, link -> link.read);
        return new BlockChannel(new BlockChannel.Door() {
            private boolean again;

            @Override
            public BlockChannel.Feed open() throws IOException {
                SftpLink link = shared.take(stop);
                boolean good = false;
                byte[] handle = null;
                try {
                    handle = link.handle(link.ask(packet(SftpLink.OPEN), b -> b.put(Names.encode(p)).put32(SftpLink.FOR_READING).put32(0)), stop);
                    if (again) {
                        byte[] h = handle;
                        SftpLink.Attributes now = link.attributes(link.ask(packet(SftpLink.FSTAT), b -> b.put(h)), stop);
                        if (now.size != at.size || now.modified != at.modified) throw changed(p);
                    }
                    again = good = true;
                    return new Reading(link, handle);
                } finally {
                    if (!good) {
                        if (handle != null) link.close(handle);
                        shared.give(link);
                    }
                }
            }

            @Override
            public IOException explain(IOException e) {
                return SftpSource.this.explain(p, e, stop);
            }
        }, Math.max(0, at.size), block, Math.max(4, AHEAD / block), stop);
    }

    private final class Reading implements BlockChannel.Feed {
        private final SftpLink link;
        private final byte[] handle;

        Reading(SftpLink link, byte[] handle) {
            this.link = link;
            this.handle = handle;
        }

        @Override
        public Piece ask(long position, int length) throws IOException {
            return link.ask(packet(SftpLink.READ), p -> p.put(handle).put64(position).put32(length));
        }

        @Override
        public void close() {
            link.close(handle);
            if (link.works()) shared.give(link);
            else shared.drop(link);
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path), folder = FilePath.parent(p);
        String part = FilePath.join(folder, FileSink.partName());
        SftpLink.Attributes[] old = {null};
        int block = with(stop, true, p, link -> {
            old[0] = look(link, p, false, stop);
            return link.write;
        });
        if (old[0] != null && (!replace || old[0].folder())) throw exists(p);
        return new BlockSink(new BlockSink.Door() {
            private boolean again;

            @Override
            public BlockSink.Feed open(long from) throws IOException {
                SftpLink link = shared.take(stop);
                boolean good = false;
                try {
                    int how = SftpLink.FOR_WRITING | (again ? 0 : SftpLink.MAKE | SftpLink.ONLY_NEW);
                    byte[] handle = link.handle(link.ask(packet(SftpLink.OPEN), b -> b.put(Names.encode(part)).put32(how).put32(0)), stop);
                    if (again && !has(link, handle, from)) {
                        link.close(handle);
                        throw cut(p);
                    }
                    again = good = true;
                    return new Writing(link, handle);
                } catch (SftpLink.Refused e) {
                    if (!again && e.code != SftpLink.DENIED && look(link, folder, true, stop) == null) throw missing(folder);
                    throw e;
                } finally {
                    if (!good) shared.give(link);
                }
            }

            private boolean has(SftpLink link, byte[] handle, long from) throws IOException {
                return link.attributes(link.ask(packet(SftpLink.FSTAT), b -> b.put(handle)), stop).size >= from;
            }

            @Override
            public void finish(BlockSink.Feed feed, long count, long time) throws IOException {
                ((Writing) feed).finish(count, time, old[0], p, stop);
            }

            @Override
            public void place() throws IOException {
                SftpSource.this.place(part, p, replace, stop);
            }

            @Override
            public void discard() {
                sweep(() -> with(Stop.NEVER, true, part, link -> {
                    try {
                        run(link, SftpLink.REMOVE, part);
                        return Left.GONE;
                    } catch (SftpLink.Refused e) {
                        return e.code == SftpLink.NO_FILE ? Left.NOTHING_THERE : Left.STILL_THERE;
                    }
                }), true);
            }

            @Override
            public IOException explain(IOException e) {
                if (e instanceof SftpLink.Refused && ((SftpLink.Refused) e).code == SftpLink.FAILED && !stop.stopped() && isFull(folder)) {
                    return full(e);
                }
                return SftpSource.this.explain(p, e, stop);
            }
        }, p, part, size, block, Math.max(4, BEHIND / block), stop);
    }

    /** OpenSSH says only that something failed. */
    private boolean isFull(String folder) {
        try {
            Space s = space(folder, Stop.NEVER);
            return s != null && s.free < 1 << 20;
        } catch (IOException e) {
            return false;
        }
    }

    private final class Writing implements BlockSink.Feed {
        private final SftpLink link;
        private byte[] handle;

        Writing(SftpLink link, byte[] handle) {
            this.link = link;
            this.handle = handle;
        }

        @Override
        public Piece send(long position, byte[] bytes, int length) throws IOException {
            return link.ask(new SshPacket(SftpLink.WRITE, length + 300), p -> p.put(handle).put64(position).put(bytes, 0, length));
        }

        /** @param old the file that this one replaces, whose permissions it gets */
        void finish(long count, long time, SftpLink.Attributes old, String path, Stop stop) throws IOException {
            if (link.has("fsync@openssh.com")) {
                link.run(link.ask(packet(SftpLink.EXTENDED), p -> p.put("fsync@openssh.com").put(handle)), stop, Wire.LONG);
            }
            long there = link.attributes(link.ask(packet(SftpLink.FSTAT), p -> p.put(handle)), stop).size;
            if (there != count) throw cut(path);
            boolean mode = old != null && old.is(0100000);
            if (mode) set(p -> p.put32(SftpLink.MODE).put32(old.mode & 0777), stop);
            if (time >= 0) set(p -> p.put32(SftpLink.TIMES).put32(System.currentTimeMillis() / 1000).put32(time / 1000), stop);
            byte[] h = handle;
            handle = null;
            link.run(link.ask(packet(SftpLink.CLOSE), p -> p.put(h)), stop);
        }

        private void set(SftpLink.Rest rest, Stop stop) throws IOException {
            try {
                link.run(link.ask(packet(SftpLink.FSETSTAT), p -> rest.put(p.put(handle))), stop);
            } catch (SftpLink.Refused e) {
                // The file is complete without it.
            }
        }

        @Override
        public void close() {
            if (handle != null) link.close(handle);
            if (link.works()) shared.give(link);
            else shared.drop(link);
        }
    }

    private void place(String part, String path, boolean replace, Stop stop) throws IOException {
        if (replace && with(stop, true, path, link -> {
            if (!link.has("posix-rename@openssh.com")) return false;
            try {
                link.run(link.ask(packet(SftpLink.EXTENDED), p -> p.put("posix-rename@openssh.com").put(Names.encode(part)).put(Names.encode(path))), stop);
                return true;
            } catch (SftpLink.Refused e) {
                // After a break, the first try may have worked.
                if (look(link, part, false, stop) == null && look(link, path, false, stop) != null) return true;
                throw e;
            }
        })) return;
        swap(part, path, replace, new Mover() {
            @Override
            public boolean there(String p) throws IOException {
                return with(Stop.NEVER, true, p, link -> look(link, p, false, Stop.NEVER)) != null;
            }

            @Override
            public void move(String from, String to) throws IOException {
                with(Stop.NEVER, false, to, link -> {
                    rename(link, from, to, Stop.NEVER);
                    return null;
                });
            }

            @Override
            public void remove(String p) throws IOException {
                with(Stop.NEVER, true, p, link -> {
                    run(link, SftpLink.REMOVE, p);
                    return null;
                });
            }
        });
    }

    private static void rename(SftpLink link, String from, String to, Stop stop) throws IOException {
        link.run(link.ask(packet(SftpLink.RENAME), p -> p.put(Names.encode(from)).put(Names.encode(to))), stop);
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        String p = clean(path);
        with(stop, false, p, link -> {
            // Some servers say yes to a folder that is there already.
            if (look(link, p, false, stop) != null) throw exists(p);
            try {
                link.run(link.ask(packet(SftpLink.MKDIR), b -> b.put(Names.encode(p)).put32(0)), stop);
                return null;
            } catch (SftpLink.Refused e) {
                if (look(link, p, false, stop) != null) throw exists(p);
                if (look(link, FilePath.parent(p), true, stop) == null) throw missing(FilePath.parent(p));
                throw e;
            }
        });
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        if (f.equals(t)) return;
        if (taken(f, t, stop)) throw exists(t);
        with(stop, false, f, link -> {
            try {
                rename(link, f, t, stop);
                return null;
            } catch (SftpLink.Refused e) {
                if (look(link, f, false, stop) == null) throw missing(f);
                if (look(link, FilePath.parent(t), true, stop) == null) throw missing(FilePath.parent(t));
                if (e.code != SftpLink.FAILED) throw e;
                if (look(link, t, false, stop) == null) {
                    throw new SourceException(Kind.UNSUPPORTED, "The server can't move " + quoted(f) + " there in one step.", e);
                }
                if (!f.equalsIgnoreCase(t)) throw exists(t);
            }
            // Only the case differs, and the server finds the file itself at its new name. So it goes through a third one.
            String between = FilePath.join(FilePath.parent(t), FileSink.partName());
            rename(link, f, between, Stop.NEVER);
            try {
                rename(link, between, t, Stop.NEVER);
            } catch (SftpLink.Refused e) {
                rename(link, between, f, Stop.NEVER);
                throw e;
            }
            return null;
        });
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        return with(stop, false, f, link -> {
            if (!link.has("copy-data")) return false;
            SftpLink.Attributes a = look(link, f, true, stop);
            if (a == null) throw missing(f);
            if (a.folder() || a.special() || a.size < 0) return false;
            if (look(link, t, false, stop) != null) throw exists(t);
            if (look(link, FilePath.parent(t), true, stop) == null) throw missing(FilePath.parent(t));
            String part = FilePath.join(FilePath.parent(t), FileSink.partName());
            byte[] source = link.handle(link.ask(packet(SftpLink.OPEN), b -> b.put(Names.encode(f)).put32(SftpLink.FOR_READING).put32(0)), stop);
            boolean placed = false;
            byte[] target = null;
            try {
                target = link.handle(link.ask(packet(SftpLink.OPEN), b -> b.put(Names.encode(part))
                    .put32(SftpLink.FOR_WRITING | SftpLink.MAKE | SftpLink.ONLY_NEW).put32(0)), stop);
                byte[] into = target;
                for (long at = 0; at < a.size; at += COPY) {
                    long now = at, length = Math.min(COPY, a.size - at);
                    link.run(link.ask(packet(SftpLink.EXTENDED), b -> b.put("copy-data").put(source).put64(now).put64(length).put(into).put64(now)),
                        stop, Wire.LONG);
                }
                Writing w = new Writing(link, target);
                target = null;
                w.finish(a.size, a.modified, a, t, stop);
                rename(link, part, t, Stop.NEVER);
                placed = true;
                return true;
            } finally {
                link.close(source);
                if (target != null) link.close(target);
                if (!placed) link.ask(packet(SftpLink.REMOVE), part).drop();
            }
        });
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        String p = clean(path);
        boolean folder = with(stop, false, p, link -> {
            SftpLink.Attributes a = look(link, p, false, stop);
            if (a == null) throw missing(p);
            if (a.folder()) return true;
            link.run(link.ask(packet(SftpLink.REMOVE), p), stop);
            return false;
        });
        if (!folder) return;
        if (!empty(p, stop)) throw notEmpty(p);
        with(stop, false, p, link -> {
            link.run(link.ask(packet(SftpLink.RMDIR), p), stop);
            return null;
        });
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        with(stop, true, p, link -> {
            link.run(link.ask(packet(SftpLink.SETSTAT), b -> b.put(Names.encode(p)).put32(SftpLink.TIMES)
                .put32(System.currentTimeMillis() / 1000).put32(modified / 1000)), stop);
            return null;
        });
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        String p = clean(path);
        return with(stop, true, p, link -> {
            if (!link.has("statvfs@openssh.com")) return null;
            try {
                SshPacket r = link.reply(link.ask(packet(SftpLink.EXTENDED), b -> b.put("statvfs@openssh.com").put(Names.encode(p))), stop);
                r.get64();
                long block = r.get64(), all = r.get64();
                r.get64();
                long free = r.get64();
                return all <= 0 || block <= 0 ? null : new Space(all * block, Math.min(all, free) * block);
            } catch (SftpLink.Refused e) {
                return null;
            }
        });
    }

    @Override
    public String home(Stop stop) throws IOException {
        return with(stop, true, "/", link -> {
            String home = FilePath.clean(link.home);
            return home == null ? "/" : home;
        });
    }

    /** The permissions of a file, such as 0644. For the tests. */
    int mode(String path) throws IOException {
        return with(Stop.NEVER, true, path, link -> look(link, path, false, Stop.NEVER)).mode & 0777;
    }

    void mode(String path, int mode) throws IOException {
        with(Stop.NEVER, true, path, link -> {
            link.run(link.ask(packet(SftpLink.SETSTAT), b -> b.put(Names.encode(path)).put32(SftpLink.MODE).put32(mode)), Stop.NEVER);
            return null;
        });
    }

    /** How many connections are open, for the tests. */
    int connections() {
        return shared.open();
    }

    @Override
    public void close() {
        super.close();
        shared.close();
    }
}
