package dev.thorfiles.app;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Spot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What an {@link Action} is about: a folder, and what is chosen in it. */
public final class Pick {
    /** The pane, or null if a screen of a part shows the file. */
    public final Pane pane;
    public final FileSource source;
    public final String folder;
    /** What is marked, or else what has the focus. Empty for the folder itself. */
    public final List<FileItem> items;
    /** The folder in the other pane, where a copy would go. Null if that pane shows none. */
    public final Spot other;

    public Pick(Pane pane, FileSource source, String folder, List<FileItem> items, Spot other) {
        this.pane = pane;
        this.source = source;
        this.folder = folder;
        this.items = Collections.unmodifiableList(new ArrayList<>(items));
        this.other = other;
    }

    /** The only item, or null if there are none or several. */
    public FileItem one() {
        return items.size() == 1 ? items.get(0) : null;
    }

    public Spot spot() {
        return new Spot(source, folder);
    }

    public Spot spot(FileItem item) {
        return new Spot(source, item.path);
    }

    public List<String> paths() {
        List<String> p = new ArrayList<>();
        for (FileItem i : items) p.add(i.path);
        return p;
    }

    public boolean can(Can what) {
        return source.can().contains(what);
    }
}
