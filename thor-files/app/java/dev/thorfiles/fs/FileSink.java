package dev.thorfiles.fs;

import java.io.IOException;
import java.io.OutputStream;
import java.security.SecureRandom;

/**
 * A file that is being written. Nothing shows under its name before {@link #commit}, and closing it without a commit
 * throws the data away.
 */
public abstract class FileSink extends OutputStream {
    private static final String PART = ".thorfiles-part";
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Gives the file its name. Returns only when the file is there for good, also if the battery dies right after, and
     * throws if fewer bytes arrived than announced.
     */
    public abstract void commit() throws IOException;

    /** A new name for a file that isn't finished. It lies in the same folder as the finished one. */
    public static String partName() {
        return "." + Long.toHexString(RANDOM.nextLong()) + PART;
    }

    /** Whether the name is one of {@link #partName}. Panes and searches leave such files out. */
    public static boolean isPart(String name) {
        return name.startsWith(".") && name.endsWith(PART);
    }
}
