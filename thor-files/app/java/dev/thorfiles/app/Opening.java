package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;

import java.util.Collections;
import java.util.List;

/** A file that is to be opened, and what an {@link Opener} may want to know about it. */
public final class Opening {
    /** The core holds its source for as long as the screen is open. */
    public final Spot file;
    public final FileItem item;
    /** The files of its folder in the order of the pane, with itself among them: for next and previous. */
    public final List<FileItem> around;
    /** The user wants to change it, or another app asked for that. */
    public final boolean edit;
    /** What {@link Screen#save} gave before Android ended the app, or null the first time. */
    public final String state;

    public Opening(Spot file, FileItem item, List<FileItem> around, boolean edit, String state) {
        this.file = file;
        this.item = item;
        this.around = Collections.unmodifiableList(around);
        this.edit = edit;
        this.state = state;
    }
}
