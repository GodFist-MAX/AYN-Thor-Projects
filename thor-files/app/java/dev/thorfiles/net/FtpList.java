package dev.thorfiles.net;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the lines with which FTP servers describe files. */
final class FtpList {
    static final class Entry {
        String name;
        boolean folder;
        boolean link;
        /** Where the link leads, as the server wrote it. Null if it didn't. */
        String target;
        long size = -1;
        long modified = -1;
        /** The time is in the server's own time zone and has no seconds. */
        boolean local;
        /** Only the day is known. */
        boolean day;
        /** Everybody may do everything with it, which is how links look. */
        boolean open;
    }

    private static final String MONTHS = "janfebmaraprmayjunjulaugsepoctnovdec";
    private static final Pattern UNIX = Pattern.compile(
        "([-bcdlps])[-rwxsStTlL]{9}[.+@]?\\s+(?:\\S+\\s+){0,12}?(\\d+)\\s+"
        + "(?:([A-Za-z]{3})\\s+(\\d{1,2})\\s+(?:(\\d{1,2}):(\\d{2})|(\\d{4}))"
        + "|(\\d{4})-(\\d{2})-(\\d{2})\\s+(\\d{1,2}):(\\d{2})(?::\\d{2}(?:\\.\\d+)?(?: [-+]\\d{4})?)?) (.+)");
    private static final Pattern DOS = Pattern.compile(
        "(\\d{2})-(\\d{2})-(\\d{2}|\\d{4})\\s+(\\d{1,2}):(\\d{2})(?:\\s*([AaPp][Mm]))?\\s+(<[A-Za-z]+>|[\\d,.]+)\\s(.+)");

    private static final Pattern IDLE = Pattern.compile("\\s*|\\S+ \\d+");

    private FtpList() {}

    /** One line of MLSD or MLST, such as "type=file;size=12;modify=20260102030405; a name". Null if it is no entry. */
    static Entry facts(String line) {
        int space = line.indexOf(' ');
        if (space < 0 || space + 1 == line.length()) return null;
        Entry e = new Entry();
        e.name = line.substring(space + 1);
        for (String fact : line.substring(0, space).split(";")) {
            int eq = fact.indexOf('=');
            if (eq < 0) continue;
            String value = fact.substring(eq + 1);
            String low = value.toLowerCase(Locale.ROOT);
            switch (fact.substring(0, eq).toLowerCase(Locale.ROOT)) {
                case "type":
                    if (low.equals("cdir") || low.equals("pdir")) return null;
                    e.folder = low.equals("dir");
                    e.link = low.startsWith("os.unix=slink") || low.startsWith("os.unix=symlink");
                    int colon = value.indexOf(':');
                    if (e.link && colon > 0 && colon + 1 < value.length()) e.target = value.substring(colon + 1);
                    break;
                case "size":
                    e.size = number(value);
                    break;
                case "modify":
                    e.modified = stamp(value);
                    break;
                case "unix.mode":
                    e.open = value.endsWith("777");
                    break;
                default:
                    break;
            }
        }
        if (e.folder) e.size = -1;
        return e;
    }

    /** Whether a line that is no entry isn't about a file at all: an empty one, "total 24", or the folder itself in MLSD. */
    static boolean idle(String line) {
        for (String fact : line.substring(0, Math.max(0, line.indexOf(' '))).split(";")) {
            if (fact.equalsIgnoreCase("type=cdir") || fact.equalsIgnoreCase("type=pdir")) return true;
        }
        return IDLE.matcher(line).matches();
    }

    /** One line of LIST, as Unix or Windows servers write it. Null if it is no entry. */
    static Entry line(String line, long now) {
        Matcher m = UNIX.matcher(line);
        if (m.matches()) return unix(m, now);
        m = DOS.matcher(line);
        return m.matches() ? dos(m) : null;
    }

    private static Entry unix(Matcher m, long now) {
        Entry e = new Entry();
        char type = m.group(1).charAt(0);
        if (type != '-' && type != 'd' && type != 'l') return null;
        e.folder = type == 'd';
        e.link = type == 'l';
        if (type == '-') e.size = number(m.group(2));
        e.name = m.group(13);
        if (e.link) {
            int arrow = e.name.indexOf(" -> ");
            if (arrow > 0) {
                e.target = e.name.substring(arrow + 4);
                e.name = e.name.substring(0, arrow);
            }
        }
        e.local = true;
        try {
            LocalDateTime t;
            if (m.group(8) != null) {
                t = LocalDateTime.of(Integer.parseInt(m.group(8)), Integer.parseInt(m.group(9)),
                    Integer.parseInt(m.group(10)), Integer.parseInt(m.group(11)), Integer.parseInt(m.group(12)));
            } else {
                int month = MONTHS.indexOf(m.group(3).toLowerCase(Locale.ROOT));
                if (month < 0 || month % 3 != 0) return e;
                int day = Integer.parseInt(m.group(4));
                if (m.group(7) != null) {
                    t = LocalDateTime.of(Integer.parseInt(m.group(7)), month / 3 + 1, day, 0, 0);
                    e.day = true;
                } else {
                    t = recent(month / 3 + 1, day, Integer.parseInt(m.group(5)), Integer.parseInt(m.group(6)), now);
                }
            }
            if (t != null) e.modified = t.toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (DateTimeException ignored) {
            // The time stays unknown.
        }
        return e;
    }

    /** A date without a year is from the last twelve months, or up to a day ahead because of the time zones. */
    private static LocalDateTime recent(int month, int day, int hour, int minute, long now) {
        LocalDateTime limit = LocalDateTime.ofEpochSecond(now / 1000 + 86_400, 0, ZoneOffset.UTC);
        for (int year = limit.getYear(); year > limit.getYear() - 5; year--) {
            try {
                LocalDateTime t = LocalDateTime.of(year, month, day, hour, minute);
                if (!t.isAfter(limit)) return t;
            } catch (DateTimeException e) {
                // February 29 in a year that has none.
            }
        }
        return null;
    }

    private static Entry dos(Matcher m) {
        Entry e = new Entry();
        e.name = m.group(8);
        String size = m.group(7);
        e.link = size.startsWith("<") && !size.equalsIgnoreCase("<DIR>");
        e.folder = size.startsWith("<");
        if (!e.folder) e.size = number(size.replaceAll("[,.]", ""));
        e.local = true;
        try {
            int year = Integer.parseInt(m.group(3));
            if (year < 100) year += year < 70 ? 2000 : 1900;
            int hour = Integer.parseInt(m.group(4));
            if (m.group(6) != null) hour = hour % 12 + (m.group(6).toLowerCase(Locale.ROOT).equals("pm") ? 12 : 0);
            e.modified = LocalDateTime.of(year, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), hour,
                Integer.parseInt(m.group(5))).toInstant(ZoneOffset.UTC).toEpochMilli();
        } catch (DateTimeException ignored) {
            // The time stays unknown.
        }
        return e;
    }

    /** "20260102030405" or with a fraction, always UTC. -1 if it isn't one. */
    static long stamp(String s) {
        Matcher m = Pattern.compile("(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(\\d{2})(?:\\.(\\d{1,3})\\d*)?").matcher(s.trim());
        if (!m.matches()) return -1;
        try {
            long t = LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                Math.min(59, Integer.parseInt(m.group(6)))).toEpochSecond(ZoneOffset.UTC) * 1000;
            return m.group(7) == null ? t : t + Integer.parseInt((m.group(7) + "00").substring(0, 3));
        } catch (DateTimeException e) {
            return -1;
        }
    }

    static String stamp(long time) {
        LocalDateTime t = LocalDateTime.ofEpochSecond(Math.floorDiv(time, 1000L), 0, ZoneOffset.UTC);
        return String.format(Locale.ROOT, "%04d%02d%02d%02d%02d%02d", t.getYear(), t.getMonthValue(),
            t.getDayOfMonth(), t.getHour(), t.getMinute(), t.getSecond());
    }

    static long number(String s) {
        try {
            long n = Long.parseLong(s.trim());
            return n < 0 ? -1 : n;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
