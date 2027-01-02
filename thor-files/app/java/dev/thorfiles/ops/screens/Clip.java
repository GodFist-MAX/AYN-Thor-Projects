package dev.thorfiles.ops.screens;

import dev.thorfiles.fs.FilePath;
import dev.thorfiles.fs.FileSource;

import java.util.ArrayList;
import java.util.List;

/** The files that were cut or copied and wait to be put somewhere. They stay within the app. On the main thread. */
final class Clip {
    private static FileSource source;
    private static List<String> paths = new ArrayList<>();
    private static boolean cut;

    private Clip() {
    }

    static void set(FileSource from, List<String> which, boolean move) {
        source = from;
        paths = new ArrayList<>(which);
        cut = move;
    }

    static void clear() {
        source = null;
        paths = new ArrayList<>();
    }

    static boolean isEmpty() {
        return paths.isEmpty();
    }

    static FileSource source() {
        return source;
    }

    static List<String> paths() {
        return new ArrayList<>(paths);
    }

    static boolean isCut() {
        return cut;
    }

    static void locked(String id) {
        if (source != null && Hub.isIn(source.id(), id)) clear();
    }

    static void forget(String id, String path) {
        if (source == null || !source.id().equals(id)) return;
        paths.removeIf(p -> FilePath.isIn(p, path));
        if (paths.isEmpty()) clear();
    }
}
