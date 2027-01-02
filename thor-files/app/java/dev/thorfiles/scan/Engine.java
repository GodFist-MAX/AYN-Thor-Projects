package dev.thorfiles.scan;

import java.io.Closeable;

/** Something that reads a lot for a screen. It has to hear when nobody looks at it, and when a place is being taken out. */
public interface Engine extends Closeable {
    /** Whether to read nothing until somebody says so, because the app is in the background. */
    void rest(boolean on);

    /** Ends everything that works with this source, because it is being taken out. */
    void leave(String source);

    @Override
    void close();
}
