package dev.thorfiles.fs;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.SeekableByteChannel;
import java.util.Set;
import java.util.function.Consumer;

/**
 * One place that holds files: this device, an open archive, the vault, a server, a cloud account.
 *
 * <p>Paths use "/" and start at the source's own root, so "/" is the top folder and "/Download/a.txt" a file.
 * {@link FilePath} works with them. Calls block, and any thread except the main one may make them, several at once.
 * A channel or a sink belongs to one thread. What fails throws a {@link SourceException} whose message is one short
 * sentence for the user, without passwords. A call that {@link Stop} ended throws a {@link StoppedException}.
 */
public interface FileSource extends Closeable {
    /** The same after a restart, such as "device" or "smb-3f2a". The letters and digits at the start say who makes it again, see {@link Sources}. */
    String id();

    /** What the path bar calls the top folder, such as "Internal storage" or "photos.zip". */
    default String name() {
        return id();
    }

    Set<Can> can();

    /** The item at the path, or null if nothing is there. A source that can't be reached throws OFFLINE, never null. */
    FileItem stat(String path, Stop stop) throws IOException;

    /**
     * Hands over what is in the folder as it arrives, in the source's own order. An item that comes twice with the same
     * path replaces the earlier one. Unfinished files ({@link FileSink#isPart}) come along; the panes leave them out.
     */
    void list(String folder, Consumer<FileItem> out, Stop stop) throws IOException;

    /** Reads from any position. For a link, the bytes of the file that it leads to. */
    SeekableByteChannel open(String path, Stop stop) throws IOException;

    /** Size -1: not known. With replace off, a file that is there already throws EXISTS, at the latest in commit(). */
    FileSink write(String path, long size, boolean replace, Stop stop) throws IOException;

    /** Throws EXISTS if something is there already. The folder above has to be there. */
    void makeFolder(String path) throws IOException;

    /**
     * Moves or renames inside this source and never replaces: EXISTS. Between two volumes of one source it throws
     * UNSUPPORTED and changes nothing, and the caller copies, checks and deletes. Changing only the case of a name works.
     * A link is moved itself, not what it leads to.
     */
    void move(String from, String to) throws IOException;

    /** Copies without sending the bytes through the app; false if it can't, and then nothing has changed. */
    boolean copyInside(String from, String to, Stop stop) throws IOException;

    /** A file, a link itself, or an empty folder. A folder with something in it throws EXISTS and stays as it was. */
    void delete(String path) throws IOException;

    void setTime(String path, long modified) throws IOException;

    /** Null if not known. */
    Space space(String path) throws IOException;

    /** Calls back, on any thread, after something in the folder itself changed. Null if the source can't tell. */
    Closeable watch(String folder, Runnable changed) throws IOException;

    /** The top folder of the volume that holds this path. {@link #move} works everywhere inside one volume. */
    default String volume(String path) {
        return "/";
    }

    /** The path that a link leads to inside this source, or null if it leads nowhere or out of the source. */
    default String follow(String link, Stop stop) throws IOException {
        return null;
    }

    /** The real file behind the path, for Android calls that only take one. Null if there is none. */
    default File file(String path) {
        return null;
    }

    /** For a source that shows the inside of a file, such as an archive: that file. Null for a source of its own. */
    default Spot inside() {
        return null;
    }

    @Override
    default void close() throws IOException {
    }
}
