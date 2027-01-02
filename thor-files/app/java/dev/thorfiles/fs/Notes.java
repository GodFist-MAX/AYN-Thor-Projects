package dev.thorfiles.fs;

import java.io.Closeable;

/** A {@link FileSource} can be this as well, if it has something to say in the pane that shows it. */
public interface Notes {
    /** The line above this folder's files, or null for none. Answers at once, because the main thread asks. */
    Note note(String folder);

    /** Calls back, on any thread, when a line has changed. */
    Closeable onNote(Runnable changed);
}
