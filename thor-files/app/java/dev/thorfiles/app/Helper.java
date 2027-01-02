package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;

/** Gets at folders that Android keeps closed for apps, such as Android/data. */
public interface Helper {
    /** A source whose paths are the real ones, from "/", and that can read this one. Null if there is none now. */
    FileSource forPath(String realPath);

    /** What the pane says if there is none: why, and a button that leads to the settings. */
    Note advice(String realPath);
}
