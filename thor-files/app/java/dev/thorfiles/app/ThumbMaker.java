package dev.thorfiles.app;

import android.graphics.Bitmap;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;

/** Makes small pictures of files. The core keeps them, in memory only if the source is private. */
public interface ThumbMaker {
    boolean fits(FileItem file);

    /** About this large, in pixels, on a background thread. Null if the file has no picture. */
    Bitmap make(FileSource source, FileItem file, int size, Stop stop) throws IOException;
}
