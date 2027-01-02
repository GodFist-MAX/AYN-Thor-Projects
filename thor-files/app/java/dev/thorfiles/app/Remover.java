package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;

/** Deletes the original after a move to a private place, so that nothing of it can be read any more. */
public interface Remover {
    /**
     * A file, or an empty folder. A file has to lose its name before it loses its bytes: a job that was interrupted here
     * takes what still has the name for the whole file, or for something new that isn't the original any more.
     */
    void remove(FileSource from, FileItem item, Stop stop) throws IOException;
}
