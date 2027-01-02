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

    /** The time that the finished file gets. Called before the first byte. A source that can't do it here leaves it out. */
    public void setTime(long modified) throws IOException {
    }

    /**
     * Whether {@link #commit} has compared what arrived with what was sent, for example through a server's checksum.
     * Nobody has to read the file back to check it then.
     */
    public boolean checked() {
        return false;
    }

    /** The path of the unfinished file, so that it can be deleted once its place is back. Null if nobody can see it. */
    public String part() {
        return null;
    }

    /** A new name for a file that isn't finished. It lies in the same folder as the finished one. */
    public static String partName() {
        return "." + Long.toHexString(RANDOM.nextLong()) + PART;
    }

    /** Whether the name is one of {@link #partName}. Panes and searches leave such files out. */
    public static boolean isPart(String name) {
        return name.startsWith(".") && name.endsWith(PART);
    }
}
