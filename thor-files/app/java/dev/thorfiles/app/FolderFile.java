package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;

import java.io.IOException;

/** A file that can be looked into like a folder, such as an archive, or a folder that is more than it looks like, such as a vault. */
public interface FolderFile {
    /** The name of the menu's entry, such as "Look inside". */
    String name();

    Icon icon();

    /** By the name alone, on the main thread. */
    boolean fits(FileSource source, FileItem item);

    /** Whether opening the file does this. Otherwise only the menu does. */
    boolean opensSo(FileItem item);

    /** The id of the source that shows what is inside. {@link dev.thorfiles.fs.Sources} then makes it. In the background. */
    String source(Spot file) throws IOException;
}
