package dev.thorfiles.vault;

import dev.thorfiles.fs.Space;

import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * The folder that a vault lies in, and the only way in which the vault touches storage. Names are relative to the
 * folder and use "/". What fails throws a {@link dev.thorfiles.fs.SourceException}. The tests put a storage behind
 * this that stops or forgets at any point.
 */
interface Disk {
    /** READ and CHANGE need a file that is there, NEW a name that is free. */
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

        /** Throws if nobody may use this file any more. */
        default void check() throws IOException {
        }
    }

    Handle open(String name, Mode mode) throws IOException;

    /** In one step: whatever had the new name before is gone afterwards. */
    void move(String from, String to) throws IOException;

    /** A file or an empty folder. */
    void delete(String name) throws IOException;

    void makeFolder(String name) throws IOException;

    void list(String folder, Consumer<String> names) throws IOException;

    boolean has(String name) throws IOException;

    /** How long a file is, or -1 if there is none with this name. */
    long size(String name) throws IOException;

    /** Something that is another one once the file was replaced or written. Null if the file isn't there. */
    Object mark(String name) throws IOException;

    /** Returns when the storage has the names in this folder as they are now. */
    void sync(String folder) throws IOException;

    Space space() throws IOException;
}
