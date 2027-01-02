package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.SourceException.Kind;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Folders whose files only work together. If a rule took single files out of one, nobody could open it any more, and nobody
 * would know where each of them belongs.
 */
final class Vaults {
    static final String CLOSED = "A vault. Its files only work together.";
    /** This app's own vaults have the first two. The others are from Cryptomator, gocryptfs, CryFS and EncFS. */
    private static final List<String> KEYS = Arrays.asList("vault.key", "vault-copy.key", "vault.cryptomator", "masterkey.cryptomator", "gocryptfs.conf", "gocryptfs.diriv", "cryfs.config", ".encfs6.xml");
    /** The folders right in a vault that hold what is encrypted. */
    private static final List<String> PIECES = Arrays.asList("data", "new", "d");

    private Vaults() {
    }

    /** Whether the folder that this lies in is a vault. Null: nothing is there. */
    static boolean isKey(FileItem i) {
        return i != null && !i.folder && KEYS.contains(i.name.toLowerCase(Locale.ROOT));
    }

    static boolean isVault(FileSource s, String folder, Stop stop) throws IOException {
        try {
            for (String key : KEYS) if (isKey(s.stat(FilePath.join(folder, key), stop))) return true;
        } catch (SourceException e) {
            if (e.kind != Kind.NOT_FOUND && e.kind != Kind.DENIED) throw e;
        }
        return false;
    }

    /** Whether the folder is one of those that hold the pieces of a vault. It costs nothing if its path doesn't look like that. */
    static boolean isInside(FileSource s, String folder, Stop stop) throws IOException {
        for (String f = folder; !f.equals("/"); f = FilePath.parent(f)) {
            if (PIECES.contains(FilePath.name(f).toLowerCase(Locale.ROOT)) && isVault(s, FilePath.parent(f), stop)) return true;
        }
        return false;
    }

    static boolean holds(FileSource s, String folder, Stop stop) throws IOException {
        return isVault(s, folder, stop) || isInside(s, folder, stop);
    }

    static String refuses(String spot) {
        return "“" + Words.folder(spot) + "” is a vault, and its files only work together. So a rule can't put anything in there.";
    }
}
