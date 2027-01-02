package dev.thorfiles.archive;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** Times as archives store them, in milliseconds since 1970. */
final class Times {
    private final ZoneId zone = ZoneId.systemDefault();
    /** Most files of an archive have times close to each other, and looking up the time zone is slow. */
    private int hour = -1;
    private long start;

    /** DOS knows no time zones, so its times are those of a clock on the wall. -1 if they make no sense. */
    long dos(int date, int time) {
        int key = date << 5 | time >> 11;
        if (key != hour) {
            try {
                start = LocalDateTime.of(1980 + (date >> 9), date >> 5 & 15, date & 31, time >> 11, 0).atZone(zone).toInstant().toEpochMilli();
            } catch (DateTimeException e) {
                start = -1;
            }
            hour = key;
        }
        return start < 0 ? -1 : start + (time >> 5 & 63) * 60_000L + (time & 31) * 2000L;
    }

    /** Windows counts tenths of microseconds since 1601. */
    static long windows(long t, long other) {
        return t <= 0 ? other : t / 10_000 - 11_644_473_600_000L;
    }
}
