package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.ui.Icon;

/** Opens files of some kinds, on a {@link Screen} of its own. */
public interface Opener {
    /** Stays the same for ever, such as "view.image". */
    String id();

    /** For "Open as…", such as "Picture". */
    String name();

    Icon icon();

    /**
     * How well it fits, from 0 (not at all) to 100. The first time by the name alone, with head null. If nobody is sure
     * then, again with the first bytes of the file, up to 4096 of them. 10 and less: only for "Open as…".
     */
    int fits(FileItem file, byte[] head);

    Screen open(Opening what);
}
