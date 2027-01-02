package dev.thorfiles.vault;

import dev.thorfiles.app.Remover;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;
import java.util.function.Predicate;

/** Deletes the original of a file that is in a vault now. */
final class Original implements Remover {
    private final Predicate<File> onCard;

    Original(Predicate<File> onCard) {
        this.onCard = onCard;
    }

    @Override
    public void remove(FileSource from, FileItem item, Stop stop) throws IOException {
        // Whoever moves the folder of an open vault into that vault would lose all of it here.
        for (FileSource s : Sources.open()) {
            if (s instanceof VaultSource && ((VaultSource) s).needs(from, item.path, stop)) {
                throw new SourceException(SourceException.Kind.DENIED, "“" + item.name + "” belongs to the vault “" + s.name() + "”, which is open. So it stays where it is.");
            }
        }
        File f = item.folder || item.link ? null : from.file(item.path);
        // Android encrypts the internal storage itself, so nobody can look there for what was deleted. A card has nothing like that.
        if (f != null && onCard.test(f)) Wiped.delete(f, stop);
        else from.delete(item.path, stop);
    }
}
