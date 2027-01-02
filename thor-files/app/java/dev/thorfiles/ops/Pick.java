package dev.thorfiles.ops;

import dev.thorfiles.fs.FileItem;

import java.util.ArrayList;
import java.util.List;

/** One thing to work on and, for a copy or a move, where it goes. Places are given by the ids of their sources. */
public final class Pick {
    final String source, path, toSource, to;
    /** "to" is the folder that it goes into, under its own name. */
    final boolean into;
    long size = -1, modified = -1;

    private Pick(String source, String path, String toSource, String to, boolean into) {
        this.source = source;
        this.path = path;
        this.toSource = toSource;
        this.to = to;
        this.into = into;
    }

    public static Pick of(String source, String path) {
        return new Pick(source, path, null, null, false);
    }

    public static List<Pick> all(String source, List<String> paths) {
        List<Pick> all = new ArrayList<>();
        for (String p : paths) all.add(of(source, p));
        return all;
    }

    /** Goes into this folder and keeps its name. */
    public Pick into(String toSource, String folder) {
        return with(new Pick(source, path, toSource, folder, true));
    }

    /** Gets exactly this path. Folders on the way there are made. */
    public Pick to(String toSource, String target) {
        return with(new Pick(source, path, toSource, target, false));
    }

    private Pick with(Pick p) {
        p.size = size;
        p.modified = modified;
        return p;
    }

    /** What it was like when somebody decided about it. If it has changed since, it is left alone. */
    public Pick like(FileItem item) {
        size = item.size;
        modified = item.modified;
        return this;
    }

    static Pick made(String toSource, String target) {
        return new Pick(null, null, toSource, target, false);
    }
}
