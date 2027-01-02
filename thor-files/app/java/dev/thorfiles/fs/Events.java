package dev.thorfiles.fs;

import java.io.Closeable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** News about files that several parts have to act on. They come on any thread, and the listeners answer quickly. */
public final class Events {
    public interface Listener {
        /** Something in this folder is new, gone or different. Sources that can't watch their folders depend on it. */
        default void changed(String source, String folder) {
        }

        /** The source was locked. Rows, pictures, open files and the clipboard with anything from it go away at once. */
        default void locked(String source) {
        }

        /**
         * A file or a folder has another path now, and so has everything in it: it was renamed or moved in the app. When a
         * folder went to another volume, its files come before it, one by one. {@link Spot#moved} says what becomes of a
         * path that somebody has written down.
         */
        default void moved(String source, String from, String toSource, String to) {
        }

        /**
         * The file or folder went to a private place. Whoever has kept something about it or about what is in it deletes
         * that: thumbnails, recent files, places in videos, drafts, sizes, searches, undo.
         */
        default void forget(String source, String path) {
        }
    }

    private static final List<Listener> ALL = new CopyOnWriteArrayList<>();

    private Events() {
    }

    public static Closeable listen(Listener l) {
        ALL.add(l);
        return () -> ALL.remove(l);
    }

    public static void changed(String source, String folder) {
        for (Listener l : ALL) l.changed(source, folder);
    }

    public static void locked(String source) {
        for (Listener l : ALL) l.locked(source);
    }

    public static void moved(String source, String from, String toSource, String to) {
        for (Listener l : ALL) l.moved(source, from, toSource, to);
    }

    public static void forget(String source, String path) {
        for (Listener l : ALL) l.forget(source, path);
    }
}
