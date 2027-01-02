package dev.thorfiles.scan;

import dev.thorfiles.fs.FileItem;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.util.TreeMap;

/**
 * Knows for the folders of one source which times are still going on: whatever comes into such a folder next can leave it
 * with the same time. FAT32 only keeps every other second, on Android Java gives whole ones, and some servers only tell the
 * minute.
 *
 * <p>A server can have another clock than this device. But whatever time it has given, its clock was there already. So a time
 * is over once it was seen for the first time two seconds ago.
 */
final class Ticks {
    /** The times of files run a bit behind the clock. */
    private static final long LATE = 100;
    private static final long STEP = 2000, MINUTE = 60_000;
    /** Only the newest steps can be going on. So many, because somebody can have given folders a time that is still to come. */
    private static final int MOST = 64;

    /** When this device has seen a step for the first time. */
    private final TreeMap<Long, Long> first = new TreeMap<>();

    /** A folder has this time. */
    void saw(long time) {
        long step = time / STEP;
        if (time < 0 || first.size() == MOST && step < first.firstKey()) return;
        first.putIfAbsent(step, Pulse.now());
        if (first.size() > MOST) first.pollFirstEntry();
    }

    boolean isGoingOn(long time) {
        if (time < 0) return false;
        Long since = first.get(time / STEP);
        return left(time) > 0 || since != null && Pulse.now() - since < (time % MINUTE == 0 ? MINUTE : STEP) + LATE;
    }

    /** How long a time still goes on by the clock of this device, in milliseconds. */
    private static long left(long time) {
        long left = time + STEP + LATE - System.currentTimeMillis();
        return left > 2 * STEP ? 0 : Math.max(0, left);
    }

    /**
     * What is known of a file before somebody reads it. If it was written just now, this waits, because nothing would show that
     * it was written once more after that. Only once, since there are files that somebody writes all the time.
     */
    static FileItem settled(FileSource s, String path, Stop stop) throws IOException {
        FileItem i = s.stat(path, stop);
        long left = i == null || i.modified < 0 ? 0 : left(i.modified);
        if (left == 0) return i;
        Crew.pause(left, stop);
        return s.stat(path, stop);
    }
}
