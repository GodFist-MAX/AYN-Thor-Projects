package dev.thorfiles.vault;

import android.media.MediaScannerConnection;

import dev.thorfiles.app.Deck;
import dev.thorfiles.elevated.ElevatedPart;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Stop;

import java.io.File;
import java.io.IOException;

/**
 * Android keeps a list of all files on the shared storage, with their names. A file's line goes away with the file. But the
 * line of a folder stays until Android looks at that place again, and so does everything that root takes away. So after
 * something has gone into a vault, this has Android look.
 */
final class MediaList implements Events.Listener {
    @Override
    public void forget(String source, String path) {
        try {
            FileSource s = Sources.get(source);
            File f = s.file(path);
            String shown = f == null ? ElevatedPart.shown(s, path) : f.getPath();
            // The news about a folder comes with its first file, when it is still there, and again at the end.
            if (shown == null || s.stat(path, Stop.NEVER) != null) return;
            MediaScannerConnection.scanFile(Deck.context(), new String[] {shown}, null, null);
        } catch (IOException e) {
            // Its storage was taken out, and Android looks at it when it comes back.
        }
    }
}
