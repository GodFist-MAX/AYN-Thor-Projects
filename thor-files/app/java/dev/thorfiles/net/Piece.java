package dev.thorfiles.net;

import dev.thorfiles.fs.Stop;
import java.io.IOException;

/** A part of a file that is on its way from or to a server. */
abstract class Piece {
    /** What arrived, after {@link #get}. */
    byte[] bytes;
    int from;
    int length;

    /** Whether {@link #get} wouldn't wait. */
    abstract boolean there();

    /** Waits for the answer. Throws what the server or the network had against it. */
    abstract void get(Stop stop) throws IOException;

    /** Nobody wants it any more. */
    void drop() {
    }
}
