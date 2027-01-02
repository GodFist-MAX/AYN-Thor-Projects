package dev.thorfiles.ops;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/** A job's sources by their number. They stay open while the job works with them. */
final class Access implements Closeable {
    private final List<String> ids;
    private final FileSource[] open;

    Access(List<String> ids) {
        this.ids = ids;
        open = new FileSource[ids.size()];
    }

    synchronized FileSource get(int i) throws IOException {
        if (open[i] == null) open[i] = Sources.hold(ids.get(i));
        return open[i];
    }

    int count() {
        return open.length;
    }

    /** Asks for the sources anew the next time, because a place that was gone can come back as another object. */
    @Override
    public synchronized void close() {
        for (int i = 0; i < open.length; i++) {
            if (open[i] != null) Sources.release(open[i]);
            open[i] = null;
        }
    }
}
