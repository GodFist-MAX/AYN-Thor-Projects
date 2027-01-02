package dev.thorfiles.rules;

import dev.thorfiles.fs.FileItem;

import java.io.File;
import java.io.IOException;

/**
 * Where a rule has put its copies. A new version of a file takes the place of its copy from before. Everything else at the
 * target stays: other files that have the name, and a copy that somebody has changed.
 */
final class Copies {
    private static final long DAY = 86_400_000;
    /** For each place: which file it is a copy of, the {@link Seen#mark} of that version, and the copy's own size and time. */
    private final Table places;

    Copies(File file) {
        places = new Table(file, 4);
    }

    private static long number(String source, String path) {
        return Table.hash(source + "\n" + path);
    }

    /** Whether the rule has put a copy of this file there, whatever is there now. */
    boolean made(String source, String original, String target, String place) {
        long[] row = places.get(number(target, place));
        return row != null && row[0] == number(source, original);
    }

    /** Whether nobody has changed the copy at this place since then. */
    boolean isUnchanged(String target, String place, FileItem there) {
        long[] row = places.get(number(target, place));
        return row != null && Planner.same(there, row[2], row[3]);
    }

    /** Now this is a copy of that file. Returns the mark of the version that had the place before, or 0. */
    long put(String source, String original, long mark, String target, String place, long size, long modified) {
        long key = number(target, place);
        long[] before = places.get(key);
        places.put(key, number(source, original), mark, size, modified);
        return before == null ? 0 : before[1];
    }

    /** The target didn't put a copy into the trash. Each try costs a copy for nothing, so there is none for a day. */
    void refused(String target, long now) {
        places.put(number("", target), 0, 0, 0, now);
    }

    boolean refuses(String target, long now) {
        long[] row = places.get(number("", target));
        return row != null && row[3] <= now && now - row[3] < DAY;
    }

    void save() throws IOException {
        places.save();
    }
}
