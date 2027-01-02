package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icon;

/** Says how a source's own folders look, for example the accounts at the top of the cloud. Null for the usual look. */
public interface Dress {
    default Icon icon(FileItem item) {
        return null;
    }

    /** The second line, such as "42 GB of 100 GB free". */
    default String note(FileItem item) {
        return null;
    }
}
