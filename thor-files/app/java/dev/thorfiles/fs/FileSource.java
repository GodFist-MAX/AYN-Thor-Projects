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
    /**
     * The same after a restart, such as "device" or "smb-3f2a". The letters and digits at the start say who makes it
     * again, see {@link Sources}. A source that shows the inside of a file has the file in its id, as {@link Spot#save}
     * writes it: "archive:6:device/a.zip". So {@link Spot#moved} finds it again when the file goes elsewhere.
     */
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
    void makeFolder(String path, Stop stop) throws IOException;

    /**
     * Moves or renames inside this source and never replaces: EXISTS. Between two volumes of one source it throws
     * UNSUPPORTED and changes nothing, and the caller copies, checks and deletes. Changing only the case of a name works.
     * A link is moved itself, not what it leads to.
     */
    void move(String from, String to, Stop stop) throws IOException;

    /** Copies without sending the bytes through the app; false if it can't, and then nothing has changed. */
    boolean copyInside(String from, String to, Stop stop) throws IOException;

    /** A file, a link itself, or an empty folder. A folder with something in it throws EXISTS and stays as it was. */
    void delete(String path, Stop stop) throws IOException;

    /**
     * With {@link Can#TRASH}: puts a file or a whole folder into the source's own trash. Returns a short text with which
     * {@link #restore} brings it back, or null if only the source's own app or page can do that.
     */
    default String trash(String path, Stop stop) throws IOException {
        throw new SourceException(SourceException.Kind.UNSUPPORTED, name() + " has no trash of its own.");
    }

    /** Takes back a {@link #trash}. Never replaces: EXISTS. */
    default void restore(String note, Stop stop) throws IOException {
        throw new SourceException(SourceException.Kind.UNSUPPORTED, name() + " has no trash of its own.");
    }

    void setTime(String path, long modified, Stop stop) throws IOException;

    /** Null if not known. */
    Space space(String path, Stop stop) throws IOException;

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

    /**
     * The folder on the device in which this source keeps its files, such as the one with the encrypted files of a vault.
     * Null if there is none. {@link Sources#keptIn} finds the sources that a folder is about.
     */
    default File keptIn() {
        return null;
    }

    /**
     * Locks the source, and nobody can unlock it until what this returns is closed. It is for work on the folder
     * {@link #keptIn} itself: changes that are made in an open vault while its folder is on the way would be lost. Waits as
     * long as anybody holds {@link #busy}, so never call it while holding that. If {@link Stop} ends the waiting, nothing
     * has changed. A source that is locked already stays so. One without a lock does nothing.
     */
    default Closeable lock(Stop stop) throws IOException {
        return () -> { };
    }

    /**
     * Keeps the source from closing or locking itself while long work uses it, such as a vault when the screen goes dark.
     * Whoever works with many files calls it once at the start, and closes what it returns at the end. The user can still
     * lock it: then the calls throw LOCKED.
     */
    default Closeable busy() {
        return () -> { };
    }

    @Override
    default void close() throws IOException {
    }
}
