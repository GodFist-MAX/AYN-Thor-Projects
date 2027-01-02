package dev.thorfiles.scan;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;

/** Days, months and years as somebody types them: "2026-12-24", "2026-12" or "2026", also with points or slashes. */
public final class Dates {
    private Dates() {
    }

    /** The first moment of it. 0 for nothing at all, and -1 for what can't be read. */
    public static long from(String s) {
        LocalDate d = day(s, false);
        return s.trim().isEmpty() ? 0 : d == null ? -1 : start(d);
    }

    /** The last moment of it. {@link Query#NO_END} for nothing at all, and -1 for what can't be read. */
    public static long until(String s) {
        LocalDate d = day(s, true);
        return s.trim().isEmpty() ? Query.NO_END : d == null ? -1 : start(d.plusDays(1)) - 1;
    }

    /** The day of this moment, in a form that can be read again. Empty if there is no such moment. */
    public static String text(long time) {
        return time <= 0 || time == Query.NO_END ? "" : Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toString();
    }

    /** The first moment of today, or of a day before. */
    public static long daysAgo(int days) {
        return start(LocalDate.now().minusDays(days));
    }

    private static long start(LocalDate d) {
        return Math.max(0, d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli());
    }

    private static LocalDate day(String typed, boolean last) {
        String s = typed.trim().replaceAll("[./ ]+", "-");
        try {
            if (s.matches("\\d{4}")) return last ? Year.parse(s).atMonth(12).atEndOfMonth() : Year.parse(s).atDay(1);
            if (s.matches("\\d{4}-\\d{1,2}")) return last ? month(s).atEndOfMonth() : month(s).atDay(1);
            if (!s.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) return null;
            int to = s.lastIndexOf('-');
            return month(s.substring(0, to)).atDay(Integer.parseInt(s.substring(to + 1)));
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static YearMonth month(String s) {
        int at = s.indexOf('-');
        return YearMonth.of(Integer.parseInt(s.substring(0, at)), Integer.parseInt(s.substring(at + 1)));
    }
}
