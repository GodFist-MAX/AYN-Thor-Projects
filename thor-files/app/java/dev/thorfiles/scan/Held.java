package dev.thorfiles.scan;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** The sources that some work reads from. They stay open until it is over, and a vault among them doesn't lock itself. */
final class Held implements Closeable {
    private final Map<String, FileSource> open = new HashMap<>();
    private final Map<FileSource, Closeable> busy = new HashMap<>();
    private boolean closed;

    /** The source to work with. It can be another object than the one that was given, if that one is closed by now. */
    synchronized FileSource get(FileSource s) throws IOException {
        if (closed) throw new StoppedException();
        FileSource held = open.get(s.id());
        if (held == null) {
            held = Sources.hold(s);
            open.put(s.id(), held);
            busy.put(held, held.busy());
        }
        return held;
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (FileSource s : open.values()) {
            try {
                busy.get(s).close();
            } catch (IOException ignored) {
                // The source is gone, and with it what it kept open.
            }
            Sources.release(s);
        }
        open.clear();
        busy.clear();
    }
}
