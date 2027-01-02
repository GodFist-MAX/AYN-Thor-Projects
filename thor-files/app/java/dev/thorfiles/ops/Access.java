package dev.thorfiles.ops;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;

import java.io.Closeable;
import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** A job's sources by their number. They stay open while the job works with them, and a vault among them doesn't lock itself. */
final class Access implements Closeable {
    /** A place that is broken but stays is watched only this often, in nanoseconds. */
    private static final long WATCH_EVERY = 60_000_000_000L;

    private final List<String> ids;
    private final Options options;
    private final FileSource[] open;
    private final Closeable[] busy;
    /** For how many reasons the job does nothing at the moment. */
    private int idle;
    /** Places that are away and that the job does without for now, such as that of the originals while it takes copies back. */
    private final Set<Integer> spare = ConcurrentHashMap.newKeySet();
    private final Object watching = new Object();
    /** Since when the places were watched in vain, or 0. */
    private long stayed;
    private Damage damage = i -> { };

    Access(List<String> ids, Options options) {
        this.ids = ids;
        this.options = options;
        open = new FileSource[ids.size()];
        busy = new Closeable[ids.size()];
    }

    /** Hears of a place on this device that says that it is damaged, and doesn't go away. */
    interface Damage {
        void at(int source) throws IOException;
    }

    void onDamage(Damage d) {
        damage = d;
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

    /**
     * What an error means once it is clear whether its place stays. While somebody pulls out a card, it fails in odd ways
     * before Android knows that it is gone. That says nothing about the file, so then the place is what is missing. A server
     * says by itself that it is gone. "from" is where the error comes from, or null if that can be any of them.
     */
    IOException judge(Exception x, FileSource from, Halt halt) throws IOException {
        IOException y = x instanceof IOException ? (IOException) x : new IOException(x.toString(), x);
        if (from != null && from.can().contains(Can.FAR)) return y;
        if (Problem.odd(y) && near() && leaves(halt)) return gone(y);
        // A damaged archive says nothing about the card that it lies on.
        int i = from == null || from.keptIn() != null || Problem.why(y) != Problem.Why.DAMAGED ? -1 : number(from);
        if (i >= 0) damage.at(i);
        return y;
    }

    /** By its name, because a place that was away can come back as another object. */
    int number(FileSource s) {
        return ids.indexOf(s.id());
    }

    static IOException gone(IOException x) {
        return new SourceException(SourceException.Kind.OFFLINE, x.getMessage(), x);
    }

    /** Whether one of them may be a card that somebody can pull out. */
    private boolean near() {
        for (int i = 0; i < count(); i++) {
            try {
                if (!spare.contains(i) && !get(i).can().contains(Can.FAR)) return true;
            } catch (IOException e) {
                return true;
            }
        }
        return false;
    }

    /** Whether the job waits for this place when it is away. */
    void needs(int i, boolean on) {
        if (on) spare.remove(i);
        else spare.add(i);
    }

    private boolean leaves(Halt halt) throws IOException {
        synchronized (watching) {
            if (stayed != 0 && System.nanoTime() - stayed < WATCH_EVERY) return !there(halt, false);
            long end = System.nanoTime() + options.watch * 1_000_000;
            while (there(halt, false)) {
                if (System.nanoTime() > end) {
                    stayed = System.nanoTime();
                    return false;
                }
                halt.sleep(Math.max(1, options.firstWait / 4));
            }
            return true;
        }
    }

    /** Whether all of them can be reached. A server says so by itself, so only waiting for one has to ask it. */
    boolean there(Halt halt, boolean far) throws IOException {
        try {
            for (int i = 0; i < count(); i++) {
                if (spare.contains(i)) continue;
                FileSource s = get(i);
                if (far || !s.can().contains(Can.FAR)) Reach.stat(s, "/", halt);
            }
            return true;
        } catch (IOException x) {
            halt.rest();
            return Problem.why(x) != Problem.Why.OFFLINE;
        }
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
