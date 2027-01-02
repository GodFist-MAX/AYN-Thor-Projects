package dev.thorfiles.app;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.Spot;

import java.util.List;

/** One of the two panes, as the parts see it. Only for the main thread. */
public interface Pane {
    /** The first pane is on the top display, or on the left. */
    boolean isFirst();

    /** The folder that it shows, or null while it shows the places. */
    Spot spot();

    /** What it shows of the folder, in the order on the screen. */
    List<FileItem> items();

    /** The marked ones, in the same order. */
    List<FileItem> marked();

    /** What has the focus, or null. */
    FileItem current();

    /** Opens a folder in the tab that is in front. */
    void go(Spot folder);

    /** The same, with the focus on the item at this path as soon as it is there. */
    void go(Spot folder, String item);

    void newTab(Spot folder);

    void unmark();

    /** Reads the folder again. */
    void refresh();
}
