package dev.thorfiles.fs;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * FAT32 keeps what a clock on the wall shows, and not in which zone. Android works out the real time with the offset from UTC
 * that the device has right now. So when the clock changes, and on a trip to another zone, the times of all files on such a
 * card move by the same step, although nobody has touched them.
 *
 * <p>Only steps between offsets that this device has really had count. If every whole hour did, a saved game, which always has
 * the same size, would sometimes look unchanged although somebody has played on.
 */
public final class LocalTimes {
    /** No other file system has this limit. It is how a source says that a place has FAT32. */
    private static final long MOST_ON_FAT = 0xFFFFFFFFL;
    /** FAT32 only keeps every other second. */
    private static final long EXACT = 2000;
    /** All offsets that are in use anywhere are so many milliseconds, or a multiple of that. */
    private static final long QUARTER = 15 * 60_000;
    private static final Duration YEAR = Duration.ofDays(366);
    /** The fewer there are, the less often a real change looks like a step of the clock. */
    private static final int MOST = 12;

    /** The offsets that the device has had, in seconds, the newest last. */
    private static final List<Integer> OFFSETS = new ArrayList<>();
    private static File list;

    private LocalTimes() {
    }

    /** Where the app keeps the offsets that the device has had. Until this is called, only those of today's zone count. */
    public static synchronized void start(File list) {
        LocalTimes.list = list;
        OFFSETS.clear();
        try {
            if (list.exists()) for (String s : Files.readAllLines(list.toPath(), StandardCharsets.UTF_8)) OFFSETS.add(Integer.valueOf(s));
        } catch (IOException | NumberFormatException e) {
            // It begins anew.
            OFFSETS.clear();
        }
        note();
    }

    private static ZoneRules rules() {
        return ZoneId.systemDefault().getRules();
    }

    /** Remembers the offset that the device has now. To be called when its zone has changed. */
    public static synchronized void note() {
        Integer now = rules().getOffset(Instant.now()).getTotalSeconds();
        if (!OFFSETS.isEmpty() && OFFSETS.get(OFFSETS.size() - 1).equals(now)) return;
        OFFSETS.remove(now);
        OFFSETS.add(now);
        if (OFFSETS.size() > MOST) OFFSETS.remove(0);
        if (list == null) return;
        StringBuilder b = new StringBuilder();
        for (int o : OFFSETS) b.append(o).append('\n');
        try {
            NewFile.write(list, b.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // It counts until the app ends.
        }
    }

    /** Whether the times of the files in this place move with the clock. */
    public static boolean moves(FileSource s, String path, Stop stop) throws IOException {
        Space space = s.can().contains(Can.SPACE) ? s.space(s.volume(path), stop) : null;
        return space != null && space.biggestFile == MOST_ON_FAT;
    }

    /** By how many milliseconds the times in such a place can have moved, each of them in both directions. */
    public static synchronized long[] steps() {
        note();
        Set<Integer> offsets = new TreeSet<>(OFFSETS);
        // Most zones have two offsets in a year. With both of them, a clock change is known even if nobody was there to note it.
        Instant now = Instant.now();
        ZoneOffsetTransition last = rules().previousTransition(now), next = rules().nextTransition(now);
        if (last != null && last.getInstant().isAfter(now.minus(YEAR))) offsets.add(last.getOffsetBefore().getTotalSeconds());
        if (next != null && next.getInstant().isBefore(now.plus(YEAR))) offsets.add(next.getOffsetAfter().getTotalSeconds());
        Set<Long> steps = new TreeSet<>();
        for (int a : offsets) for (int b : offsets) if (a != b) steps.add((a - b) * 1000L);
        return steps.stream().mapToLong(Long::longValue).toArray();
    }

    /**
     * Whether two times of a file can be the same moment, if one of them or both are from a place whose times move. False if
     * one isn't known.
     */
    public static boolean same(long a, long b) {
        if (a < 0 || b < 0) return false;
        long apart = Math.abs(a - b), rest = apart % QUARTER;
        if (apart <= EXACT) return true;
        if (Math.min(rest, QUARTER - rest) > EXACT) return false;
        for (long step : steps()) if (Math.abs(apart - step) <= EXACT) return true;
        return false;
    }
}
