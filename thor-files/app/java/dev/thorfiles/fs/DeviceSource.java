package dev.thorfiles.fs;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** One volume of this device: the internal storage, an SD card or a USB drive, through its real files. */
public final class DeviceSource implements FileSource {
    /** Tells about changes in a folder. Android's own way to do that isn't part of plain Java. */
    public interface Watcher {
        Closeable watch(File folder, Runnable changed) throws IOException;
    }

    /** What a file on a card with FAT32 can hold at most. */
    private static final long MOST_ON_FAT = 0xFFFFFFFFL;
    /** Characters that Windows' file systems, and with them Android's shared storage, don't have in names. */
    private static final String ODD = "\"*:<>?\\|\u007f";

    private final String id, name;
    private final Path root;
    private final Watcher watcher;
    private final Set<Can> can;

    public DeviceSource(String id, String name, File root, Watcher watcher) {
        this.id = id;
        this.name = name;
        this.root = root.toPath().toAbsolutePath().normalize();
        this.watcher = watcher;
        EnumSet<Can> c = EnumSet.of(Can.WRITE, Can.MOVE, Can.SET_TIME, Can.SPACE);
        if (watcher != null) c.add(Can.WATCH);
        can = Collections.unmodifiableSet(c);
    }

    /**
     * Android shows cards through a layer of its own that doesn't say what file system they have, but the card itself is
     * in the list of what is mounted.
     */
    private boolean isFat() {
        try {
            for (String line : Files.readAllLines(Paths.get("/proc/self/mounts"), StandardCharsets.ISO_8859_1)) {
                String[] f = line.split(" ");
                if (f.length > 2 && f[1].equals("/mnt/media_rw/" + root.getFileName())) return f[2].equals("vfat") || f[2].equals("msdos");
            }
        } catch (IOException ignored) {
            // Not known, then.
        }
        return false;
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
        return can;
    }

    @Override
    public File file(String path) {
        return real(path).toFile();
    }

    /** The path in this source of a real file, or null if it lies elsewhere. */
    public String pathOf(File file) {
        Path p = file.toPath().toAbsolutePath().normalize();
        if (!p.startsWith(root)) return null;
        String rest = root.relativize(p).toString();
        return rest.isEmpty() ? "/" : "/" + rest;
    }

    private Path real(String path) {
        String clean = FilePath.clean(path);
        if (clean == null) throw new IllegalArgumentException("not a path in this source: " + path);
        return clean.equals("/") ? root : root.resolve(clean.substring(1));
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        try {
            return item(path, real(path));
        } catch (NoSuchFileException | NotDirectoryException e) {
            online();
            return null;
        } catch (FileSystemException e) {
            if (says(e, "not a directory")) return null;
            throw explain(e, path, "opened");
        }
    }

    private static FileItem item(String path, Path p) throws IOException {
        BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        return new FileItem(path, a.isDirectory(), a.isSymbolicLink(), a.size(), a.lastModifiedTime().toMillis());
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
        String base = folder.equals("/") ? "/" : folder + "/";
        try (DirectoryStream<Path> all = Files.newDirectoryStream(real(folder))) {
            for (Path p : all) {
                stop.check();
                FileItem item;
                try {
                    item = item(base + p.getFileName(), p);
                } catch (NoSuchFileException e) {
                    online();
                    continue; // Deleted while the folder was being read.
                } catch (FileSystemException e) {
                    item = new FileItem(base + p.getFileName(), false, false, -1, -1);
                }
                out.accept(item);
            }
        } catch (DirectoryIteratorException e) {
            throw explain(e.getCause(), folder, "opened");
        } catch (StoppedException e) {
            throw e;
        } catch (IOException e) {
            throw explain(e, folder, "opened");
        }
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        Path p = real(path);
        try {
            if (Files.isDirectory(p)) throw new SourceException(SourceException.Kind.UNSUPPORTED, quoted(path) + " is a folder.");
            FileChannel ch = FileChannel.open(p, StandardOpenOption.READ);
            return stop == Stop.NEVER ? ch : new StoppableChannel(ch, stop);
        } catch (SourceException e) {
            throw e;
        } catch (IOException e) {
            throw explain(e, path, "opened");
        }
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        Path target = real(path);
        try {
            needFolder(path);
            BasicFileAttributes there = attributes(target);
            if (there != null && there.isDirectory()) throw exists(path);
            if (there != null && !replace) throw exists(path);
            if (size > target.getParent().toFile().getUsableSpace()) {
                online();
                throw new SourceException(SourceException.Kind.NO_SPACE, "There isn't enough room on " + name + " for " + quoted(path) + ".");
            }
            if (size > MOST_ON_FAT && isFat()) {
                throw new SourceException(SourceException.Kind.TOO_BIG, name + " can't hold files of 4 GB or more, and " + quoted(path) + " is that big.");
            }
            if (there == null) tryName(target, path);
            Path part = target.resolveSibling(FileSink.partName());
            return new Sink(path, target, part, FileChannel.open(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), size, replace, stop);
        } catch (SourceException e) {
            throw e;
        } catch (IOException e) {
            throw explain(e, path, "written");
        }
    }

    /**
     * Finds out before the work whether the name can be there at all. Android's shared storage refuses some characters,
     * and an unfinished file has another name, so that would only show after the last byte. A short-lived file with the
     * same characters tells.
     */
    private void tryName(Path target, String path) throws IOException {
        String n = target.getFileName().toString();
        if (n.getBytes(StandardCharsets.UTF_8).length > 255) throw badName(quoted(path) + " is too long for a name.", null);
        StringBuilder odd = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 32) throw badName("A name can't have line breaks or other invisible signs in it.", null);
            if (ODD.indexOf(c) >= 0 && odd.indexOf(String.valueOf(c)) < 0) odd.append(c);
        }
        if (odd.length() == 0) return;
        Path probe = target.resolveSibling("." + odd + FileSink.partName());
        try {
            Files.createFile(probe);
        } catch (IOException e) {
            throw badName("Names on " + name + " can't have " + String.join(" ", odd.toString().split("")) + " in them.", e);
        }
        Files.delete(probe);
    }

    private final class Sink extends FileSink {
        private final String path;
        private final Path target, part;
        private final FileChannel out;
        private final long size;
        private final boolean replace;
        private final Stop stop;
        private long written, time = -1;
        private boolean done;

        Sink(String path, Path target, Path part, FileChannel out, long size, boolean replace, Stop stop) {
            this.path = path;
            this.target = target;
            this.part = part;
            this.out = out;
            this.size = size;
            this.replace = replace;
            this.stop = stop;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            stop.check();
            try {
                ByteBuffer from = ByteBuffer.wrap(b, off, len);
                while (from.hasRemaining()) written += out.write(from);
            } catch (IOException e) {
                throw explain(e, path, "written");
            }
        }

        @Override
        public void setTime(long modified) {
            time = modified;
        }

        @Override
        public String part() {
            return pathOf(part.toFile());
        }

        @Override
        public void commit() throws IOException {
            if (done) return;
            stop.check();
            try {
                if (size >= 0 && written != size) {
                    throw new SourceException(SourceException.Kind.DAMAGED,
                            quoted(path) + " didn't arrive whole: " + written + " of " + size + " bytes.");
                }
                if (time >= 0) Files.setLastModifiedTime(part, FileTime.fromMillis(time));
                out.force(true);
                out.close();
                if (replace) {
                    FileTime now = time >= 0 ? FileTime.fromMillis(time) : Files.getLastModifiedTime(part);
                    renameOver(part, target);
                    setTimeIfPossible(target, now);
                } else {
                    moveToFree(part, target, false);
                }
                done = true;
                settle(target.getParent());
            } catch (FileAlreadyExistsException e) {
                throw exists(path);
            } catch (SourceException e) {
                throw e;
            } catch (IOException e) {
                throw explain(e, path, "written");
            }
        }

        @Override
        public void close() throws IOException {
            out.close();
            if (!done) Files.deleteIfExists(part);
            done = true;
        }
    }

    /**
     * A rename that never replaces. The new name is taken first with an empty file or folder, which fails if anything
     * is there, and the rename then goes over that: between a check and a plain rename, another app could put a file there.
     */
    private static void moveToFree(Path from, Path to, boolean folder) throws IOException {
        FileTime time = Files.getLastModifiedTime(from, LinkOption.NOFOLLOW_LINKS);
        if (folder) Files.createDirectory(to);
        else Files.createFile(to);
        try {
            if (!folder) setTimeIfPossible(to, time);
            renameOver(from, to);
            // Two names of one file make a rename that reports success and does nothing.
            if (attributes(from) != null) throw new FileSystemException(from.toString(), to.toString(), "the rename did nothing");
        } catch (IOException | RuntimeException e) {
            try {
                if (folder || Files.size(to) == 0) Files.deleteIfExists(to);
            } catch (IOException ignored) {
                // The first failure is the one that counts.
            }
            throw e;
        }
    }

    /**
     * Puts a file in the place of another one, and it keeps its date. Also for parts that keep files on shared storage by
     * themselves. Linux writes the date of the file that is gone to the disk once more, at once or a little later, and
     * Android's storage service looks that file up by its name, where the new one is by then. So the new one would get the
     * old date, and nobody would see it before the next start of the device. A file that is open for writing is found
     * without its name, so the old one has to be, until it is gone.
     *
     * <p>In case a device does that in another way, {@link DeviceSource} gives both files the same date as well.
     */
    public static void renameOver(Path from, Path to) throws IOException {
        FileChannel old = null;
        try {
            if (Files.isRegularFile(to, LinkOption.NOFOLLOW_LINKS)) old = FileChannel.open(to, StandardOpenOption.WRITE);
        } catch (IOException ignored) {
            // Shared storage has no files that are only for reading, so this is another place, and it goes without.
        }
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try {
                if (old != null) old.close();
            } catch (IOException ignored) {
                // Nothing was written to it.
            }
        }
    }

    private static void setTimeIfPossible(Path p, FileTime time) {
        try {
            Files.setLastModifiedTime(p, time);
        } catch (IOException ignored) {
            // The date isn't worth losing the file for.
        }
    }

    /**
     * From a.txt to A.txt. Storage that doesn't tell them apart finds the file itself under the new name, so that name
     * can't be taken first. FAT32 and exFAT report success and keep the old letters. There it takes two steps, over a
     * name that the user can see in case the second one never comes.
     */
    private static void changeLetters(Path from, Path to, boolean folder) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (FileAlreadyExistsException e) {
            // FAT32 says so for some short names, such as ÄPFEL.TXT, and does nothing.
        }
        if (isListed(to)) return;
        Path between = to.resolveSibling(to.getFileName() + "~");
        while (attributes(between) != null) between = between.resolveSibling(between.getFileName() + "~");
        moveToFree(from, between, folder);
        try {
            moveToFree(between, to, folder);
        } catch (IOException | RuntimeException e) {
            moveToFree(between, from, folder);
            throw e;
        }
    }

    /**
     * Whether the folder has the name with exactly these letters. Android's storage layer also needs somebody to read
     * the folder before it finds a name of which only the letters' case is new.
     */
    private static boolean isListed(Path p) throws IOException {
        boolean found = false;
        try (DirectoryStream<Path> all = Files.newDirectoryStream(p.getParent())) {
            for (Path one : all) found |= one.getFileName().equals(p.getFileName());
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        return found;
    }

    /**
     * Writes the folder's list of names to the disk. Without it, a rename can be undone by a dead battery. When a card is
     * pulled at this moment, Linux goes on showing the new name from its memory, and no other call fails.
     */
    private void settle(Path folder) throws IOException {
        try (FileChannel ch = FileChannel.open(folder, StandardOpenOption.READ)) {
            ch.force(true);
        } catch (IOException e) {
            online();
            if (isLost(e)) throw e;
            // Some file systems can't do that for a folder, each with an answer of its own. Then there is nothing more to do.
        }
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
        Path p = real(path);
        try {
            needFolder(path);
            tryName(p, path);
            Files.createDirectory(p);
        } catch (FileAlreadyExistsException e) {
            throw exists(path);
        } catch (SourceException e) {
            throw e;
        } catch (IOException e) {
            throw explain(e, path, "made");
        }
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
        Path a = real(from), b = real(to);
        try {
            BasicFileAttributes what = attributes(a);
            if (what == null) throw new NoSuchFileException(from);
            if (FilePath.isIn(from, to) && !from.equals(to) && what.isDirectory()) {
                throw new SourceException(SourceException.Kind.UNSUPPORTED, "A folder can't go into itself.");
            }
            needFolder(to);
            tryName(b, to);
            boolean taken = attributes(b) != null;
            boolean sameFile = taken && Files.isSameFile(a, b);
            if (taken && !sameFile) throw exists(to);
            if (sameFile || from.equalsIgnoreCase(to)) changeLetters(a, b, what.isDirectory());
            else moveToFree(a, b, what.isDirectory());
            settle(b.getParent());
            if (!a.getParent().equals(b.getParent())) settle(a.getParent());
        } catch (FileAlreadyExistsException e) {
            throw exists(to);
        } catch (AtomicMoveNotSupportedException e) {
            throw new SourceException(SourceException.Kind.UNSUPPORTED, quoted(from) + " is on another volume.", e);
        } catch (SourceException e) {
            throw e;
        } catch (IOException e) {
            throw explain(e, from, "moved");
        }
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
        if (path.equals("/")) throw new SourceException(SourceException.Kind.DENIED, name + " itself can't be deleted.");
        try {
            Files.delete(real(path));
        } catch (DirectoryNotEmptyException e) {
            throw new SourceException(SourceException.Kind.EXISTS, quoted(path) + " isn't empty.", e);
        } catch (IOException e) {
            throw explain(e, path, "deleted");
        }
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
        try {
            Files.setLastModifiedTime(real(path), FileTime.fromMillis(modified));
        } catch (IOException e) {
            throw explain(e, path, "changed");
        }
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        online();
        File f = root.toFile();
        long total = f.getTotalSpace();
        return total <= 0 ? null : new Space(total, f.getUsableSpace(), isFat() ? MOST_ON_FAT : -1);
    }

    @Override
    public Closeable watch(String folder, Runnable changed) throws IOException {
        return watcher == null ? null : watcher.watch(real(folder).toFile(), changed);
    }

    @Override
    public String follow(String link, Stop stop) throws IOException {
        try {
            return pathOf(real(link).toRealPath().toFile());
        } catch (NoSuchFileException | FileSystemLoopException e) {
            return null;
        } catch (IOException e) {
            throw explain(e, link, "opened");
        }
    }

    /** The folder that something new goes into. */
    private void needFolder(String path) throws SourceException {
        String folder = FilePath.parent(path);
        if (folder != null && Files.isDirectory(real(folder))) return;
        online();
        throw new SourceException(SourceException.Kind.NOT_FOUND, "The folder for " + quoted(path) + " isn't there any more.");
    }

    private static BasicFileAttributes attributes(Path p) throws IOException {
        try {
            return Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    /** A pulled card takes its root folder along. Its files aren't deleted then, they are out of reach. */
    private void online() throws SourceException {
        if (!Files.isDirectory(root)) throw new SourceException(SourceException.Kind.OFFLINE, name + " isn't connected any more.");
    }

    private static String quoted(String path) {
        return path.equals("/") ? "This folder" : "“" + FilePath.name(path) + "”";
    }

    private static SourceException exists(String path) {
        return new SourceException(SourceException.Kind.EXISTS, quoted(path) + " is there already.");
    }

    private static SourceException badName(String why, Throwable cause) {
        return new SourceException(SourceException.Kind.BAD_NAME, why, cause);
    }

    private static boolean says(IOException e, String what) {
        String m = e instanceof FileSystemException ? ((FileSystemException) e).getReason() : e.getMessage();
        return m != null && m.toLowerCase(Locale.ROOT).contains(what);
    }

    /** Whether the error says that nothing more gets onto this storage. */
    static boolean isLost(IOException e) {
        return isReadOnly(e) || isGone(e) || isFaulty(e);
    }

    private static boolean isReadOnly(IOException e) {
        return says(e, "read-only");
    }

    private static boolean isGone(IOException e) {
        return says(e, "not connected") || says(e, "connection abort") || says(e, "no such device");
    }

    private static boolean isFaulty(IOException e) {
        // The first one is what Android says, the second one Linux.
        return says(e, "i/o error") || says(e, "input/output error") || says(e, "structure needs cleaning");
    }

    private IOException explain(IOException e, String path, String what) {
        if (e instanceof SourceException || e instanceof StoppedException) return e;
        try {
            online();
        } catch (SourceException offline) {
            return offline;
        }
        if (e instanceof NoSuchFileException) {
            return new SourceException(SourceException.Kind.NOT_FOUND, quoted(path) + " isn't there any more.", e);
        }
        if (says(e, "no space left") || says(e, "quota exceeded")) {
            return new SourceException(SourceException.Kind.NO_SPACE, name + " is full.", e);
        }
        if (says(e, "file too large")) {
            return new SourceException(SourceException.Kind.TOO_BIG, quoted(path) + " is too big for the file system of " + name + ".", e);
        }
        if (says(e, "invalid argument") || says(e, "name too long") || says(e, "illegal byte sequence") || says(e, "invalid or incomplete")) {
            return badName(quoted(path) + " isn't a name that " + name + " can hold.", e);
        }
        if (isReadOnly(e)) {
            return new SourceException(SourceException.Kind.DENIED, name + " can only be read.", e);
        }
        if (isGone(e)) {
            return new SourceException(SourceException.Kind.OFFLINE, name + " isn't connected any more.", e);
        }
        if (isFaulty(e)) {
            return new SourceException(SourceException.Kind.DAMAGED, name + " has a fault at " + quoted(path) + ".", e);
        }
        if (e instanceof AccessDeniedException || says(e, "permitted") || says(e, "denied")) {
            return new SourceException(SourceException.Kind.DENIED, "Android doesn't let " + quoted(path) + " be " + what + ".", e);
        }
        return new SourceException(SourceException.Kind.UNSUPPORTED, quoted(path) + " can't be " + what + ".", e);
    }

    /** A file channel that closes when its call is stopped, which ends a read that hangs on a bad card. */
    private static final class StoppableChannel implements SeekableByteChannel {
        private final FileChannel in;
        private final Stop stop;
        private final Runnable closer;

        StoppableChannel(FileChannel in, Stop stop) {
            this.in = in;
            this.stop = stop;
            closer = () -> {
                try {
                    in.close();
                } catch (IOException ignored) {
                    // Nobody reads from it any more.
                }
            };
            stop.onStop(closer);
        }

        @Override
        public int read(ByteBuffer to) throws IOException {
            stop.check();
            return in.read(to);
        }

        @Override
        public int write(ByteBuffer from) throws IOException {
            return in.write(from);
        }

        @Override
        public long position() throws IOException {
            return in.position();
        }

        @Override
        public SeekableByteChannel position(long at) throws IOException {
            in.position(at);
            return this;
        }

        @Override
        public long size() throws IOException {
            return in.size();
        }

        @Override
        public SeekableByteChannel truncate(long size) throws IOException {
            in.truncate(size);
            return this;
        }

        @Override
        public boolean isOpen() {
            return in.isOpen();
        }

        @Override
        public void close() throws IOException {
            stop.forget(closer);
            in.close();
        }
    }
}
