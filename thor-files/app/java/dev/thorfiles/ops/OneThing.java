package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;
import java.io.IOException;
import java.util.List;

/**
 * Folders that are one thing, although they look like many files. A vault keeps its keys and its encrypted pieces in
 * one: whoever takes some of them away, renames them or mixes them with others can never open it again.
 */
public final class OneThing {
    private static final List<String> KEYS = List.of("vault.key", "vault-copy.key");

    private OneThing() {
    }

    /** Whether this file makes the folder that it is in one thing, with everything in it and below. */
    public static boolean marks(FileItem item) {
        return !item.folder && KEYS.stream().anyMatch(item.name::equalsIgnoreCase);
    }

    /** Whether this folder is one thing. Asks the place, so whoever lists the folder anyway uses {@link #marks}. */
    public static boolean is(FileSource source, String folder, Stop stop) throws IOException {
        for (String key : KEYS) {
            FileItem item = source.stat(FilePath.join(folder, key), stop);
            if (item != null && !item.folder) return true;
        }
        return false;
    }

    /** The folder that is one thing and that this folder belongs to, which can be this folder itself. Null if there is none. */
    public static String around(FileSource source, String folder, Stop stop) throws IOException {
        for (String f : FilePath.chain(folder)) if (is(source, f, stop)) return f;
        return null;
    }
}
