package dev.thorfiles.vault;

import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Deletes a file after writing over it. That helps against programs that bring back deleted files from a card, because
 * those find only noise. It is no promise: flash storage can have kept the old contents somewhere else.
 */
final class Wiped {
    private static final int BLOCK = 1 << 20;

    private Wiped() {
    }

    static void delete(File file, Stop stop) throws IOException {
        stop.check();
        // Nobody should find a file under its old name with something else in it, also not after a crash in the middle.
        File now = new File(file.getParentFile(), FileSink.partName());
        try {
            Files.move(file.toPath(), now.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (NoSuchFileException e) {
            return;
        } catch (IOException e) {
            throw failed(file, e);
        }
        try (FileChannel c = FileChannel.open(now.toPath(), StandardOpenOption.WRITE)) {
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
        try {
            Files.delete(now.toPath());
        } catch (IOException e) {
            throw failed(file, e);
        }
    }

    private static SourceException failed(File file, IOException why) {
        return new SourceException(SourceException.Kind.DENIED, "“" + file.getName() + "” is in the vault now, but the original couldn't be deleted.", why);
    }
}
