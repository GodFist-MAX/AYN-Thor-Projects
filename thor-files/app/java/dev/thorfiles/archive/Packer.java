package dev.thorfiles.archive;

import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Makes an archive. The files stay where they are. The archive gets its name only when all of it is written, and never
 * takes the place of another file.
 */
public final class Packer {
    public enum Kind {
        ZIP("zip"), SEVEN("7z"), TAR("tar"), TAR_GZ("tar.gz"), TAR_XZ("tar.xz");

        public final String ending;

        Kind(String ending) {
            this.ending = ending;
        }

        /** Whether it can have a password. */
        public boolean locks() {
            return this == ZIP || this == SEVEN;
        }
    }

    public enum Level {
        STORE, FAST, NORMAL, BEST
    }

    /** What the archive should be like. */
    public static final class Options {
        public Kind kind = Kind.ZIP;
        public Level level = Level.NORMAL;
        /** Null for none. Whoever set it wipes it after the run. */
        public char[] password;
        /** With a password, also nobody sees the names. Only a .7z can do that. */
        public boolean hideNames;
        /** The size of each part in bytes, or 0 for a single file. */
        public long part;
    }

    /** Hears how far it is, on the thread that runs it. */
    public interface Way {
        void total(long bytes, long files);

        void done(long bytes, long files);

        /** A file's name. */
        void now(String name);
    }

    /** Makes a call to a source. The app puts something in between that asks for a password if one is missing. */
    public interface Access {
        <T> T get(FileSource source, Callable<T> call, Stop stop) throws IOException;
    }

    /** Something that isn't in the archive, or not as it was, and why. */
    public static final class Left {
        public final String name, why;

        Left(String name, String why) {
            this.name = name;
            this.why = why;
        }
    }

    /** A file or folder on its way into the archive. */
    static final class Item {
        final String path, name;
        final boolean folder;
        final long size, modified;

        Item(String path, String name, boolean folder, long size, long modified) {
            this.path = path;
            this.name = name;
            this.folder = folder;
            this.size = size;
            this.modified = modified;
        }
    }

    /** What all kinds of archives need while they are made. */
    static final class Work implements Closeable {
        /** Half of the memory that is free, without what other archives take that are made at the same time. */
        private static long taken;

        final FileSource from;
        final Options options;
        final Access access;
        final Stop stop;
        final Output out;
        final Squeeze squeeze;
        /** So much of a large file is packed at once with LZMA2. */
        final int piece;
        /** Packs. */
        final Line line;
        /** Reads small files before they are needed. */
        final Line ahead;
        /** The files come from another archive, which is fastest when it is read from its start to its end. */
        final boolean inOrder;
        private final Way way;
        private final List<Left> left;
        private final long memory;
        private long bytes, files, lost;

        private Work(Packer p, Output out, Way way, Access access, Stop stop) {
            from = p.from;
            options = p.options;
            left = p.left;
            this.out = out;
            this.way = way;
            this.access = access;
            this.stop = stop;
            inOrder = from instanceof ArchiveSource;
            squeeze = new Squeeze(options.level);
            boolean lzma = options.level != Level.STORE && (options.kind == Kind.SEVEN || options.kind == Kind.TAR_XZ);
            piece = options.level == Level.FAST ? 4 << 20 : options.level == Level.BEST ? 12 << 20 : 8 << 20;
            long each = lzma ? squeeze.memory() + 2L * piece : 8 << 20;
            int threads;
            synchronized (Work.class) {
                Runtime r = Runtime.getRuntime();
                long free = (r.maxMemory() - r.totalMemory() + r.freeMemory()) / 2 - taken;
                threads = (int) Math.max(1, Math.min(r.availableProcessors(), free / each));
                memory = threads * each;
                taken += memory;
            }
            line = new Line(threads, lzma ? 2L * piece * (threads + 1) : memory, stop);
            ahead = new Line(4, 16 << 20, stop);
        }

        /** So many more bytes and files are dealt with. */
        void moved(long b, int f) {
            bytes += b;
            files += f;
            way.done(bytes, files);
        }

        /** Goes on without a file, or throws if the others won't do better. */
        void leave(Item i, SourceException why) throws IOException {
            if (ends(why)) throw why;
            left.add(new Left(i.name, why.getMessage()));
            lost++;
        }

        /** The file is there, but not all of it. */
        void cut(Item i, IOException why) throws IOException {
            if (why != null && (!(why instanceof SourceException) || ends((SourceException) why))) throw why;
            left.add(new Left(i.name, why == null ? "It became shorter while it was packed. Its end is filled with zeros."
                    : "It can't be read to its end, which is filled with zeros. " + why.getMessage()));
        }

        @Override
        public void close() {
            ahead.close();
            line.close();
            squeeze.close();
            synchronized (Work.class) {
                taken -= memory;
            }
        }
    }

    /** What is wrong with the place of the files and not with one of them. */
    private static boolean ends(SourceException e) {
        return e.kind == SourceException.Kind.OFFLINE || e.kind == SourceException.Kind.LOCKED || e.kind == SourceException.Kind.SIGN_IN;
    }

    private static final int DEEPEST = 200;

    private final FileSource from, to;
    private final List<String> paths;
    private final String folder, name;
    private final Options options;
    private final List<Item> items = new ArrayList<>();
    private final List<Left> left = new ArrayList<>();
    private List<String> made = Collections.emptyList();
    private long bytes, size;
    private int count, files;

    /** The name has its ending already. */
    public Packer(FileSource from, List<String> paths, FileSource to, String folder, String name, Options options) {
        this.from = from;
        this.paths = paths;
        this.to = to;
        this.folder = folder;
        this.name = name;
        this.options = options;
    }

    /** What is missing in the archive. */
    public List<Left> left() {
        return left;
    }

    /** The paths of what was made: one file, or all parts in their order. */
    public List<String> made() {
        return made;
    }

    /** In bytes, of all parts together. */
    public long size() {
        return size;
    }

    /** What was found at the start: how many files, and how many bytes they have. */
    public int count() {
        return count;
    }

    public long bytes() {
        return bytes;
    }

    /** How many files are in it. */
    public int files() {
        return files;
    }

    /** The name of the first file that an archive with this name would make. */
    public static String first(String name, long part) {
        return part > 0 ? Output.part(name, 0) : name;
    }

    public void run(Way way, Access access, Stop stop) throws IOException {
        SevenZipWriter.Plan plan = new SevenZipWriter.Plan();
        try (Output out = new Output(to, folder, name, options.part, stop)) {
            access.get(to, () -> {
                out.free();
                return null;
            }, stop);
            walk(access, stop);
            if (items.isEmpty()) throw Fail.unsupported("There is nothing that could go into an archive.");
            for (Item i : items) {
                bytes += Math.max(0, i.size);
                if (!i.folder) count++;
            }
            // The start of a .7z says where its list is. Where nothing can be written over, the first time only counts.
            boolean twice = options.kind == Kind.SEVEN && !out.patches();
            way.total(twice ? bytes * 2 : bytes, twice ? count * 2L : count);
            Way second = way;
            if (twice) {
                pack(Output.counter(), plan, way, access, stop);
                // What was left out the first time isn't tried again.
                long skipped = 0;
                int gone = 0;
                for (Iterator<Item> i = items.iterator(); i.hasNext(); ) {
                    Item item = i.next();
                    if (item.folder || !missing(item.name)) continue;
                    i.remove();
                    gone++;
                    skipped += Math.max(0, item.size);
                }
                second = after(way, bytes + skipped, count + gone);
            }
            int before = left.size();
            files = pack(out, plan, second, access, stop);
            if (twice && left.size() > before) throw Fail.damaged("“" + left.get(before).name + "” can't be read any more. " + left.get(before).why);
            size = out.position();
            made = out.finish();
            Events.changed(to.id(), folder);
        } catch (OutOfMemoryError e) {
            throw Fail.unsupported("Packing needs more memory than this app gets. A lower level needs less.");
        } finally {
            plan.wipe();
        }
    }

    private static Way after(Way way, long bytes, long files) {
        return new Way() {
            @Override
            public void total(long b, long f) {
                way.total(b, f);
            }

            @Override
            public void done(long b, long f) {
                way.done(bytes + b, files + f);
            }

            @Override
            public void now(String name) {
                way.now(name);
            }
        };
    }

    private boolean missing(String name) {
        for (Left l : left) if (l.name.equals(name)) return true;
        return false;
    }

    /** Returns how many files are in it. */
    private int pack(Output out, SevenZipWriter.Plan plan, Way way, Access access, Stop stop) throws IOException {
        try (Work w = new Work(this, out, way, access, stop)) {
            Writer writer = writer(w, plan);
            for (Item i : items) {
                stop.check();
                way.now(FilePath.name(i.name));
                if (i.folder) writer.folder(i);
                else writer.file(i);
            }
            writer.finish();
            return (int) (w.files - w.lost);
        }
    }

    private Writer writer(Work w, SevenZipWriter.Plan plan) throws IOException {
        switch (options.kind) {
            case ZIP:
                return new ZipWriter(w);
            case SEVEN:
                return new SevenZipWriter(w, w.piece, plan);
            default:
                return new TarWriter(w, w.piece);
        }
    }

    // What goes in.

    private void walk(Access access, Stop stop) throws IOException {
        Set<String> names = new HashSet<>();
        for (String path : paths) {
            FileItem i = access.get(from, () -> from.stat(path, stop), stop);
            if (i == null) {
                left.add(new Left(FilePath.name(path), "It isn't there any more."));
                continue;
            }
            // From different folders, two can have the same name.
            String name = path.equals("/") ? from.name() : i.name;
            for (int n = 2; !names.add(name.toLowerCase(Locale.ROOT)); n++) name = FilePath.numbered(i.name, n);
            add(i, name, 0, access, stop);
        }
    }

    private void add(FileItem i, String name, int depth, Access access, Stop stop) throws IOException {
        stop.check();
        if (FileSink.isPart(i.name)) return;
        if (i.link) {
            String to = from.follow(i.path, stop);
            FileItem t = to == null ? null : from.stat(to, stop);
            if (t == null || t.link) left.add(new Left(name, "It's a link, and what it leads to isn't here."));
            else if (t.folder) left.add(new Left(name, "It's a link to a folder."));
            else items.add(new Item(i.path, name, false, t.size, t.modified));
            return;
        }
        items.add(new Item(i.path, name, i.folder, i.folder ? 0 : i.size, i.modified));
        if (!i.folder) return;
        if (depth > DEEPEST) {
            left.add(new Left(name, "So many folders in each other don't fit into an archive."));
            return;
        }
        List<FileItem> in = new ArrayList<>();
        try {
            access.get(from, () -> {
                in.clear();
                from.list(i.path, in::add, stop);
                return null;
            }, stop);
        } catch (StoppedException e) {
            throw e;
        } catch (SourceException e) {
            if (ends(e)) throw e;
            left.add(new Left(name, e.getMessage()));
        }
        for (FileItem f : in) add(f, name + "/" + f.name, depth + 1, access, stop);
    }
}
