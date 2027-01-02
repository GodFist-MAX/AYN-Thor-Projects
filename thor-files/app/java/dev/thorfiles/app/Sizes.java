package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;

import java.io.Closeable;
import java.util.Collection;
import java.util.function.Consumer;

/** The sizes of folders, counted in the background while a pane shows them. */
public interface Sizes {
    final class Size {
        public final long bytes, files;
        /** More may come. */
        public final boolean counting;

        public Size(long bytes, long files, boolean counting) {
            this.bytes = bytes;
            this.files = files;
            this.counting = counting;
        }
    }

    /**
     * Counts what is in the folders of this folder until it is closed. Tells, on any thread and a few times a second, of
     * which paths the size has changed.
     */
    Closeable show(FileSource source, String folder, Consumer<Collection<String>> changed);

    /** What is known of a folder, or null. Answers at once. */
    Size get(FileSource source, String folder);
}
