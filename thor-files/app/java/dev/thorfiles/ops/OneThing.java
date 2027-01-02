package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Folders that are one thing, although they look like many files. A vault keeps its keys and its encrypted pieces in
 * one: whoever takes some of them away, renames them or mixes them with others can never open it again.
 */
public final class OneThing {
    /** A vault has one with this name and others with some letters after it. Programs that copy folders add a number. */
    private static final String KEY = "vault.key";
    private static final Pattern KEYS = Pattern.compile("(?is)vault.*\\.key");
    /** All of them have the same size. Any other file with such a name belongs to somebody else. */
    private static final int KEY_SIZE = 168;
    /** Sixteen bytes in letters of five bits each. The last letter has only three bits to say, so few names look like that by chance. */
    private static final Pattern PIECE = Pattern.compile("[a-z2-7]{25}[aeimquy4]");
    private static final int PIECE_LENGTH = 26;

    private OneThing() {
    }

    /**
     * Whether this file or folder makes the folder that it is in one thing, with everything in it and below. A key does,
     * and so does a piece in the folder where a vault has its pieces, because whoever copies a vault may bring them first.
     */
    public static boolean marks(FileItem item) {
        if (!item.folder && item.size == KEY_SIZE && KEYS.matcher(item.name).matches()) return true;
        return item.name.length() == PIECE_LENGTH && PIECE.matcher(item.name).matches()
                && FilePath.name(FilePath.parent(item.path)).equalsIgnoreCase(item.folder ? "data" : "new");
    }

    /** Whether this folder is one thing. Asks the place, so whoever lists the folder anyway uses {@link #marks}. */
    public static boolean is(FileSource source, String folder, Stop stop) throws IOException {
        FileItem key = source.stat(FilePath.join(folder, KEY), stop);
        if (key != null && marks(key)) return true;
        // Nobody knows the names of the other keys and of the pieces.
        boolean[] marked = {false};
        try {
            source.list(folder, i -> marked[0] |= marks(i), stop);
        } catch (SourceException e) {
            FileItem there = source.stat(folder, stop);
            if (there != null && there.folder) throw e;
        }
        return marked[0];
    }

    /** The folder that is one thing and that this folder belongs to, which can be this folder itself. Null if there is none. */
    public static String around(FileSource source, String folder, Stop stop) throws IOException {
        for (String f : FilePath.chain(folder)) if (is(source, f, stop)) return f;
        return null;
    }
}
