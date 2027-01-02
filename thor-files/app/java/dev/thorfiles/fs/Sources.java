package dev.thorfiles.fs;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every {@link FileSource} by its id, so that a tab, a job in the queue or the trash can keep an id and a path and find
 * the files again, also after a restart. A part says with {@link #maker} which ids it makes.
 *
 * <p>Whoever works with a source holds it: {@link #hold(String)}, then {@link #release} with what that returned. A source
 * that shows the inside of a file ({@link FileSource#inside}) is closed when its last holder releases it, so a copy out
 * of an archive goes on when the archive's tab is closed.
 */
public final class Sources {
    /** Makes a source from its id. Opens no connection: the first call to the source does that. */
    public interface Maker {
        FileSource make(String id) throws IOException;
    }

    private static final Map<String, Maker> MAKERS = new HashMap<>();
    private static final Map<String, FileSource> OPEN = new HashMap<>();
    /** Counted for each source and not for each id: one that was dropped can come back under the same id. */
    private static final Map<FileSource, Integer> HELD = new IdentityHashMap<>();

    private Sources() {
    }

    /**
     * The prefix is the letters and digits at the start of the ids, such as "smb" for "smb-3f2a". Returns who made them
     * until now, or null.
     */
    public static synchronized Maker maker(String prefix, Maker maker) {
        return maker == null ? MAKERS.remove(prefix) : MAKERS.put(prefix, maker);
    }

    /**
     * Finds the source with this id, or has its part make it, and keeps it open until the matching {@link #release}.
     * NOT_FOUND if no part makes it.
     */
    public static FileSource hold(String id) throws IOException {
        return find(id, true);
    }

    /** Holds a source that came from somewhere else. Returns the one to work with: a new one if this one is closed already. */
    public static FileSource hold(FileSource source) throws IOException {
        synchronized (Sources.class) {
            if (OPEN.get(source.id()) == source) return holdNow(source);
        }
        return find(source.id(), true);
    }

    /**
     * Finds the source without holding it, for a short look, such as at its name. Anything that reads or writes uses
     * {@link #hold(String)}, because the inside of a file can be closed at any time by its last holder.
     */
    public static FileSource get(String id) throws IOException {
        return find(id, false);
    }

    private static FileSource find(String id, boolean hold) throws IOException {
        Maker maker;
        synchronized (Sources.class) {
            FileSource s = OPEN.get(id);
            if (s != null) return hold ? holdNow(s) : s;
            maker = MAKERS.get(prefix(id));
        }
        FileSource made = maker == null ? null : maker.make(id);
        if (made == null) throw new SourceException(SourceException.Kind.NOT_FOUND, "That place isn't there any more.");
        return put(made, hold);
    }

    /** Makes a source known that a part has already opened. Returns the one that was there first, if there was one. */
    public static FileSource put(FileSource made) {
        return put(made, false);
    }

    private static FileSource put(FileSource made, boolean hold) {
        FileSource use;
        synchronized (Sources.class) {
            FileSource there = OPEN.putIfAbsent(made.id(), made);
            use = there == null ? made : there;
            if (hold) holdNow(use);
        }
        if (use != made) close(made);
        return use;
    }

    private static FileSource holdNow(FileSource source) {
        HELD.merge(source, 1, Integer::sum);
        return source;
    }

    /** Gives back what {@link #hold} returned. */
    public static void release(FileSource source) {
        synchronized (Sources.class) {
            Integer n = HELD.get(source);
            if (n == null) return; // Dropped in the meantime.
            if (n > 1) {
                HELD.put(source, n - 1);
                return;
            }
            HELD.remove(source);
            if (source.inside() == null) return;
            OPEN.remove(source.id(), source);
        }
        close(source);
    }

    public static synchronized List<FileSource> open() {
        return new ArrayList<>(OPEN.values());
    }

    /**
     * The open sources that keep their files on the device in this folder or anywhere below it, see
     * {@link FileSource#keptIn}. Looks at the storage, so never on the main thread.
     */
    public static List<FileSource> keptIn(File folder) {
        List<FileSource> all = new ArrayList<>();
        for (FileSource s : open()) {
            for (File f = s.keptIn(); f != null; f = f.getParentFile()) {
                if (!isSame(f, folder)) continue;
                all.add(s);
                break;
            }
        }
        return all;
    }

    /** One folder can have several paths: a card doesn't tell "A" from "a", and links lead there as well. */
    private static boolean isSame(File a, File b) {
        try {
            return a.equals(b) || Files.isSameFile(a.toPath(), b.toPath());
        } catch (IOException | InvalidPathException e) {
            return false; // One of them isn't there.
        }
    }

    /** Closes a source for good, also for those who hold it, for example because its server was removed. */
    public static void drop(String id) {
        FileSource s;
        synchronized (Sources.class) {
            s = OPEN.remove(id);
            if (s != null) HELD.remove(s);
        }
        if (s != null) close(s);
    }

    /** Never under the lock: closing can take a while, and an archive inside an archive releases the outer one. */
    private static void close(FileSource s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // It is gone for the app either way.
        }
    }

    /** The letters and digits at the start of an id, such as "smb" for "smb-3f2a". */
    public static String prefix(String id) {
        int i = 0;
        while (i < id.length() && Character.isLetterOrDigit(id.charAt(i))) i++;
        return id.substring(0, i);
    }
}
