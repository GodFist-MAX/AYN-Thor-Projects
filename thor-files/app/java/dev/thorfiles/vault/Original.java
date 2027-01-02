package dev.thorfiles.vault;

import android.os.Environment;

import dev.thorfiles.app.Remover;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;

/** Deletes the original of a file that is in a vault now. */
final class Original implements Remover {
    @Override
    public void remove(FileSource from, FileItem item, Stop stop) throws IOException {
        File f = item.folder || item.link ? null : from.file(item.path);
        // Android encrypts the internal storage itself, so nobody can look there for what was deleted. A card has nothing like that.
        if (f != null && isOnCard(f)) Wiped.delete(f, stop);
        else from.delete(item.path, stop);
    }

    private static boolean isOnCard(File f) {
        try {
            return Environment.isExternalStorageRemovable(f);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
