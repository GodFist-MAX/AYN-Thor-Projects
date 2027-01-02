package dev.thorfiles.archive;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * The inside of an archive, as a place like any other. Nothing is unpacked to show it, and a file that is opened is
 * unpacked alone as far as the format allows. Some kinds can only be read from their start; {@link #ahead} tells how
 * long that takes for a file.
 *
 * <p>The list is read while somebody waits for it, and only then. Everything that was found stays, so the next one goes
 * on from there.
 */
public final class ArchiveSource implements FileSource {
    private static final String PREFIX = "archive:";
    /** So often it looks whether the archive is still the same file, in nanoseconds. */
    private static final long LOOK_AGAIN = 2_000_000_000L;
    private static final int MOST_LINKS = 40;

    private final Spot spot;
    private final boolean held;
    private final String id;
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    private volatile Opening now;
    private volatile Progress progress;

    /** Whoever opens the archive or lets go of it has this. The fields below belong to that one. */
    private final ReentrantLock opening = new ReentrantLock();
    /** Passwords that opened something, also after the file was opened again. */
    private final List<byte[]> passwords = new ArrayList<>();
    private String charset;
    private long looked;
    private boolean closed;

    /** How far something has come that takes longer. */
    public static final class Progress {
        /** True while the list is being read, false while a file is being looked for. */
        public final boolean list;
        /** In bytes. All is -1 if nobody knows it. */
        public final long done, all;

        Progress(boolean list, long done, long all) {
            this.list = list;
            this.done = done;
            this.all = all;
        }
    }

    /** What has to be unpacked before the first byte of a file comes. */
    public static final class Ahead {
        public final long bytes;
        /** In milliseconds, or -1 if nothing tells how fast this device unpacks it. */
        public final long time;

        Ahead(long bytes, long time) {
            this.bytes = bytes;
            this.time = time;
        }
    }

    /** The archive is a file in any other source, also in another archive. */
    public ArchiveSource(Spot archive) {
        this(archive, false);
    }

    private ArchiveSource(Spot archive, boolean held) {
        spot = archive;
        this.held = held;
        id = id(archive);
    }

    public static String id(Spot archive) {
        return PREFIX + archive.save();
    }

    /** From now on, {@link Sources} makes these sources from their ids. */
    public static void register() {
        Sources.maker("archive", id -> new ArchiveSource(Spot.parse(id.substring(PREFIX.length())).hold(), true));
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String name() {
        return spot.name();
    }

    @Override
    public Spot inside() {
        return spot;
    }

    @Override
    public Set<Can> can() {
        EnumSet<Can> c = EnumSet.of(Can.WATCH);
        Set<Can> outer = spot.source.can();
        if (outer.contains(Can.PRIVATE)) c.add(Can.PRIVATE);
        Opening o = now;
        if (outer.contains(Can.FAR) || o != null && o.slow()) c.add(Can.FAR);
        return c;
    }

    /** Opens the archive, or opens it again if the file has changed. */
    private Opening opened(Stop stop) throws IOException {
        boolean changed = false;
        try {
            while (!opening.tryLock(50, TimeUnit.MILLISECONDS)) stop.check();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new StoppedException();
        }
        try {
            if (closed) throw new SourceException(SourceException.Kind.NOT_FOUND, "“" + name() + "” was closed.");
            Opening o = now;
            // A server that didn't answer can answer the next time. Damage stays.
            if (o != null && passes(o.fault)) {
                forget();
            } else if (o != null) {
                if (System.nanoTime() - looked < LOOK_AGAIN || same(o, stop)) return o;
                changed = true;
                forget();
            }
            Reader.Setup setup = new Reader.Setup();
            setup.language = Locale.getDefault().getLanguage();
            setup.charset = charset;
            for (byte[] p : passwords) setup.password(p.clone());
            setup.way = (done, all) -> progress = new Progress(false, done, all);
            looked = System.nanoTime();
            return now = Opening.open(spot.source, spot.path, setup, stop);
        } finally {
            opening.unlock();
            if (changed) tell();
        }
    }

    private static boolean passes(IOException fault) {
        SourceException.Kind k = SourceException.kind(fault);
        return fault != null && k != SourceException.Kind.DAMAGED && k != SourceException.Kind.UNSUPPORTED && k != SourceException.Kind.NOT_FOUND
                && k != SourceException.Kind.LOCKED;
    }

    private boolean same(Opening o, Stop stop) throws IOException {
        FileItem i;
        try {
            i = spot.source.stat(spot.path, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            // What is known already can be shown without the file.
            return true;
        }
        looked = System.nanoTime();
        return i != null && i.size == o.size && i.modified == o.modified;
    }

    private void forget() {
        Opening o = now;
        if (o == null) return;
        for (byte[] p : o.reader.setup.passwords()) if (!knows(p)) passwords.add(p.clone());
        now = null;
        o.close();
    }

    private boolean knows(byte[] password) {
        for (byte[] p : passwords) if (Arrays.equals(p, password)) return true;
        return false;
    }

    private void tell() {
        for (Runnable r : watchers) r.run();
    }

    private void more(Opening o, long changes, Stop stop) throws IOException {
        try {
            o.more(changes, stop);
        } finally {
            if (!o.reader.done()) progress = new Progress(true, o.read(), o.packed);
            else if (progress != null && progress.list) progress = null;
        }
    }

    /** The archive with its whole list, as far as that can be read. */
    private Opening listed(Stop stop) throws IOException {
        while (true) {
            Opening o = opened(stop);
            while (now == o && !o.reader.done()) {
                stop.check();
                more(o, o.reader.tree.changes(), stop);
            }
            if (now == o) return o;
        }
    }

    /** At the end of the list. Returns false if the archive was opened anew in the meantime, and the list with it. */
    private boolean whole(Opening o) throws IOException {
        IOException e = o.fault;
        if (e instanceof SourceException) throw new SourceException(((SourceException) e).kind, e.getMessage(), e);
        if (now != o) return false;
        if (e != null) throw e;
        return true;
    }

    private static final class Found {
        final Opening in;
        final Tree.Node node;

        Found(Opening in, Tree.Node node) {
            this.in = in;
            this.node = node;
        }
    }

    /** The file or folder at this path. Reads on in the list until it comes. Null if it isn't there. */
    private Found find(String path, Stop stop) throws IOException {
        while (true) {
            Opening o = opened(stop);
            Tree t = o.reader.tree;
            while (true) {
                stop.check();
                boolean done = o.reader.done();
                long changes = t.changes();
                Tree.Node n = t.find(path);
                if (n != null) return new Found(o, n);
                if (done || now != o) {
                    if (whole(o)) return null;
                    break;
                }
                more(o, changes, stop);
            }
        }
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        if (path.equals("/")) return FileItem.folder("/", -1);
        Found f = find(path, stop);
        return f == null ? null : Tree.item(f.node, path);
    }

    /**
     * In the order of the archive. If a part of the archive is damaged or missing, everything that could be found comes
     * first, and then the exception that says so.
     */
    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        while (true) {
            Opening o = opened(stop);
            Tree t = o.reader.tree;
            Tree.Node f = null;
            List<FileItem> some = new ArrayList<>();
            int from = 0;
            while (true) {
                stop.check();
                boolean done = o.reader.done();
                long changes = t.changes();
                if (f == null) f = t.find(folder);
                if (f != null) {
                    if (!f.folder()) throw new SourceException(SourceException.Kind.NOT_FOUND, "“" + f.name + "” isn't a folder.");
                    while (true) {
                        from = t.items(f, folder, from, some);
                        if (some.isEmpty()) break;
                        for (FileItem i : some) out.accept(i);
                        some.clear();
                        stop.check();
                    }
                }
                if (done || now != o) break;
                more(o, changes, stop);
            }
            if (!whole(o)) continue;
            if (f == null) throw gone(folder);
            return;
        }
    }

    private static SourceException gone(String path) {
        return new SourceException(SourceException.Kind.NOT_FOUND, "“" + FilePath.name(path) + "” isn't in this archive.");
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        Found f = find(path, stop);
        if (f == null) throw gone(path);
        if (f.node.link) {
            String to = follow(path, stop);
            Found t = to == null ? null : find(to, stop);
            if (t == null || t.node.folder() || t.node.link) {
                throw new SourceException(SourceException.Kind.UNSUPPORTED, "“" + f.node.name + "” is a link to “" + f.in.reader.target(f.node, stop) + "”"
                        + (t != null && t.node.folder() ? ", which is a folder." : ", which isn't in this archive."));
            }
            f = t;
        }
        if (f.node.folder()) throw new SourceException(SourceException.Kind.UNSUPPORTED, "“" + f.node.name + "” is a folder.");
        return f.in.reader.open(f.node, stop);
    }

    /** Follows links as if the archive's top folder was the root of everything, so none leads out of it. */
    @Override
    public String follow(String link, Stop stop) throws IOException {
        ArrayDeque<String> left = new ArrayDeque<>(names(link));
        List<String> at = new ArrayList<>();
        for (int links = 0; !left.isEmpty(); ) {
            String name = left.removeFirst();
            if (name.equals("..")) {
                if (at.isEmpty()) return null;
                at.remove(at.size() - 1);
                continue;
            }
            at.add(name);
            Found f = find("/" + String.join("/", at), stop);
            if (f == null) return null;
            if (!f.node.link) continue;
            String to = f.in.reader.target(f.node, stop);
            if (to == null || to.startsWith("/") || ++links > MOST_LINKS) return null;
            at.remove(at.size() - 1);
            List<String> names = names(to);
            for (int i = names.size() - 1; i >= 0; i--) left.addFirst(names.get(i));
        }
        return at.isEmpty() ? "/" : "/" + String.join("/", at);
    }

    private static List<String> names(String path) {
        List<String> all = new ArrayList<>();
        for (String n : path.split("/")) if (!n.isEmpty() && !n.equals(".")) all.add(n);
        return all;
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        throw fixed();
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        throw fixed();
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        throw fixed();
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        throw fixed();
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        throw fixed();
    }

    private static SourceException fixed() {
        return Fail.unsupported("This app can't change an archive. Take the files out, and make a new one.");
    }

    @Override
    public Space space(String path, Stop stop) {
        return null;
    }

    /** Calls back when the archive was replaced, or opened anew with a password or another encoding. */
    @Override
    public Closeable watch(String folder, Runnable changed) throws IOException {
        watchers.add(changed);
        Closeable outer = spot.source.can().contains(Can.WATCH) ? spot.source.watch(FilePath.parent(spot.path), this::look) : null;
        return () -> {
            watchers.remove(changed);
            if (outer != null) outer.close();
        };
    }

    private void look() {
        Opening o = now;
        if (o == null) return;
        FileItem i;
        try {
            i = spot.source.stat(spot.path, Stop.NEVER);
        } catch (IOException e) {
            return;
        }
        if (i != null && i.size == o.size && i.modified == o.modified) return;
        again(o);
        tell();
    }

    /** What the user should know about this archive, in sentences. */
    public List<String> notes() {
        Opening o = now;
        return o == null ? Collections.emptyList() : o.reader.notes();
    }

    /** What takes longer right now, or null. */
    public Progress progress() {
        return progress;
    }

    /** Files and folders that were found so far. */
    public long count() {
        Opening o = now;
        return o == null ? 0 : o.reader.tree.count();
    }

    /** How much has to be unpacked before the first byte of this file comes. Zero for most archives. */
    public Ahead ahead(String path, Stop stop) throws IOException {
        Found f = find(path, stop);
        if (f == null || f.node.folder() || f.node.link) return new Ahead(0, 0);
        long way = f.in.reader.way(f.node, stop);
        double speed = f.in.reader.speed();
        return new Ahead(way, way == 0 ? 0 : speed == 0 ? -1 : (long) (way * 1000 / speed));
    }

    /** Whether any file in it needs a password. */
    public boolean encrypted(Stop stop) throws IOException {
        return listed(stop).reader.encrypted();
    }

    /** Tries a password for what is still closed. Returns whether it fits. */
    public boolean unlock(char[] password, Stop stop) throws IOException {
        Opening o = listed(stop);
        if (!o.reader.unlock(password, stop)) return false;
        // With a password for the list itself, the list can be read now.
        if (SourceException.kind(o.fault) == SourceException.Kind.LOCKED) again(o);
        tell();
        return true;
    }

    private void again(Opening o) {
        opening.lock();
        try {
            if (now == o) forget();
        } finally {
            opening.unlock();
        }
    }

    /** The encoding of names that don't say theirs, or null if there are no such names. */
    public String charset(Stop stop) throws IOException {
        return listed(stop).reader.charset();
    }

    /** Some names as they would look in another encoding. */
    public List<String> samples(String charset, Stop stop) throws IOException {
        List<String> all = new ArrayList<>();
        for (byte[] b : listed(stop).reader.samples()) all.add(new String(b, charset));
        return all;
    }

    /** Reads names in this encoding from now on. Null: find it out again. */
    public void useCharset(String charset) {
        opening.lock();
        try {
            this.charset = charset;
            forget();
        } finally {
            opening.unlock();
        }
        tell();
    }

    @Override
    public void close() throws IOException {
        opening.lock();
        try {
            if (closed) return;
            closed = true;
            forget();
            for (byte[] p : passwords) Passwords.wipe(p);
            passwords.clear();
        } finally {
            opening.unlock();
        }
        if (held) spot.release();
    }
}
