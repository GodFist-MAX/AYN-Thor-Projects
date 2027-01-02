package dev.thorfiles.fs;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * Writes one of the app's own files anew. {@link #close} puts it in the place of the old one, once it is complete and on
 * the storage. After a failed write, after {@link #abort}, or if the app ends before, the old one stays as it was.
 */
public final class NewFile extends OutputStream {
    private static final String PART = ".thorfiles-part";

    private final File target, part;
    private final FileOutputStream file;
    private final OutputStream out;
    private boolean failed, closed;

    /** Makes the folder if it isn't there. */
    public NewFile(File target) throws IOException {
        this.target = target;
        File folder = target.getAbsoluteFile().getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("The app's own folder can't be written.");
        part = File.createTempFile("new", PART, folder);
        file = new FileOutputStream(part);
        out = new BufferedOutputStream(file, 32 * 1024);
    }

    /** Whether a file of the app's own folders is only a rest from a write that never ended. */
    public static boolean isRest(File f) {
        return f.getName().endsWith(PART);
    }

    /** Writes a whole small file. */
    public static void write(File target, byte[] content) throws IOException {
        try (NewFile f = new NewFile(target)) {
            f.write(content);
        }
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
        if (closed) throw new IOException("It is closed already.");
        boolean done = false;
        try {
            out.write(b, off, len);
            done = true;
        } finally {
            if (!done) failed = true;
        }
    }

    /** Gives up. The {@link #close} after it does nothing any more. */
    public void abort() {
        if (closed) return;
        closed = true;
        try {
            file.close();
        } catch (IOException ignored) {
            // It gets deleted anyway.
        }
        part.delete();
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        if (failed) {
            abort();
            throw new IOException("It couldn't be stored.");
        }
        try {
            out.flush();
            file.getFD().sync();
            file.close();
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            closed = true;
        } finally {
            abort();
        }
        try (FileChannel c = FileChannel.open(target.getAbsoluteFile().getParentFile().toPath(), StandardOpenOption.READ)) {
            c.force(true);
        }
    }
}
