package dev.thorfiles.archive;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSink;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where a new archive goes: one file, or several parts of the same size. Nothing of it has its real name before all of
 * it is there, as far as the place can rename files, and without {@link #finish} nothing stays.
 */
final class Output implements Closeable {
    private final FileSource to;
    private final String folder, name;
    private final long part;
    private final Stop stop;
    private final boolean renames;
    /** The paths of the parts that are written already. */
    private final List<String> parts = new ArrayList<>();
    private FileSink sink;
    private long inPart, at;
    private boolean finished;

    /** A part size of 0 makes one file. */
    Output(FileSource to, String folder, String name, long part, Stop stop) {
        this.to = to;
        this.folder = folder;
        this.name = name;
        this.part = part;
        this.stop = stop;
        renames = to != null && to.can().contains(Can.MOVE);
    }

    /** Only counts. */
    static Output counter() {
        return new Output(null, "/", "", 0, Stop.NEVER);
    }

    /** Whether nothing is written. */
    boolean counts() {
        return to == null;
    }

    /** Forgets what was counted from there on. */
    void back(long at) {
        this.at = at;
    }

    /** The name of a part, counted from 0. */
    static String part(String name, int i) {
        return name + String.format(Locale.ROOT, ".%03d", i + 1);
    }

    /** Throws if something with one of its names is there already. */
    void free() throws IOException {
        if (to == null) return;
        taken(name);
        if (part > 0) taken(part(name, 0));
    }

    private void taken(String name) throws IOException {
        if (to.stat(FilePath.join(folder, name), stop) != null) throw new SourceException(SourceException.Kind.EXISTS, "“" + name + "” is there already.");
    }

    long position() {
        return at;
    }

    void write(byte[] b) throws IOException {
        write(b, 0, b.length);
    }

    void write(byte[] b, int off, int len) throws IOException {
        at += len;
        if (to == null) return;
        while (len > 0) {
            if (sink == null) open();
            int n = part > 0 ? (int) Math.min(len, part - inPart) : len;
            sink.write(b, off, n);
            off += n;
            len -= n;
            inPart += n;
            if (inPart == part) shut();
        }
    }

    private void open() throws IOException {
        String n = part <= 0 ? name : renames ? FileSink.partName() : part(name, parts.size());
        sink = to.write(FilePath.join(folder, n), -1, false, stop);
        if (part > 0) parts.add(FilePath.join(folder, n));
        inPart = 0;
    }

    private void shut() throws IOException {
        if (sink == null) return;
        sink.commit();
        sink.close();
        sink = null;
    }

    /** Whether {@link #patch} works here. Only files on this device can be written to at any place. */
    boolean patches() {
        return to != null && to.file(folder) != null;
    }

    /** Writes over something that is there already. */
    void patch(long at, byte[] b) throws IOException {
        for (int off = 0; off < b.length; ) {
            int i = part > 0 ? (int) ((at + off) / part) : 0;
            long in = part > 0 ? (at + off) % part : at + off;
            int n = part > 0 ? (int) Math.min(b.length - off, part - in) : b.length;
            boolean open = part <= 0 || i == parts.size() - 1 && sink != null;
            try (RandomAccessFile f = new RandomAccessFile(to.file(open ? sink.part() : parts.get(i)), "rw")) {
                f.seek(in);
                f.write(b, off, n);
                // The open one is brought to the disk with everything else at its end.
                if (!open) f.getFD().sync();
            }
            off += n;
        }
    }

    /** Gives everything its name. Returns the paths. */
    List<String> finish() throws IOException {
        if (sink == null && parts.isEmpty()) open();
        shut();
        List<String> all = new ArrayList<>();
        if (part <= 0) {
            all.add(FilePath.join(folder, name));
        } else {
            for (int i = 0; i < parts.size(); i++) {
                // A single part is the whole file.
                String path = !renames ? parts.get(i) : FilePath.join(folder, parts.size() == 1 ? name : part(name, i));
                if (renames) to.move(parts.get(i), path, stop);
                parts.set(i, path);
                all.add(path);
            }
        }
        finished = true;
        return all;
    }

    /** Without a finish before, everything is deleted. */
    @Override
    public void close() throws IOException {
        if (finished || to == null) return;
        finished = true;
        IOException failed = null;
        if (sink != null) {
            try {
                sink.close();
            } catch (IOException e) {
                failed = e;
            }
        }
        for (String p : parts) {
            try {
                // The one that was open is gone already.
                if (to.stat(p, Stop.NEVER) != null) to.delete(p, Stop.NEVER);
            } catch (IOException e) {
                failed = e;
            }
        }
        if (failed != null) throw failed;
    }
}
