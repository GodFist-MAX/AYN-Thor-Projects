package dev.thorfiles.vault;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Space;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Consumer;

/** A vault's folder on the device's own storage, an SD card or a USB drive. */
final class FolderDisk implements Disk {
    private static final long SURE = 1_000_000_000;

    private final Path root;
    private volatile long asked = System.nanoTime() - SURE;

    FolderDisk(File root) {
        this.root = root.toPath();
    }

    private Path at(String name) {
        return name.isEmpty() ? root : root.resolve(name);
    }

    @Override
    public Handle open(String name, Mode mode) throws IOException {
        try {
            switch (mode) {
                case READ:
                    return new Channel(FileChannel.open(at(name), READ, NOFOLLOW_LINKS));
                case CHANGE:
                    return new Channel(FileChannel.open(at(name), READ, WRITE, NOFOLLOW_LINKS));
                case NEW:
                    return new Channel(FileChannel.open(at(name), READ, WRITE, CREATE_NEW));
                default:
                    throw new AssertionError(mode);
            }
        } catch (IOException e) {
            throw explain(e);
        }
    }

    @Override
    public void move(String from, String to) throws IOException {
        try {
            DeviceSource.renameOver(at(from), at(to));
        } catch (IOException e) {
            throw explain(e);
        }
    }

    @Override
    public void delete(String name) throws IOException {
        try {
            Files.delete(at(name));
        } catch (IOException e) {
            throw explain(e);
        }
    }

    @Override
    public void makeFolder(String name) throws IOException {
        try {
            Files.createDirectory(at(name));
        } catch (IOException e) {
            throw explain(e);
        }
    }

    @Override
    public void list(String folder, Consumer<String> names) throws IOException {
        try (DirectoryStream<Path> all = Files.newDirectoryStream(at(folder))) {
            for (Path p : all) names.accept(p.getFileName().toString());
        } catch (DirectoryIteratorException e) {
            throw explain(e.getCause());
        } catch (IOException e) {
            throw explain(e);
        }
    }

    @Override
    public boolean has(String name) throws IOException {
        if (Files.exists(at(name), NOFOLLOW_LINKS)) return true;
        online();
        return false;
    }

    @Override
    public long size(String name) throws IOException {
        BasicFileAttributes a = look(name);
        return a == null || !a.isRegularFile() ? -1 : a.size();
    }

    /**
     * Android remembers what it knows about a file of the shared storage, also when somebody with root has taken the file
     * away behind its back. Only opening it asks the storage again, which takes too long to do it each time.
     */
    @Override
    public Object mark(String name) throws IOException {
        BasicFileAttributes a = look(name);
        long now = System.nanoTime();
        if (a != null && a.isRegularFile() && now - asked >= SURE) {
            try {
                FileChannel.open(at(name), READ, NOFOLLOW_LINKS).close();
            } catch (IOException e) {
                IOException why = explain(e);
                if (SourceException.kind(why) == Kind.NOT_FOUND) return null;
                throw why;
            }
            asked = now;
        }
        return a == null ? null : Arrays.asList(a.fileKey(), a.lastModifiedTime(), a.size());
    }

    private BasicFileAttributes look(String name) throws IOException {
        try {
            return Files.readAttributes(at(name), BasicFileAttributes.class, NOFOLLOW_LINKS);
        } catch (IOException e) {
            IOException why = explain(e);
            if (SourceException.kind(why) == Kind.NOT_FOUND) return null;
            throw why;
        }
    }

    @Override
    public void sync(String folder) {
        // Some storage can't be asked this for a folder. It then decides by itself when it writes the names down.
        try (FileChannel c = FileChannel.open(at(folder), READ)) {
            c.force(true);
        } catch (IOException ignored) {
        }
    }

    @Override
    public Space space() throws IOException {
        online();
        return new DeviceSource("", "", volume().toFile(), null).space("/", Stop.NEVER);
    }

    /** The whole card or drive that the folder is on, because only that says how big a file can be there. */
    private Path volume() {
        for (Path p = root; p.getParent() != null; p = p.getParent()) {
            String in = p.getParent().toString();
            if (in.equals("/storage") && !p.endsWith("emulated") || in.equals("/mnt/media_rw")) return p;
        }
        return root;
    }

    /** A card that was pulled out takes the folder along. Its files aren't deleted then, they are out of reach. */
    private void online() throws SourceException {
        if (!Files.isDirectory(root)) {
            throw new SourceException(Kind.OFFLINE, "The folder of this vault isn't there. Is its card in the device?");
        }
    }

    private IOException explain(IOException e) throws SourceException {
        if (e instanceof SourceException || e instanceof ClosedChannelException) return e;
        online();
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        if (e instanceof NoSuchFileException || e instanceof NotDirectoryException || m.contains("is a directory")) {
            return new SourceException(Kind.NOT_FOUND, "A file of this vault isn't there any more.", e);
        }
        if (e instanceof FileAlreadyExistsException || e instanceof DirectoryNotEmptyException) {
            return new SourceException(Kind.EXISTS, "There is something in the way in the vault's folder.", e);
        }
        if (m.contains("no space left") || m.contains("quota exceeded")) {
            return new SourceException(Kind.NO_SPACE, "The storage that this vault is on is full.", e);
        }
        if (m.contains("file too large")) {
            return new SourceException(Kind.TOO_BIG, "This is too big for the file system that the vault is on.", e);
        }
        if (m.contains("not connected") || m.contains("connection abort") || m.contains("no such device")) {
            return new SourceException(Kind.OFFLINE, "The storage that this vault is on isn't connected any more.", e);
        }
        // The first one is what Android says, the second one Linux.
        if (m.contains("i/o error") || m.contains("input/output error") || m.contains("structure needs cleaning")) {
            return new SourceException(Kind.DAMAGED, "The storage that this vault is on has a fault.", e);
        }
        if (m.contains("read-only")) {
            return new SourceException(Kind.DENIED, "The storage that this vault is on can only be read.", e);
        }
        if (e instanceof AccessDeniedException || m.contains("permitted") || m.contains("denied")) {
            return new SourceException(Kind.DENIED, "Android doesn't let the app into this vault's folder.", e);
        }
        return new SourceException(Kind.UNSUPPORTED, "The storage that this vault is on didn't do what it should.", e);
    }

    private final class Channel implements Handle {
        private final FileChannel file;

        Channel(FileChannel file) {
            this.file = file;
        }

        @Override
        public int read(ByteBuffer to, long at) throws IOException {
            int all = 0;
            try {
                while (to.hasRemaining()) {
                    int n = file.read(to, at + all);
                    if (n < 0) return all > 0 ? all : -1;
                    all += n;
                }
                return all;
            } catch (IOException e) {
                throw explain(e);
            }
        }

        @Override
        public void write(ByteBuffer from, long at) throws IOException {
            try {
                while (from.hasRemaining()) at += file.write(from, at);
            } catch (IOException e) {
                throw explain(e);
            }
        }

        @Override
        public long size() throws IOException {
            try {
                return file.size();
            } catch (IOException e) {
                throw explain(e);
            }
        }

        @Override
        public void sync() throws IOException {
            try {
                file.force(true);
            } catch (IOException e) {
                throw explain(e);
            }
        }

        /** Whoever writes has asked for {@link #sync} before, so nothing is lost if this fails. */
        @Override
        public void close() {
            try {
                file.close();
            } catch (IOException ignored) {
                // That is what Android's shared storage says when the file was deleted or replaced in the meantime.
            }
        }
    }
}
