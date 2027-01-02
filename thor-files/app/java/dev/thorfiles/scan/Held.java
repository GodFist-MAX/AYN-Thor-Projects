package dev.thorfiles.scan;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.StoppedException;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** The sources that somebody works with. They stay open until it is over. */
final class Held implements Closeable {
    private final boolean busy;
    private final Map<String, FileSource> open = new HashMap<>();
    private final Map<FileSource, Closeable> work = new HashMap<>();
    private boolean closed;

    /** With "busy", a vault among them doesn't lock itself meanwhile. */
    Held(boolean busy) {
        this.busy = busy;
    }

    /** The source to work with. It can be another object than the one that was given, if that one is closed by now. */
    synchronized FileSource get(FileSource s) throws IOException {
        if (closed) throw new StoppedException();
        FileSource held = open.get(s.id());
        if (held == null) {
            held = Sources.hold(s);
            open.put(s.id(), held);
            if (busy) work.put(held, held.busy());
        }
        return held;
    }

    @Override
    public synchronized void close() {
        closed = true;
        for (Closeable c : work.values()) {
            try {
                c.close();
            } catch (IOException ignored) {
                // The source is gone, and with it what it kept open.
            }
        }
        for (FileSource s : open.values()) Sources.release(s);
        open.clear();
        work.clear();
    }
}
