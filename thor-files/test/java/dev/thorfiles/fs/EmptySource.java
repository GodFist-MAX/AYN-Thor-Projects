package dev.thorfiles.fs;

import java.io.Closeable;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.Collections;
import java.util.Set;
import java.util.function.Consumer;

/** A source without any files, for tests to build on. */
public class EmptySource implements FileSource {
    private final String id;
    private final Spot inside;

    public EmptySource(String id, Spot inside) {
        this.id = id;
        this.inside = inside;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Spot inside() {
        return inside;
    }

    @Override
    public Set<Can> can() {
        return Collections.emptySet();
    }

    @Override
    public FileItem stat(String path, Stop stop) throws IOException {
        return null;
    }

    @Override
    public void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException {
    }

    @Override
    public SeekableByteChannel open(String path, Stop stop) throws IOException {
        throw new SourceException(SourceException.Kind.NOT_FOUND, "Nothing is in here.");
    }

    @Override
    public FileSink write(String path, long size, boolean replace, Stop stop) throws IOException {
        throw new SourceException(SourceException.Kind.DENIED, "Nothing can be written here.");
    }

    @Override
    public void makeFolder(String path, Stop stop) throws IOException {
    }

    @Override
    public void move(String from, String to, Stop stop) throws IOException {
    }

    @Override
    public boolean copyInside(String from, String to, Stop stop) throws IOException {
        return false;
    }

    @Override
    public void delete(String path, Stop stop) throws IOException {
    }

    @Override
    public void setTime(String path, long modified, Stop stop) throws IOException {
    }

    @Override
    public Space space(String path, Stop stop) throws IOException {
        return null;
    }

    @Override
    public Closeable watch(String folder, Runnable changed) throws IOException {
        return null;
    }
}
