package dev.thorfiles.nav;

import dev.thorfiles.app.Helper;
import dev.thorfiles.app.Registry;
import dev.thorfiles.app.Volumes;
import dev.thorfiles.fs.DeviceSource;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Note;
import dev.thorfiles.fs.Spot;

import java.io.File;

/**
 * Folders of the shared storage that Android keeps closed, also for an app that may see all files. A {@link Helper}
 * reaches them under their real paths. A tab goes on there, and on the way up it comes back to the storage they lie in.
 */
final class Closed {
    private static final String[] FOLDERS = {"/Android/data", "/Android/obb"};

    private Closed() {
    }

    static boolean is(Spot s) {
        // Drives are read without the layer of Android that keeps these folders closed.
        if (s == null || !(s.source instanceof DeviceSource) || !s.source.file("/").getPath().startsWith("/storage/")) return false;
        for (String f : FOLDERS) if ((s.path + "/").regionMatches(true, 0, f + "/", 0, f.length() + 1)) return true;
        return false;
    }

    /** Where this folder can be read. */
    static Spot reach(Spot s) {
        if (!is(s)) return s;
        String real = s.source.file(s.path).getPath();
        FileSource way = Registry.get().forPath(real);
        return way == null ? s : new Spot(way, real);
    }

    /** What to do about it, or null if nobody knows. */
    static Note advice(Spot s) {
        for (Helper h : Registry.get().helpers()) {
            Note n = is(s) ? h.advice(s.source.file(s.path).getPath()) : null;
            if (n != null) return n;
        }
        return null;
    }

    /** The folder above, or null. */
    static Spot up(Spot s) {
        Spot up = s.up();
        if (up == null || s.source instanceof DeviceSource) return up;
        FileSource way = Registry.get().forPath(s.path);
        if (way == null || !way.id().equals(s.source.id())) return up;
        Spot above = Volumes.spot(new File(up.path));
        return is(Volumes.spot(new File(s.path))) && above != null && !is(above) ? above : up;
    }

    /** The path under which it stands in the folder above it. */
    static String pathIn(Spot above, Spot s) {
        Spot other = above.source.id().equals(s.source.id()) ? null : Volumes.spot(new File(s.path));
        return other == null ? s.path : other.path;
    }
}
