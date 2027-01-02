package dev.thorfiles.vault;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * The folder that a vault lies in, and the only way in which the vault touches storage. Names are relative to the
 * folder and use "/". The tests put a storage behind it that stops or forgets at any point.
 */
interface Disk {
    /** READ and CHANGE need an existing file, NEW one that doesn't exist yet. */
    enum Mode { READ, CHANGE, NEW }

    /** An open file. Every access names its position, so several threads can read at once. */
    interface Handle extends Closeable {
        /** Fills the buffer up to the end of the file, and returns how much came, or -1 at the end. */
        int read(ByteBuffer to, long at) throws IOException;

        /** Writes all of the buffer. */
        void write(ByteBuffer from, long at) throws IOException;

        long size() throws IOException;

        /** Returns when the storage has everything that was written to this file. */
        void sync() throws IOException;
    }

    final class Entry {
        final boolean folder;
        final long size;

        Entry(boolean folder, long size) {
            this.folder = folder;
            this.size = size;
        }
    }

    Handle open(String name, Mode mode) throws IOException;

    /** In one step: afterwards the file is there or here, and what was called so before is gone. */
    void move(String from, String to) throws IOException;

    /** A file or an empty folder. */
    void delete(String name) throws IOException;

    void makeFolder(String name) throws IOException;

    void list(String folder, Consumer<String> names) throws IOException;

    /** Null if nothing has this name. */
    Entry look(String name) throws IOException;

    /** Returns when the storage has the names in this folder as they are now. */
    void syncFolder(String name) throws IOException;

    /** Free and total bytes. */
    long[] space() throws IOException;
}
