package dev.thorfiles.vault;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.Consumer;

/** A vault's folder on the device's own storage, an SD card or a USB drive. */
final class FolderDisk implements Disk {
    private final Path root;

    FolderDisk(Path root) {
        this.root = root;
    }

    private Path at(String name) {
        return name.isEmpty() ? root : root.resolve(name);
    }

    @Override
    public Handle open(String name, Mode mode) throws IOException {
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
    }

    @Override
    public void move(String from, String to) throws IOException {
        Files.move(at(from), at(to), StandardCopyOption.ATOMIC_MOVE);
    }

    @Override
    public void delete(String name) throws IOException {
        Files.delete(at(name));
    }

    @Override
    public void makeFolder(String name) throws IOException {
        Files.createDirectory(at(name));
    }

    @Override
    public void list(String folder, Consumer<String> names) throws IOException {
        try (DirectoryStream<Path> all = Files.newDirectoryStream(at(folder))) {
            for (Path p : all) names.accept(p.getFileName().toString());
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    @Override
    public Entry look(String name) throws IOException {
        try {
            BasicFileAttributes a = Files.readAttributes(at(name), BasicFileAttributes.class, NOFOLLOW_LINKS);
            return new Entry(a.isDirectory(), a.size());
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    @Override
    public void syncFolder(String name) {
        // Some storage can't be asked this for a folder. It then decides by itself when it writes the names down.
        try (FileChannel c = FileChannel.open(at(name), READ)) {
            c.force(true);
        } catch (IOException ignored) {
        }
    }

    @Override
    public long[] space() {
        java.io.File f = root.toFile();
        return new long[]{f.getUsableSpace(), f.getTotalSpace()};
    }

    private static final class Channel implements Handle {
        private final FileChannel file;

        Channel(FileChannel file) {
            this.file = file;
        }

        @Override
        public int read(ByteBuffer to, long at) throws IOException {
            int all = 0;
            while (to.hasRemaining()) {
                int n = file.read(to, at + all);
                if (n < 0) return all > 0 ? all : -1;
                all += n;
            }
            return all;
        }

        @Override
        public void write(ByteBuffer from, long at) throws IOException {
            while (from.hasRemaining()) {
                int n = file.write(from, at);
                if (n <= 0) throw new EOFException("the storage takes no more");
                at += n;
            }
        }

        @Override
        public long size() throws IOException {
            return file.size();
        }

        @Override
        public void sync() throws IOException {
            file.force(true);
        }

        @Override
        public void close() throws IOException {
            file.close();
        }
    }
}
