package dev.thorfiles.rules;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Set;

/** When a rule runs by itself. */
final class Schedule {
    enum Kind { HAND, EVERY, TIME }

    Kind kind = Kind.HAND;
    /** In minutes. Android doesn't wake an app more often than every 15 minutes. */
    int every = 60;
    /** Minutes after midnight. */
    int time = 3 * 60;
    final Set<DayOfWeek> days = EnumSet.allOf(DayOfWeek.class);
    boolean charging;
    /** Only in a network that costs nothing. */
    boolean wifi;

    /** When it is due for the next time, if its last time was this one. -1: never by itself. */
    long after(long last, ZoneId zone) {
        if (kind == Kind.HAND || kind == Kind.TIME && days.isEmpty()) return -1;
        if (kind == Kind.EVERY) return last + every * 60_000L;
        // Where clocks go forward, the time may not exist on that day. Java then takes the one right after the gap.
        LocalDate day = Instant.ofEpochMilli(last).atZone(zone).toLocalDate();
        for (int i = 0; ; i++) {
            LocalDate d = day.plusDays(i);
            long at = d.atTime(LocalTime.ofSecondOfDay(time * 60L)).atZone(zone).toInstant().toEpochMilli();
            if (at > last && days.contains(d.getDayOfWeek())) return at;
        }
    }

    /** The same, also if the clock was ahead at the last time. */
    long next(long last, long now, ZoneId zone) {
        return after(Math.min(last, now), zone);
    }

    Schedule copy() {
        return read(write());
    }

    String write() {
        StringBuilder d = new StringBuilder();
        for (DayOfWeek day : days) d.append(day.getValue());
        return kind + " " + every + " " + time + " d" + d + " " + charging + " " + wifi;
    }

    static Schedule read(String text) {
        Schedule s = new Schedule();
        String[] f = text.split(" ");
        if (f.length < 6) return s;
        s.kind = Fields.one(Kind.class, f[0], Kind.HAND);
        s.every = (int) Math.max(15, Fields.number(f[1], s.every));
        s.time = (int) Math.max(0, Math.min(24 * 60 - 1, Fields.number(f[2], s.time)));
        s.days.clear();
        for (char c : f[3].substring(1).toCharArray()) if (c >= '1' && c <= '7') s.days.add(DayOfWeek.of(c - '0'));
        s.charging = f[4].equals("true");
        s.wifi = f[5].equals("true");
        return s;
    }
}
