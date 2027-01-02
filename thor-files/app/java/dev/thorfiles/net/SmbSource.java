package dev.thorfiles.net;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.msfscc.FileInformationClass;
import com.hierynomus.msfscc.FileSystemInformationClass;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2CreateOptions;
import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** A Windows computer, a NAS or another server with SMB 2 or 3. Its top folder holds its shares. */
public final class SmbSource extends NetSource implements Pool.Maker<SmbLink> {
    private interface Job<T> {
        T on(SmbLink link) throws IOException;
    }

    /** How much may be on its way at once. */
    private static final int AHEAD = 4 << 20;
    private static final int BEHIND = 2 << 20;
    /** What every server copies inside itself in one step, and in which pieces. */
    private static final int COPY = 16 << 20, COPY_PIECE = 1 << 20;
    private static final long COPY_KEY = 0x00140078L, COPY_PIECES = 0x001480F2L;

    private static final Set<AccessMask> LOOK = EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES);
    private static final Set<AccessMask> READ = EnumSet.of(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES);
    private static final Set<AccessMask> WRITE = EnumSet.of(AccessMask.FILE_WRITE_DATA, AccessMask.FILE_APPEND_DATA,
        AccessMask.FILE_READ_ATTRIBUTES, AccessMask.FILE_WRITE_ATTRIBUTES);
    private static final Set<AccessMask> CHANGE = EnumSet.of(AccessMask.FILE_READ_ATTRIBUTES, AccessMask.FILE_WRITE_ATTRIBUTES);
    private static final Set<AccessMask> REMOVE = EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES);
    private static final Set<SMB2CreateOptions> ANY = EnumSet.noneOf(SMB2CreateOptions.class);
    private static final Set<SMB2CreateOptions> ITSELF = EnumSet.of(SMB2CreateOptions.FILE_OPEN_REPARSE_POINT);
    private static final Set<SMB2CreateOptions> FILE = EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE);
    private static final Set<SMB2CreateOptions> FOLDER = EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE);

    private final Shared<SmbLink> shared = new Shared<>(this);
    private volatile boolean known;

    public SmbSource(Server server, Secrets secrets) {
        super(server, secrets);
    }

    /** A share and the path in it. */
    private static final class Place {
        final String share;
        /** With backslashes, and empty for the share itself. */
        final String path;

        Place(String share, String path) {
            this.share = share;
            this.path = path;
        }
    }

    /** Windows would take a colon or a question mark in a name for something else, so they never get there. */
    private static Place place(String path) throws IOException {
        int slash = path.indexOf('/', 1);
        String share = slash < 0 ? path.substring(1) : path.substring(1, slash);
        String rest = slash < 0 ? "" : path.substring(slash + 1);
        for (String name : rest.isEmpty() ? new String[] {share} : path.substring(1).split("/")) {
            boolean good = !name.trim().isEmpty() && StandardCharsets.UTF_16LE.newEncoder().canEncode(name);
            for (char c : name.toCharArray()) good &= c >= ' ' && "\\:*?\"<>|".indexOf(c) < 0;
            if (!good) throw new SourceException(Kind.BAD_NAME, "Names on this server can't have \\ : * ? \" < > or |.");
        }
        return new Place(share, rest.replace('/', '\\'));
    }

    /** The place of something new. Windows cuts off a dot or a space at the end, and the file would have another name. */
    private static Place newPlace(String path) throws IOException {
        Place p = place(path);
        if (p.path.isEmpty()) throw new SourceException(Kind.UNSUPPORTED, "New folders and files go into one of the server's shares.");
        if (path.endsWith(".") || path.endsWith(" ")) {
            throw new SourceException(Kind.BAD_NAME, "Names on this server can't end with a dot or a space.");
        }
        return p;
    }

    private static boolean isTop(String path) {
        return path.equals("/");
    }

    private static boolean isShare(String path) {
        return path.indexOf('/', 1) < 0;
    }

    @Override
    public Set<Can> can() {
        return Collections.unmodifiableSet(EnumSet.of(Can.WRITE, Can.MOVE, Can.COPY_INSIDE, Can.SET_TIME, Can.SPACE, Can.FAR));
    }

    @Override
    public String volume(String path) {
        String p = clean(path);
        int slash = p.indexOf('/', 1);
        return slash < 0 ? p : p.substring(0, slash);
    }

    @Override
    public SmbLink make(Stop stop) throws IOException {
        try {
            SmbLink link = new SmbLink(server, secrets, known, stop);
            known = true;
            return link;
        } catch (IOException e) {
            throw explain(e, stop);
        }
    }

    @Override
    public boolean alive(SmbLink link) {
        try {
            return link.works() && link.answers(Stop.NEVER);
        } catch (IOException e) {
            return false;
        }
    }

    /** @param again the call changes nothing, so that it can run once more if the connection breaks */
    private <T> T with(Stop stop, boolean again, String path, Job<T> job) throws IOException {
        for (int n = 0;; n++) {
            SmbLink link = shared.take(stop);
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
        return explain(e instanceof SmbLink.Refused && !stop.stopped() ? said((SmbLink.Refused) e, path) : e, stop);
    }

    private static SourceException said(SmbLink.Refused e, String path) {
        long c = e.code;
        if (c == SmbLink.NO_FILE || c == SmbLink.NO_PATH || c == SmbLink.NO_SUCH_FILE || c == SmbLink.GOING) return missing(path);
        if (c == SmbLink.NO_SHARE) return new SourceException(Kind.NOT_FOUND, "The server has no share " + quoted(path) + ".", e);
        if (c == SmbLink.COLLISION) return exists(path);
        if (c == SmbLink.NOT_EMPTY) return notEmpty(path);
        if (c == SmbLink.IS_FOLDER) return isFolder(path);
        if (c == SmbLink.NO_FOLDER) return new SourceException(Kind.NOT_FOUND, quoted(path) + " isn't a folder.", e);
        if (c == SmbLink.DENIED || c == SmbLink.NO_RIGHT) {
            return new SourceException(Kind.DENIED, "The server doesn't allow this for " + quoted(path) + ".", e);
        }
        if (c == SmbLink.READ_ONLY || c == SmbLink.CANT_DELETE) {
            return new SourceException(Kind.DENIED, quoted(path) + " is protected against changes on the server.", e);
        }
        if (c == SmbLink.IN_USE || c == SmbLink.LOCKED) {
            return new SourceException(Kind.DENIED, quoted(path) + " is in use by another program.", e);
        }
        if (c == SmbLink.FULL) return new SourceException(Kind.NO_SPACE, "The server has no room left.", e);
        if (c == SmbLink.QUOTA) return new SourceException(Kind.NO_SPACE, "Your space on the server is used up.", e);
        if (c == SmbLink.TOO_LARGE) return new SourceException(Kind.TOO_BIG, "The server's disk can't hold a file of this size.", e);
        if (c == SmbLink.BAD_NAME || c == SmbLink.BAD_PATH || c == SmbLink.LONG_NAME) {
            return new SourceException(Kind.BAD_NAME, "The server doesn't take the name " + quoted(path) + ".", e);
        }
        if (c == SmbLink.ELSEWHERE) {
            return new SourceException(Kind.UNSUPPORTED, quoted(path) + " is on another server. Add that one to open it.", e);
        }
        if (c == SmbLink.STOPPED_ON_LINK) return new SourceException(Kind.UNSUPPORTED, quoted(path) + " is a link that only the server itself can follow.", e);
        if (c == SmbLink.OTHER_DEVICE) {
            return new SourceException(Kind.UNSUPPORTED, "The server can't move " + quoted(path) + " there in one step.", e);
        }
        if (c == SmbLink.TOO_MANY) return new SourceException(Kind.OFFLINE, "The server takes no more connections at the moment.", e);
        return new SourceException(Kind.UNSUPPORTED, "The server couldn't do this for " + quoted(path) + ".", e);
    }

    private static boolean isMissing(SmbLink.Refused e) {
        return e.code == SmbLink.NO_FILE || e.code == SmbLink.NO_PATH || e.code == SmbLink.GOING || e.code == SmbLink.NO_SHARE;
    }

    private static SmbLink.Opened open(SmbLink link, Place p, Set<AccessMask> access, Set<SMB2CreateOptions> options, Stop stop) throws IOException {
        return link.open(p.share, p.path, access, SMB2CreateDisposition.FILE_OPEN, options, stop);
    }

    /** What is there, without following a link. Null if nothing is. */
    private static FileItem look(SmbLink link, String path, Stop stop) throws IOException {
        Place p = place(path);
        SmbLink.Opened o;
        try {
            o = open(link, p, LOOK, ITSELF, stop);
        } catch (SmbLink.Refused e) {
            if (isMissing(e)) return null;
            throw e;
        }
        try {
            return item(path, o, isLink(link, o, stop));
        } finally {
            link.close(o);
        }
    }

    private static boolean isLink(SmbLink link, SmbLink.Opened o, Stop stop) throws IOException {
        return o.special() && SmbLink.Entry.link(link.info(o, FileInformationClass.FileAttributeTagInformation, 8, stop).getInt(4));
    }

    private static FileItem item(String path, SmbLink.Entry e, boolean link) {
        if (e.folder() && !link) return FileItem.folder(path, e.modified);
        return new FileItem(path, false, link, e.size, e.modified);
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        String p = clean(path);
        if (isTop(p)) return FileItem.folder("/", -1);
        place(p);
        return with(stop, true, p, link -> look(link, p, stop));
    }

    @Override
    public void list(String folder, Consumer<FileItem> each, Stop stop) throws IOException {
        String f = clean(folder);
        if (isTop(f)) {
            for (String share : shares(stop)) each.accept(FileItem.folder(FilePath.join("/", share), -1));
            return;
        }
        Place p = place(f);
        with(stop, true, f, link -> {
            SmbLink.Opened o = open(link, p, EnumSet.of(AccessMask.FILE_LIST_DIRECTORY, AccessMask.FILE_READ_ATTRIBUTES), FOLDER, stop);
            try {
                link.list(o, (name, e, isLink) -> {
                    if (!name.equals(".") && !name.equals("..") && FilePath.isName(name)) each.accept(item(FilePath.join(f, name), e, isLink));
                }, stop);
            } finally {
                link.close(o);
            }
            return null;
        });
    }

    /** Some servers don't tell a guest which shares they have. Then there is at least the one from the settings. */
    private List<String> shares(Stop stop) throws IOException {
        List<String> all;
        SourceException why = null;
        try {
            all = with(stop, true, "/", link -> {
                List<String> names = new ArrayList<>();
                for (String n : SmbShares.of(link, server.host, stop)) if (FilePath.isName(n)) names.add(n);
                return names;
            });
        } catch (SourceException e) {
            if (e.kind == Kind.OFFLINE || e.kind == Kind.SIGN_IN) throw e;
            all = new ArrayList<>();
            why = e;
        }
        String start = FilePath.clean(server.start);
        if (start == null || isTop(start)) {
            if (why != null) throw Question.settings(server, "This server doesn't tell which shares it has. Enter the name of one in its settings.");
            return all;
        }
        String mine = volume(start).substring(1);
        for (String n : all) if (n.equalsIgnoreCase(mine)) return all;
        all.add(0, mine);
        return all;
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        String p = clean(path);
        if (isShare(p)) throw stat(p, stop) == null ? missing(p) : isFolder(p);
        Place at = place(p);
        int block = with(stop, true, p, link -> link.read);
        Reading first = with(stop, true, p, link -> new Reading(at, null, stop));
        return new BlockChannel(new BlockChannel.Door() {
            private Reading ready = first;

            @Override
            public BlockChannel.Feed open() throws IOException {
                Reading r = ready;
                ready = null;
                return r != null ? r : new Reading(at, first.file, stop);
            }

            @Override
            public IOException explain(IOException e) {
                return e instanceof Changed ? changed(p) : SmbSource.this.explain(p, e, stop);
            }
        }, first.file.size, block, Math.max(4, AHEAD / block), stop);
    }

    private static final class Changed extends IOException {
    }

    private final class Reading implements BlockChannel.Feed {
        private final SmbLink link;
        private final SmbLink.Opened file;

        /** @param before how the file was before a break, or null */
        Reading(Place p, SmbLink.Opened before, Stop stop) throws IOException {
            link = shared.take(stop);
            SmbLink.Opened o = null;
            boolean good = false;
            try {
                o = SmbSource.open(link, p, READ, FILE, stop);
                if (before != null && (o.size != before.size || o.modified != before.modified)) throw new Changed();
                file = o;
                good = true;
            } finally {
                if (!good) {
                    if (o != null) link.close(o);
                    shared.give(link);
                }
            }
        }

        @Override
        public Piece ask(long position, int length) throws IOException {
            return link.read(file, position, length);
        }

        @Override
        public void close() {
            link.close(file);
            if (link.works()) shared.give(link);
            else shared.drop(link);
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        String p = clean(path), folder = FilePath.parent(p);
        Place target = newPlace(p);
        String part = FilePath.join(folder, FileSink.partName());
        Place unfinished = place(part);
        FileItem old = with(stop, true, p, link -> look(link, p, stop));
        if (old != null && (!replace || old.folder)) throw exists(p);
        int block = with(stop, true, p, link -> link.write);
        return new BlockSink(new BlockSink.Door() {
            private boolean again;

            @Override
            public BlockSink.Feed open(long from) throws IOException {
                SmbLink link = shared.take(stop);
                boolean good = false;
                try {
                    SmbLink.Opened o = link.open(unfinished.share, unfinished.path, WRITE,
                        again ? SMB2CreateDisposition.FILE_OPEN : SMB2CreateDisposition.FILE_CREATE, FILE, stop);
                    if (o.size < from) {
                        link.close(o);
                        throw cut(p);
                    }
                    again = good = true;
                    return new Writing(link, o);
                } catch (SmbLink.Refused e) {
                    if (!again && isMissing(e)) throw missing(folder);
                    throw e;
                } finally {
                    if (!good) shared.give(link);
                }
            }

            @Override
            public void finish(BlockSink.Feed feed, long count, long time) throws IOException {
                ((Writing) feed).finish(count, time, p, stop);
            }

            @Override
            public void place() throws IOException {
                with(stop, true, p, link -> {
                    try {
                        rename(link, unfinished, target, replace, stop);
                    } catch (SmbLink.Refused e) {
                        // After a break, the first try may have worked.
                        if (!isMissing(e) || look(link, p, stop) == null) throw e;
                    }
                    return null;
                });
            }

            @Override
            public void discard() {
                sweep(() -> with(Stop.NEVER, true, part, link -> {
                    try {
                        remove(link, unfinished, Stop.NEVER);
                        return Left.GONE;
                    } catch (SmbLink.Refused e) {
                        return isMissing(e) ? Left.NOTHING_THERE : Left.STILL_THERE;
                    }
                }), true);
            }

            @Override
            public IOException explain(IOException e) {
                return SmbSource.this.explain(p, e, stop);
            }
        }, p, part, size, block, Math.max(4, BEHIND / block), stop);
    }

    private final class Writing implements BlockSink.Feed {
        private final SmbLink link;
        private SmbLink.Opened file;

        Writing(SmbLink link, SmbLink.Opened file) {
            this.link = link;
            this.file = file;
        }

        @Override
        public Piece send(long position, byte[] bytes, int length) throws IOException {
            return link.write(file, position, bytes, length);
        }

        void finish(long count, long time, String path, Stop stop) throws IOException {
            try {
                link.flush(file, stop);
            } catch (SmbLink.Refused e) {
                if (e.code == SmbLink.FULL || e.code == SmbLink.QUOTA) throw e;
                // Some servers don't know this. Then closing the file has to be enough.
            }
            if (link.info(file, FileInformationClass.FileStandardInformation, 16, stop).getLong(8) != count) throw cut(path);
            if (time >= 0) {
                try {
                    link.set(file, FileInformationClass.FileBasicInformation, times(time, 0), stop);
                } catch (SmbLink.Refused e) {
                    // The file is complete without it.
                }
            }
            SmbLink.Opened o = file;
            file = null;
            link.close(o, stop);
        }

        @Override
        public void close() {
            if (file != null) link.close(file);
            if (link.works()) shared.give(link);
            else shared.drop(link);
        }
    }

    private static ByteBuffer bytes(int length) {
        return ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** Times and attributes. What is 0 stays as it is. */
    private static byte[] times(long modified, int attributes) {
        return bytes(40).putLong(0).putLong(0).putLong(modified < 0 ? 0 : SmbLink.Entry.time(modified)).putLong(0).putInt(attributes).array();
    }

    private static void rename(SmbLink link, Place from, Place to, boolean replace, Stop stop) throws IOException {
        byte[] name = to.path.getBytes(StandardCharsets.UTF_16LE);
        // Windows wants at least 24 bytes here, also for the shortest names.
        byte[] value = bytes(Math.max(24, 20 + name.length)).put((byte) (replace ? 1 : 0)).position(16).putInt(name.length).put(name).array();
        SmbLink.Opened o = open(link, from, REMOVE, ITSELF, stop);
        try {
            link.set(o, FileInformationClass.FileRenameInformation, value, stop);
        } finally {
            link.close(o);
        }
    }

    /** Removes a file, an empty folder or a link itself. */
    private static void remove(SmbLink link, Place p, Stop stop) throws IOException {
        SmbLink.Opened o = open(link, p, REMOVE, ITSELF, stop);
        try {
            link.set(o, FileInformationClass.FileDispositionInformation, new byte[] {1}, stop);
        } catch (SmbLink.Refused e) {
            link.close(o);
            throw e;
        }
        link.close(o, stop);
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        String p = clean(path);
        Place at = newPlace(p);
        with(stop, false, p, link -> {
            try {
                link.close(link.open(at.share, at.path, LOOK, SMB2CreateDisposition.FILE_CREATE, FOLDER, stop));
                return null;
            } catch (SmbLink.Refused e) {
                throw isMissing(e) ? missing(FilePath.parent(p)) : e;
            }
        });
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        if (f.equals(t)) return;
        Place source = place(f), target = newPlace(t);
        if (isShare(f)) throw new SourceException(Kind.UNSUPPORTED, "A share gets its name in the server's own settings.");
        if (!source.share.equalsIgnoreCase(target.share)) {
            throw new SourceException(Kind.UNSUPPORTED, "The server can't move files from one share to another in one step.");
        }
        if (taken(f, t, stop)) throw exists(t);
        with(stop, false, f, link -> {
            try {
                rename(link, source, target, false, stop);
                return null;
            } catch (SmbLink.Refused e) {
                if (e.code == SmbLink.COLLISION) throw exists(t);
                if (isMissing(e)) throw look(link, f, stop) == null ? missing(f) : missing(FilePath.parent(t));
                throw e;
            }
        });
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        String f = clean(from), t = clean(to);
        if (isShare(f)) return false;
        Place source = place(f), target = newPlace(t);
        Place unfinished = place(FilePath.join(FilePath.parent(t), FileSink.partName()));
        return with(stop, false, f, link -> {
            if (look(link, t, stop) != null) throw exists(t);
            SmbLink.Opened in = open(link, source, READ, ANY, stop);
            SmbLink.Opened out = null;
            boolean made = false, placed = false;
            try {
                if (in.folder()) return false;
                byte[] key;
                try {
                    key = link.control(in, COPY_KEY, new byte[0], 32, stop);
                } catch (SmbLink.Refused e) {
                    return false;
                }
                if (key == null || key.length < 24) return false;
                try {
                    out = link.open(unfinished.share, unfinished.path, WRITE, SMB2CreateDisposition.FILE_CREATE, FILE, stop);
                    made = true;
                } catch (SmbLink.Refused e) {
                    throw isMissing(e) ? missing(FilePath.parent(t)) : e;
                }
                try {
                    for (long at = 0; at < in.size; at += COPY) copy(link, out, key, at, (int) Math.min(COPY, in.size - at), stop);
                } catch (SmbLink.Refused e) {
                    if (e.code == SmbLink.FULL || e.code == SmbLink.QUOTA) throw e;
                    return false;
                }
                Writing w = new Writing(link, out);
                try {
                    w.finish(in.size, in.modified, t, stop);
                } finally {
                    out = w.file;
                }
                rename(link, unfinished, target, false, Stop.NEVER);
                placed = true;
                return true;
            } finally {
                link.close(in);
                if (out != null) link.close(out);
                if (made && !placed) {
                    sweep(() -> with(Stop.NEVER, true, t, l -> {
                        remove(l, unfinished, Stop.NEVER);
                        return Left.GONE;
                    }), link.works());
                }
            }
        });
    }

    /** One step of a copy that doesn't leave the server: [MS-SMB2] 2.2.31.1. */
    private static void copy(SmbLink link, SmbLink.Opened to, byte[] key, long at, int length, Stop stop) throws IOException {
        int pieces = (length + COPY_PIECE - 1) / COPY_PIECE;
        ByteBuffer b = bytes(32 + 24 * pieces).put(key, 0, 24).putInt(pieces).putInt(0);
        for (int i = 0; i < pieces; i++) {
            long from = at + (long) i * COPY_PIECE;
            b.putLong(from).putLong(from).putInt((int) Math.min(COPY_PIECE, at + length - from)).putInt(0);
        }
        byte[] done = link.control(to, COPY_PIECES, b.array(), 12, stop);
        if (done == null || done.length < 12 || ByteBuffer.wrap(done).order(ByteOrder.LITTLE_ENDIAN).getInt(8) != length) throw SmbLink.broken();
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        String p = clean(path);
        Place at = place(p);
        if (isShare(p)) throw new SourceException(Kind.UNSUPPORTED, "A share can only be removed in the server's own settings.");
        with(stop, false, p, link -> {
            try {
                remove(link, at, stop);
            } catch (SmbLink.Refused e) {
                if (e.code != SmbLink.CANT_DELETE) throw e;
                // Somebody has marked it as read-only. The user has just said that it can go.
                SmbLink.Opened o = open(link, at, CHANGE, ITSELF, stop);
                try {
                    link.set(o, FileInformationClass.FileBasicInformation, times(-1, o.folder() ? 0x10 : 0x80), stop);
                } finally {
                    link.close(o);
                }
                remove(link, at, stop);
            }
            return null;
        });
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        String p = clean(path);
        Place at = place(p);
        with(stop, true, p, link -> {
            SmbLink.Opened o = open(link, at, CHANGE, ANY, stop);
            try {
                link.set(o, FileInformationClass.FileBasicInformation, times(modified, 0), stop);
            } finally {
                link.close(o);
            }
            return null;
        });
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        String p = clean(path);
        if (isTop(p)) return null;
        Place at = new Place(place(p).share, "");
        return with(stop, true, p, link -> {
            SmbLink.Opened o = open(link, at, LOOK, ANY, stop);
            try {
                ByteBuffer b = link.diskInfo(o, FileSystemInformationClass.FileFsFullSizeInformation, 32, stop);
                long unit = (long) b.getInt(24) * b.getInt(28);
                return unit <= 0 || b.getLong(0) <= 0 ? null : new Space(b.getLong(0) * unit, Math.max(0, b.getLong(8)) * unit);
            } catch (SmbLink.Refused e) {
                return null;
            } finally {
                link.close(o);
            }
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
