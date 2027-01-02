package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.fs.Stop;
import dev.thorfiles.fs.StoppedException;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;

/** What stands in the way of a call: the source that needs the user first, and what it says about that. */
final class Obstacle {
    final FileSource source;
    final SourceException why;

    private Obstacle(FileSource source, SourceException why) {
        this.source = source;
        this.why = why;
    }

    static boolean is(Throwable why) {
        SourceException.Kind kind = SourceException.kind(why);
        return kind == SourceException.Kind.LOCKED || kind == SourceException.Kind.SIGN_IN;
    }

    /**
     * An archive can't be read while the vault or the server that it lies in is closed, and then it throws what that one
     * says. So whoever lies furthest out is asked about first. In the background.
     */
    static Obstacle find(FileSource source, SourceException why, Stop stop) throws StoppedException {
        Deque<Spot> files = new ArrayDeque<>();
        for (Spot s = source.inside(); s != null; s = s.source.inside()) files.push(s);
        for (Spot f : files) {
            try {
                Spot held = f.hold();
                try {
                    held.source.open(held.path, stop).close();
                } finally {
                    held.release();
                }
            } catch (StoppedException e) {
                throw e;
            } catch (IOException e) {
                if (is(e)) return new Obstacle(f.source, (SourceException) e);
                // Nothing can be asked about that. The next try says what it is.
                break;
            }
        }
        return new Obstacle(source, why);
    }
}
