package dev.thorfiles.archive;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.channels.SeekableByteChannel;

/** The bytes of a file in any place of the app. */
final class FileBytes implements Bytes {
    private final FileSource source;
    private final String path;
    private final long size;

    FileBytes(FileSource source, String path, long size) {
        this.source = source;
        this.path = path;
        this.size = size;
    }

    @Override
    public long size() {
        return size;
    }

    @Override
    public SeekableByteChannel open(Stop stop) throws IOException {
        return source.open(path, stop);
    }
}
