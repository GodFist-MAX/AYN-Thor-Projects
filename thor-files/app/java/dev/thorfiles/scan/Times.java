package dev.thorfiles.scan;

import dev.thorfiles.fs.Can;
import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.LocalTimes;
import dev.thorfiles.fs.StopSwitch;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * Says whether two different files can be from the same moment. Everything that compares the times of two files asks here,
 * because each place keeps them in its own way: cards only every other second, some servers only the minute, and on FAT32 all
 * times move with the clock. Except for {@link #close}, all calls come from the same thread.
 */
final class Times implements Closeable {
    enum Same {
        YES,
        /** A step of the clock lies between them. Most likely nobody has touched the file, but he can also have done so exactly an hour later. */
        MAYBE,
        NO
    }

    private static final long STEP = 2000, MINUTE = 60_000;
    /** The times of a place can be whole minutes, and they can move with the clock. */
    private static final int ROUGH = 1, MOVES = 2;

    private final FileTable table;
    private final StopSwitch stop = new StopSwitch();
    /** By the row of the folder where the walk begins, since asking can take a request. */
    private final Map<Integer, Integer> places = new HashMap<>();
    private long[] steps = {};

    Times(FileTable table) {
        this.table = table;
    }

    /** For the start of each look, because the device's clock can change meanwhile. */
    void begin() {
        steps = LocalTimes.steps();
    }

    /** How the place that this row is in keeps its times. */
    int place(int row) {
        int top = row;
        for (int p; (p = table.parent(top)) != FileTable.NONE; ) top = p;
        Integer known = places.get(top);
        if (known != null) return known;
        FileSource s = table.source(top);
        int rough = s.can().contains(Can.FAR) ? ROUGH : 0;
        try {
            known = rough | (LocalTimes.moves(s, table.path(top), stop) ? MOVES : 0);
        } catch (IOException e) {
            return rough | MOVES; // To look into a file for nothing costs less than to trust a wrong time. It is asked again.
        }
        places.put(top, known);
        return known;
    }

    /** Times that nobody knows can be any. */
    Same same(int place, long a, int other, long b) {
        if (a < 0 || b < 0) return Same.YES;
        long apart = Math.abs(a - b), exact = (place & ROUGH) != 0 && a % MINUTE == 0 || (other & ROUGH) != 0 && b % MINUTE == 0 ? MINUTE : STEP;
        if (apart <= exact) return Same.YES;
        if (((place | other) & MOVES) != 0) for (long step : steps) if (Math.abs(apart - step) <= exact) return Same.MAYBE;
        return Same.NO;
    }

    /** Ends a question that is still open. */
    @Override
    public void close() {
        stop.stop();
    }
}
