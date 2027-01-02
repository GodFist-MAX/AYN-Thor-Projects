package dev.thorfiles.archive;

import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;

/** Unpacks one compressed stream from front to back. */
abstract class Decoder implements Closeable {
    /** The next bytes, at least one and at most len, or -1 at the end of the stream. */
    abstract int read(byte[] b, int off, int len) throws IOException;

    /** How many bytes came out before the next one, counted from the start of the stream. */
    abstract long at();

    /** How many packed bytes it has taken, or 0 if it doesn't know. */
    long taken() {
        return 0;
    }

    /** All that it takes to go on from here another time, or null if this decoder can't. */
    Mark mark() throws IOException {
        return null;
    }

    /** About how many bytes a mark would take right now. */
    long weight() {
        return 0;
    }

    /** What checksums have vouched for since this decoder started, or null if it knows none. */
    Sure sure() {
        return null;
    }

    /** A stretch of unpacked bytes whose checksums were right. */
    static final class Sure {
        /** -1 until something starts that has a checksum. */
        long from = -1, to = -1;

        void starts(long at) {
            if (from < 0) from = to = at;
        }

        void ends(long at) {
            if (from >= 0) to = at;
        }
    }

    @Override
    public void close() throws IOException {
    }

    /** A place in a compressed stream where unpacking can start, with what the decoder has to remember for it. */
    abstract static class Mark {
        /** The place, counted in unpacked bytes. */
        final long at;

        Mark(long at) {
            this.at = at;
        }

        /** About how many bytes of memory it takes. */
        abstract int cost();
    }

    /** One compressed stream, which can be unpacked as often as needed. */
    interface Codec {
        /** A decoder at the start. */
        Decoder start(Stop stop) throws IOException;

        /** A decoder at a mark that one of this codec's decoders has made, or that entry gave. */
        Decoder resume(Mark mark, Stop stop) throws IOException;

        /** The last place at or before the given one where this format can start without a mark. Null is the start. */
        default Mark entry(long at, Stop stop) throws IOException {
            return null;
        }

        /** The size of all unpacked bytes, or -1 if the format doesn't say. */
        default long size(Stop stop) throws IOException {
            return -1;
        }

        /** Whether the end of the packed bytes is known to be there. If they seem to be too few, they are damaged then. */
        default boolean ends() {
            return false;
        }

        /** How many unpacked bytes should lie between two marks at least, because of what one costs. */
        default long gap() {
            return 1 << 20;
        }
    }
}
