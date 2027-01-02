package dev.thorfiles.ops;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;

/** A job's sources by their number. They stay open while the job works with them, and a vault among them doesn't lock itself. */
final class Access implements Closeable {
    private final List<String> ids;
    private final FileSource[] open;
    private final Closeable[] busy;
    /** For how many reasons the job does nothing at the moment. */
    private int idle;

    Access(List<String> ids) {
        this.ids = ids;
        open = new FileSource[ids.size()];
        busy = new Closeable[ids.size()];
    }

    synchronized FileSource get(int i) throws IOException {
        if (open[i] == null) {
            open[i] = Sources.hold(ids.get(i));
            if (idle == 0) busy[i] = open[i].busy();
        }
        return open[i];
    }

    /** While the job is paused or waits for somebody, a vault may lock itself. */
    synchronized void idle(boolean on) {
        idle += on ? 1 : -1;
        for (int i = 0; i < open.length; i++) {
            if (idle > 0) free(i);
            else if (open[i] != null && busy[i] == null) busy[i] = open[i].busy();
        }
    }

    private void free(int i) {
        try {
            if (busy[i] != null) busy[i].close();
        } catch (IOException ignored) {
            // The source is gone, and with it what it kept open.
        }
        busy[i] = null;
    }

    int count() {
        return open.length;
    }

    /** Asks for the sources anew the next time, because a place that was gone can come back as another object. */
    @Override
    public synchronized void close() {
        for (int i = 0; i < open.length; i++) {
            free(i);
            if (open[i] != null) Sources.release(open[i]);
            open[i] = null;
        }
    }
}
