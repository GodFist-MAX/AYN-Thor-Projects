package dev.thorfiles.archive;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads every file of an archive once and throws the bytes away, to find out which ones are damaged. It can be run again
 * after a password was missing, and goes on with the file that needed it.
 */
public final class Checkup {
    /** Told about each file before it is read, and now and then while it is. */
    public interface Way {
        void on(long bytes, long files, String path);
    }

    /** A file that can't be read, and why. */
    public static final class Bad {
        public final String path, why;

        Bad(String path, String why) {
            this.path = path;
            this.why = why;
        }
    }

    private static final int PIECE = 256 << 10;

    private final ArchiveSource archive;
    public final List<Bad> bad = new ArrayList<>();
    private List<String> files;
    private int next;
    private long bytes;
    private String kind;

    public Checkup(ArchiveSource archive) {
        this.archive = archive;
    }

    /** What kind of archive it is, such as "zip". */
    public String kind() {
        return kind;
    }

    /** How many files were looked at. */
    public long files() {
        return next;
    }

    public long bytes() {
        return bytes;
    }

    /** What is wrong with the archive's list, or null. Files behind that place are missing in it. */
    public String fault() {
        IOException e = archive.fault();
        return e == null ? null : e.getMessage();
    }

    public void run(Way way, Stop stop) throws IOException {
        if (files == null) files = archive.files(stop);
        kind = archive.kind();
        ByteBuffer b = ByteBuffer.allocate(PIECE);
        for (; next < files.size(); next++) {
            String path = files.get(next);
            long before = bytes, told = System.nanoTime();
            way.on(bytes, next, path);
            try (SeekableByteChannel in = archive.open(path, stop)) {
                while (true) {
                    stop.check();
                    b.clear();
                    int n = in.read(b);
                    if (n < 0) break;
                    bytes += n;
                    if (System.nanoTime() - told < 100_000_000) continue;
                    told = System.nanoTime();
                    way.on(bytes, next, path);
                }
            } catch (StoppedException e) {
                throw e;
            } catch (SourceException e) {
                switch (e.kind) {
                    case DAMAGED:
                    case UNSUPPORTED:
                    case NOT_FOUND:
                        bad.add(new Bad(path, e.getMessage()));
                        break;
                    default:
                        // The whole file comes again.
                        bytes = before;
                        throw e;
                }
            }
        }
        way.on(bytes, next, null);
    }
}
