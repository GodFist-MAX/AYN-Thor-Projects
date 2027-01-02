package dev.thorfiles.fs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every {@link FileSource} by its id, so that a tab, a job in the queue or the trash can keep an id and a path and find
 * the files again, also after a restart. A part says with {@link #maker} which ids it makes.
 *
 * <p>A source that shows the inside of a file ({@link FileSource#inside}) is closed when nobody holds it any more.
 * Everything that works with one for longer, such as a tab or a copy, calls {@link #hold} and later {@link #release}.
 */
public final class Sources {
    /** Makes a source from its id. Opens no connection: the first call to the source does that. */
    public interface Maker {
        FileSource make(String id) throws IOException;
    }

    private static final Map<String, Maker> MAKERS = new HashMap<>();
    private static final Map<String, FileSource> OPEN = new HashMap<>();
    private static final Map<String, Integer> HELD = new HashMap<>();

    private Sources() {
    }

    /** The prefix is the letters and digits at the start of the ids, such as "smb" for "smb-3f2a". */
    public static synchronized void maker(String prefix, Maker maker) {
        MAKERS.put(prefix, maker);
    }

    /** The source with this id, made by its part if it isn't open yet. NOT_FOUND if no part makes it. */
    public static FileSource get(String id) throws IOException {
        Maker maker;
        synchronized (Sources.class) {
            FileSource s = OPEN.get(id);
            if (s != null) return s;
            maker = MAKERS.get(prefix(id));
        }
        FileSource made = maker == null ? null : maker.make(id);
        if (made == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "That place isn't there any more.");
        return put(made);
    }

    /** Makes a source known that a part has already opened. Returns the one that was there first, if there was one. */
    public static FileSource put(FileSource made) {
        FileSource there;
        synchronized (Sources.class) {
            there = OPEN.putIfAbsent(made.id(), made);
        }
        if (there == null || there == made) return made;
        close(made);
        return there;
    }

    public static synchronized List<FileSource> open() {
        return new ArrayList<>(OPEN.values());
    }

    /** Keeps the source open until the matching {@link #release}. */
    public static synchronized void hold(FileSource source) {
        HELD.merge(source.id(), 1, Integer::sum);
    }

    public static void release(FileSource source) {
        synchronized (Sources.class) {
            Integer n = HELD.get(source.id());
            if (n != null && n > 1) {
                HELD.put(source.id(), n - 1);
                return;
            }
            HELD.remove(source.id());
            if (source.inside() == null) return;
        }
        drop(source.id());
    }

    /** Closes a source for good, for example because its server was removed or its card pulled out. */
    public static void drop(String id) {
        FileSource s;
        synchronized (Sources.class) {
            s = OPEN.remove(id);
        }
        if (s != null) close(s);
    }

    private static void close(FileSource s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // It is gone for the app either way.
        }
    }

    static String prefix(String id) {
        int i = 0;
        while (i < id.length() && Character.isLetterOrDigit(id.charAt(i))) i++;
        return id.substring(0, i);
    }
}
