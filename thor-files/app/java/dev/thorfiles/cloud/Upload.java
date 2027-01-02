package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * A file on its way to a service, in pieces that stay in memory until they have arrived. After a lost connection it asks
 * the service how much it has and goes on from there. Nothing shows in the folder before {@link #last} returns, and
 * closing it earlier gives it up.
 */
abstract class Upload implements Closeable {
    /** So many milliseconds it keeps trying while nothing gets through. */
    private static final long PATIENT = 90_000;

    /** All pieces except the last one have this many bytes. */
    final int piece;
    final String name;
    /** When the file was changed, or -1. Some services only take that with the first piece. */
    long modified = -1;
    /** What the service said when the file was complete. */
    Json done;
    private long sent;

    Upload(int piece, String name) {
        this.piece = piece;
        this.name = name;
    }

    abstract void next(byte[] b, Stop stop) throws IOException;

    /**
     * The last piece has between 0 and {@link #piece} bytes, and 0 only for an empty file. Sum: the whole file's own
     * checksum, of the kind that the service uses.
     */
    abstract Node last(byte[] b, int length, Sum sum, Stop stop) throws IOException;

    /**
     * Sends bytes that start at a position in the file, once. Whole: the size of the file if this is its end, or -1.
     * Gives back how many bytes of the file the service has now.
     */
    long send(byte[] b, int off, int len, long at, long whole, Stop stop) throws IOException {
        throw new UnsupportedOperationException();
    }

    /** How many bytes of the file the service has, asked after a try that ended without an answer. */
    long ask(long at, long whole, Stop stop) throws IOException {
        throw new UnsupportedOperationException();
    }

    final long sent() {
        return sent;
    }

    /** The name that the file has in its folder until it is complete, or null if it doesn't show there. */
    String part() {
        return null;
    }

    /** Sends a piece until the service has all of it. */
    final void push(byte[] b, int length, long whole, Stop stop) throws IOException {
        long start = sent, end = start + length, stuck = System.nanoTime();
        boolean ask = false;
        for (int n = 0; ; n++) {
            long wait = Api.pause << Math.min(n, 5);
            SourceException why = null;
            try {
                long got = ask ? ask(sent, whole, stop) : send(b, (int) (sent - start), (int) (end - sent), sent, whole, stop);
                if (got < start || got > end) throw new SourceException(Kind.DAMAGED, "The upload of “" + name + "” got mixed up. Try it again.");
                boolean more = got > sent, asked = ask;
                sent = got;
                if (sent == end && (whole < 0 || done != null)) return;
                if (more) {
                    stuck = System.nanoTime();
                    n = 0;
                }
                // What the service doesn't have after a question goes out once more, even if that is only the end of the file.
                ask = !asked && (sent == end || !more);
                if (more || asked) continue;
            } catch (SourceException e) {
                if (e.kind != Kind.OFFLINE) throw e;
                if (e instanceof ApiException) wait = Math.max(wait, ((ApiException) e).wait);
                why = e;
                ask = true;
            }
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stuck) + wait > PATIENT) {
                throw why != null ? why : new SourceException(Kind.OFFLINE, "The upload of “" + name + "” doesn't get on. Try it again later.");
            }
            Api.sleep(wait, stop);
        }
    }

    @Override
    public void close() {
    }
}
