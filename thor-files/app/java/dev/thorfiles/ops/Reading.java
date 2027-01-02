package dev.thorfiles.ops;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/**
 * A file that is only read. What came out of it is right even if closing it fails afterwards, as it does now and then in
 * Android's shared storage.
 */
final class Reading implements Closeable {
    private final SeekableByteChannel in;

    Reading(FileSource s, String path, Stop stop) throws IOException {
        in = s.open(path, stop);
    }

    /** As in a channel: the number of bytes, or -1 at the end. */
    int read(ByteBuffer to) throws IOException {
        return in.read(to);
    }

    @Override
    public void close() {
        try {
            in.close();
        } catch (IOException e) {
            // Nobody misses anything.
        }
    }
}
