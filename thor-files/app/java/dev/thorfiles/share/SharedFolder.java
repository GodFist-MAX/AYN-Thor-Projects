package dev.thorfiles.share;

import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.net.Names;
import dev.thorfiles.net.Wire;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The chosen folder as guests see it. For them, "/" is the folder itself and nothing outside of it exists. Links,
 * unfinished files and, unless the user wants it, hidden files don't exist for them either, on no step of a path.
 */
final class SharedFolder {
    /** In bytes. Most file systems take 255, and a number has to fit in as well. */
    private static final int LONGEST = 240;

    final FileSource source;
    final Rights rights;
    private final String root;
    private final boolean hidden;
    /** Names that an upload will get, so that two guests never write the same file. */
    private final Set<String> taken = new HashSet<>();
    /**
     * What came in through this sharing, and from which device. Many programs upload under another name first. So a
     * guest that may only add things can still rename, date and delete what it brought along itself.
     */
    private final Map<String, InetAddress> added = new HashMap<>();

    SharedFolder(FileSource source, String root, Rights rights, boolean hidden) {
        this.source = source;
        this.root = root;
        this.rights = rights;
        this.hidden = hidden;
    }

    /** What the guests call it. */
    String name() {
        return root.equals("/") ? source.name() : FilePath.name(root);
    }

    // --- Looking

    /** The item at a guest's path, with its real path in it. */
    FileItem find(String path, InetAddress who, Stop stop) throws IOException {
        String clean = FilePath.clean(path);
        if (clean == null) throw missing(path);
        FileItem at = top(stop);
        String full = root;
        for (String name : clean.split("/")) {
            if (name.isEmpty()) continue;
            full = FilePath.join(full, name);
            if (!at.folder || !Names.whole(name) || !shown(name) && !own(full, who)) throw missing(path);
            try {
                at = source.stat(full, stop);
            } catch (SourceException e) {
                if (e.kind != Kind.BAD_NAME) throw e;
                at = null; // No file can have this name.
            }
            if (at == null || at.link) throw missing(path);
        }
        return at;
    }

    /** The shared folder itself. Fails once it is gone. */
    FileItem top(Stop stop) throws IOException {
        FileItem top = source.stat(root, stop);
        if (top == null || !top.folder) throw new SourceException(Kind.NOT_FOUND, "The shared folder isn't there any more.");
        return top;
    }

    FileItem folder(String path, InetAddress who, Stop stop) throws IOException {
        FileItem f = find(path, who, stop);
        if (!f.folder) throw missing(path);
        return f;
    }

    /**
     * What is in a folder that {@link #find} gave.
     *
     * @param who a device that also gets its own unfinished files, or null
     */
    List<FileItem> list(FileItem folder, InetAddress who, Stop stop) throws IOException {
        Map<String, FileItem> all = new LinkedHashMap<>();
        source.list(folder.path, i -> {
            if (!i.link && (shown(i.name) || own(i.path, who))) all.put(i.name, i);
        }, stop);
        return new ArrayList<>(all.values());
    }

    /** The guest's path of an item. */
    String outside(FileItem item) {
        return outside(item.path);
    }

    private String outside(String path) {
        if (root.equals("/")) return path;
        return path.equals(root) ? "/" : path.substring(root.length());
    }

    SeekableByteChannel open(FileItem file, Stop stop) throws IOException {
        return source.open(file.path, stop);
    }

    Space space(Stop stop) throws IOException {
        return source.space(root, stop);
    }

    private boolean own(String full, InetAddress who) {
        synchronized (taken) {
            return who != null && who.equals(added.get(full));
        }
    }

    private boolean shown(String name) {
        return !FileSink.isPart(name) && (hidden || !name.startsWith("."));
    }

    // --- Changing

    /** A file on its way into the folder. Without a {@link #commit}, nothing stays of it. */
    final class Upload implements Closeable {
        /** The guest's path, with the name that it really gets. */
        final String path;
        /** The path in the source. */
        final String full;
        private final FileSink sink;
        /** Null if it replaces a file that didn't come from this guest. */
        private final InetAddress who;

        private Upload(String full, FileSink sink, InetAddress who) {
            this.full = full;
            this.path = outside(full);
            this.sink = sink;
            this.who = who;
        }

        void write(byte[] b, int from, int length) throws IOException {
            sink.write(b, from, length);
        }

        void commit() throws IOException {
            sink.commit();
            if (who != null) {
                synchronized (taken) {
                    added.put(full, who);
                }
            }
            changed(FilePath.parent(full));
        }

        @Override
        public void close() throws IOException {
            try {
                sink.close();
            } finally {
                free(full);
            }
        }
    }

    /**
     * Takes a new file. If its name is taken, it gets a number, and never replaces anything.
     *
     * @param folder one that {@link #find} gave
     * @param size -1 if the guest didn't say it
     * @param modified -1 if the guest didn't say it
     */
    Upload add(FileItem folder, String name, long size, long modified, InetAddress who, Stop stop) throws IOException {
        needAdd();
        String wanted = readable(name);
        check(wanted);
        for (int tries = 0;; tries++) {
            String full = null;
            boolean done = false;
            try {
                full = reserve(folder.path, wanted, stop);
                Upload u = new Upload(full, sink(full, size, modified, false, stop), who);
                done = true;
                return u;
            } catch (SourceException e) {
                if (tries > 4) throw e;
                if (e.kind == Kind.BAD_NAME && !plain(wanted).equals(wanted)) wanted = plain(wanted);
                else if (e.kind != Kind.EXISTS) throw e;
            } finally {
                if (!done && full != null) free(full);
            }
        }
    }

    /** Takes a file under exactly this name. What is there already is replaced, if the guest may do that. */
    Upload put(String path, InetAddress who, Stop stop) throws IOException {
        needAdd();
        String name = FilePath.name(path);
        check(name);
        String full = FilePath.join(folder(parent(path), who, stop).path, name);
        FileItem there = source.stat(full, stop);
        boolean own = own(full, who);
        if (there != null && (there.link || there.folder || !rights.change() && !own)) throw exists(name);
        synchronized (taken) {
            if (!taken.add(key(full))) throw exists(name);
        }
        boolean done = false;
        try {
            Upload u = new Upload(full, sink(full, -1, -1, there != null, stop), there == null || own ? who : null);
            done = true;
            return u;
        } finally {
            if (!done) free(full);
        }
    }

    private FileSink sink(String full, long size, long modified, boolean replace, Stop stop) throws IOException {
        FileSink sink = source.write(full, size, replace, stop);
        boolean done = false;
        try {
            if (modified >= 0) sink.setTime(modified);
            done = true;
            return sink;
        } finally {
            if (!done) sink.close();
        }
    }

    /** The first of "a.txt", "a (2).txt", "a (3).txt" that is free, kept for the caller. */
    private String reserve(String folder, String name, Stop stop) throws IOException {
        for (int n = 1; n < 10_000; n++) {
            stop.check();
            String full = FilePath.join(folder, n == 1 ? name : FilePath.numbered(name, n));
            synchronized (taken) {
                if (!taken.add(key(full))) continue;
            }
            boolean free = false;
            try {
                free = source.stat(full, stop) == null;
            } finally {
                if (!free) free(full);
            }
            if (free) return full;
        }
        throw exists(name);
    }

    private void free(String full) {
        synchronized (taken) {
            taken.remove(key(full));
        }
    }

    /** Android's storage doesn't tell "a" and "A" apart. */
    private static String key(String full) {
        return full.toLowerCase(Locale.ROOT);
    }

    void makeFolder(String path, InetAddress who, Stop stop) throws IOException {
        needAdd();
        String name = FilePath.name(path);
        check(name);
        String full = FilePath.join(folder(parent(path), who, stop).path, name);
        source.makeFolder(full, stop);
        synchronized (taken) {
            added.put(full, who);
        }
        changed(FilePath.parent(full));
    }

    /** The folder at this path. What is missing on the way is made, with names that the storage takes. */
    FileItem needFolder(String path, Stop stop) throws IOException {
        needAdd();
        FileItem at = top(stop);
        for (String name : path.split("/")) {
            if (name.isEmpty()) continue;
            String wanted = readable(name);
            check(wanted);
            try {
                at = step(at, wanted, stop);
            } catch (SourceException e) {
                if (e.kind != Kind.BAD_NAME) throw e;
                at = step(at, plain(wanted), stop);
            }
        }
        return at;
    }

    private FileItem step(FileItem at, String name, Stop stop) throws IOException {
        String full = FilePath.join(at.path, name);
        FileItem next = source.stat(full, stop);
        if (next == null) {
            try {
                source.makeFolder(full, stop);
                changed(at.path);
                return FileItem.folder(full, -1);
            } catch (SourceException e) {
                if (e.kind != Kind.EXISTS) throw e;
                next = source.stat(full, stop); // Another upload was faster.
            }
        }
        if (next == null || !next.folder) throw exists(name);
        return next;
    }

    void move(String from, String to, InetAddress who, Stop stop) throws IOException {
        FileItem item = mayChange(from, who, stop);
        String name = FilePath.name(to);
        check(name);
        String full = FilePath.join(folder(parent(to), who, stop).path, name);
        if (item.path.equals(full)) return;
        if (FilePath.isIn(item.path, full)) throw new SourceException(Kind.UNSUPPORTED, "A folder can't go into itself.");
        whileLocked(item, stop, () -> source.move(item.path, full, stop));
        synchronized (taken) {
            InetAddress by = added.remove(item.path);
            if (by != null) added.put(full, by);
        }
        Events.moved(source.id(), item.path, source.id(), full);
        changed(FilePath.parent(item.path));
        changed(FilePath.parent(full));
    }

    /** Deletes a file or a folder with everything in it, for good. */
    void delete(String path, InetAddress who, Stop stop) throws IOException {
        FileItem item = mayChange(path, who, stop);
        if (item.folder) needChange(); // Others can have put something into it.
        try {
            whileLocked(item, stop, () -> remove(item, stop));
        } finally {
            changed(FilePath.parent(item.path));
        }
    }

    /** Deletes a folder only if it is empty, as FTP wants it. */
    void deleteEmpty(String path, InetAddress who, Stop stop) throws IOException {
        FileItem item = mayChange(path, who, stop);
        if (!item.folder) throw missing(path);
        boolean[] unseen = {false};
        source.list(item.path, i -> unseen[0] |= i.link || !shown(i.name) && !own(i.path, who), stop);
        if (unseen[0]) throw new SourceException(Kind.DENIED, "“" + item.name + "” has hidden files in it. Only the device itself can delete it.");
        source.delete(item.path, stop);
        synchronized (taken) {
            added.remove(item.path);
        }
        changed(FilePath.parent(item.path));
    }

    private interface Work {
        void run() throws IOException;
    }

    /** What keeps its files in this folder, such as a vault that is open in the app, is locked until the work is done. */
    private void whileLocked(FileItem item, Stop stop, Work work) throws IOException {
        File folder = item.folder ? source.file(item.path) : null;
        List<Closeable> locks = new ArrayList<>();
        try {
            if (folder != null) for (FileSource s : Sources.keptIn(folder)) locks.add(s.lock(stop));
            work.run();
        } finally {
            for (Closeable c : locks) Wire.quiet(c);
        }
    }

    /** Also takes what the guest doesn't see. A link goes, but what it leads to stays. */
    private void remove(FileItem item, Stop stop) throws IOException {
        stop.check();
        if (item.folder) {
            List<FileItem> in = new ArrayList<>();
            source.list(item.path, in::add, stop);
            for (FileItem i : in) remove(i, stop);
        }
        source.delete(item.path, stop);
        synchronized (taken) {
            added.remove(item.path);
        }
    }

    void setTime(String path, long modified, InetAddress who, Stop stop) throws IOException {
        FileItem item = mayChange(path, who, stop);
        source.setTime(item.path, modified, stop);
        changed(FilePath.parent(item.path));
    }

    private FileItem mayChange(String path, InetAddress who, Stop stop) throws IOException {
        needAdd();
        FileItem item = find(path, who, stop);
        if (item.path.equals(root)) throw new SourceException(Kind.DENIED, "That is the shared folder itself.");
        if (!own(item.path, who)) needChange();
        return item;
    }

    /** At the end: removes what guests uploaded under a name for unfinished files and never gave another one. */
    void sweep() {
        List<String> rest = new ArrayList<>();
        synchronized (taken) {
            for (String full : added.keySet()) if (FileSink.isPart(FilePath.name(full))) rest.add(full);
        }
        for (String full : rest) {
            try {
                source.delete(full, Stop.NEVER);
            } catch (IOException e) {
                // It is gone already, or the card is out.
            }
        }
    }

    private void changed(String folder) {
        Events.changed(source.id(), folder);
    }

    // --- Names

    private void check(String name) throws SourceException {
        if (!FilePath.isName(name) || !Names.whole(name)) throw new SourceException(Kind.BAD_NAME, "This isn't a name for a file.");
        // This app on another device uploads under such a name first. Nobody sees the file before it gets its real one.
        if (FileSink.isPart(name)) return;
        if (!hidden && name.startsWith(".")) {
            throw new SourceException(Kind.DENIED, "Names that start with a dot can't be used here.");
        }
    }

    private static String readable(String name) {
        return Names.whole(name) ? name : plain(name);
    }

    /** A name that every storage in the device takes: without the signs that Windows and Android refuse, and not too long. */
    static String plain(String name) {
        String s = name.replaceAll("[\\\\:*?\"<>|\\p{Cntrl}\\p{Cs}]", "_").replaceAll("[. ]+$", "");
        if (s.isEmpty()) s = "_";
        String stem = FilePath.stem(s), ending = s.substring(stem.length());
        if (length(ending) > 20) {
            stem = s;
            ending = "";
        }
        while (length(stem) + length(ending) > LONGEST) stem = stem.substring(0, stem.offsetByCodePoints(stem.length(), -1));
        return stem + ending;
    }

    private static int length(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String parent(String path) throws SourceException {
        String p = FilePath.parent(path);
        if (p == null) throw new SourceException(Kind.DENIED, "That is the shared folder itself.");
        return p;
    }

    private void needAdd() throws SourceException {
        if (!rights.add()) throw new SourceException(Kind.DENIED, "This folder is shared for downloads only.");
    }

    private void needChange() throws SourceException {
        if (!rights.change()) throw new SourceException(Kind.DENIED, "Nothing in this folder can be changed from outside.");
    }

    private static SourceException missing(String path) {
        return new SourceException(Kind.NOT_FOUND, "“" + FilePath.name(path) + "” isn't there.");
    }

    private static SourceException exists(String name) {
        return new SourceException(Kind.EXISTS, "“" + name + "” is there already.");
    }
}
