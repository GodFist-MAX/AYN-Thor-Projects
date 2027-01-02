package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;

import java.util.ArrayList;
import java.util.List;

/** One thing to work on and, for a copy or a move, where it goes. Places are given by the ids of their sources. */
public final class Way {
    final String source, path, toSource, to;
    /** "to" is the folder that it goes into, under its own name. */
    final boolean into;
    long size = -1, modified = -1;
    /** It comes back from the trash of its own place, which calls it this, and has no path there. */
    String note;

    private Way(String source, String path, String toSource, String to, boolean into) {
        this.source = source;
        this.path = path;
        this.toSource = toSource;
        this.to = to;
        this.into = into;
    }

    public static Way of(String source, String path) {
        return new Way(source, path, null, null, false);
    }

    public static List<Way> all(String source, List<String> paths) {
        List<Way> all = new ArrayList<>();
        for (String p : paths) all.add(of(source, p));
        return all;
    }

    /** Goes into this folder and keeps its name. */
    public Way into(String toSource, String folder) {
        return with(new Way(source, path, toSource, folder, true));
    }

    /** Gets exactly this path. Folders on the way there are made. */
    public Way to(String toSource, String target) {
        return with(new Way(source, path, toSource, target, false));
    }

    private Way with(Way p) {
        p.size = size;
        p.modified = modified;
        return p;
    }

    /** What it was like when somebody decided about it. If it has changed since, it is left alone. */
    public Way like(FileItem item) {
        size = item.size;
        modified = item.modified;
        return this;
    }

    static Way made(String toSource, String target) {
        return new Way(null, null, toSource, target, false);
    }

    static Way back(String source, String note, String was) {
        Way w = made(source, was);
        w.note = note;
        return w;
    }
}
