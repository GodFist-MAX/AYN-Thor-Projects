package dev.thorfiles.vault;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deletes a file after writing over it. That helps against programs that bring back deleted files from a card, because
 * those find only noise. It is no promise: flash storage can have kept the old contents somewhere else.
 */
final class Wiped {
    private static final int BLOCK = 1 << 20;
    /** Whoever finds a file with this name knows that it is in a vault already, and may finish the job. */
    private static final String HALF = ".wiped-";
    private static final Set<Path> ACTIVE = ConcurrentHashMap.newKeySet();

    private Wiped() {
    }

    static void delete(File file, Stop stop) throws IOException {
        stop.check();
        // Nobody should find a file under its old name with something else in it, also not after a crash in the middle.
        Path now = new File(file.getParentFile(), HALF + FileSink.partName().substring(1)).toPath();
        ACTIVE.add(now);
        try {
            Files.move(file.toPath(), now, StandardCopyOption.ATOMIC_MOVE);
            wipe(now, stop);
        } catch (NoSuchFileException e) {
            // Somebody else has deleted it, or its card is out.
            if (!file.getParentFile().isDirectory()) throw failed(file, e);
        } catch (IOException e) {
            throw failed(file, e);
        } finally {
            ACTIVE.remove(now);
        }
    }

    /** Does the rest for files in this folder whose turn was interrupted: because the battery fell out, or the card. */
    static void finish(File folder, Stop stop) throws IOException {
        try (DirectoryStream<Path> all = Files.newDirectoryStream(folder.toPath(), p -> isHalf(p.getFileName().toString()))) {
            for (Path p : all) {
                stop.check();
                if (!ACTIVE.add(p)) continue;
                try {
                    if (Files.isRegularFile(p, NOFOLLOW_LINKS)) wipe(p, stop);
                } finally {
                    ACTIVE.remove(p);
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    private static boolean isHalf(String name) {
        return name.startsWith(HALF) && FileSink.isPart(name);
    }

    private static void wipe(Path file, Stop stop) throws IOException {
        try (FileChannel c = FileChannel.open(file, StandardOpenOption.WRITE, NOFOLLOW_LINKS)) {
            long size = c.size();
            // It is in the vault already, so stopping only means that the rest goes without this.
            for (long at = 0; at < size && !stop.stopped(); ) {
                ByteBuffer noise = ByteBuffer.wrap(Crypto.random((int) Math.min(BLOCK, size - at)));
                while (noise.hasRemaining()) at += c.write(noise, at);
            }
            c.force(true);
        } catch (IOException e) {
            // A card that can't be written well any more still deletes.
        }
        Files.delete(file);
    }

    private static SourceException failed(File file, IOException why) {
        return new SourceException(SourceException.Kind.DENIED, "“" + file.getName() + "” is in the vault now, but the original couldn't be deleted.", why);
    }
}
