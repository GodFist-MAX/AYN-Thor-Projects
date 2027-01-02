package dev.thorfiles.net;

import static dev.thorfiles.Check.same;
import static dev.thorfiles.Check.that;

import dev.thorfiles.Test;
import java.time.Instant;

/** The lines of FTP servers, also of those that no test server here is. */
public final class FtpListTest {
    private static final long NOW = Instant.parse("2027-01-02T09:00:00Z").toEpochMilli();

    private static FtpList.Entry entry(String line) {
        FtpList.Entry e = FtpList.line(line, NOW);
        that(e != null, "no entry: " + line);
        return e;
    }

    private static String time(FtpList.Entry e) {
        return e.modified < 0 ? "unknown" : Instant.ofEpochMilli(e.modified).toString();
    }

    @Test
    public void linesOfUnix() {
        FtpList.Entry e = entry("-rw-r--r--    1 1000     1000         2048 Dec 31 23:59 a name  with   spaces.txt");
        same("a name  with   spaces.txt", e.name);
        same(2048L, e.size);
        same("2026-12-31T23:59:00Z", time(e));
        that(e.local && !e.day && !e.folder && !e.link, "a file with a time");

        e = entry("drwxr-xr-x   2 domain users  enterprise admins 4096 Feb 29  2024 2024-02-29 10:00 x");
        same("2024-02-29 10:00 x", e.name);
        that(e.folder && e.size < 0 && e.day, "a folder with a day");
        same("2024-02-29T00:00:00Z", time(e));

        e = entry("lrwxrwxrwx 1 ftp ftp 7 Jan  2 08:30 here -> ../there/x -> y");
        same("here", e.name);
        same("../there/x -> y", e.target);
        that(e.link && !e.folder && e.size < 0, "a link");

        same("1234567890123", "" + entry("-rw-rw-rw-+ 1 a b 1234567890123 Mar  4  2020 big").size);
        same("2026-03-04T05:06:00Z", time(entry("-rw-r--r-- 1 a b 5 2026-03-04 05:06 iso")));
        same("2026-03-04T05:06:00Z", time(entry("-rw-r--r-- 1 a b 5 2026-03-04 05:06:07.123456789 +0100 iso")));
        same("unknown", time(entry("-rw-r--r-- 1 a b 5 Xyz  4  2020 no month")));
        same("unknown", time(entry("-rw-r--r-- 1 a b 5 Feb 30  2020 no day")));
    }

    @Test
    public void aDateWithoutAYear() {
        same("2026-01-04T10:00:00Z", time(entry("-rw-r--r-- 1 a b 5 Jan  4 10:00 almost a year ago")));
        same("2027-01-03T08:00:00Z", time(entry("-rw-r--r-- 1 a b 5 Jan  3 08:00 another time zone")));
        same("2024-02-29T10:00:00Z", time(entry("-rw-r--r-- 1 a b 5 Feb 29 10:00 only in leap years")));
    }

    @Test
    public void linesOfWindows() {
        FtpList.Entry e = entry("03-04-26  05:06PM              1,234 Report of May.docx");
        same("Report of May.docx", e.name);
        same(1234L, e.size);
        same("2026-03-04T17:06:00Z", time(e));
        same("1999-12-31T00:30:00Z", time(entry("12-31-99  12:30AM       <DIR>          old")));
        that(entry("03-04-2026  17:06       <DIR>          folder").folder, "a folder");
        e = entry("03-04-26  05:06PM       <JUNCTION>     a link [C:\\x]");
        that(e.folder && e.link, "a link to a folder");
    }

    @Test
    public void linesOfMachines() {
        FtpList.Entry e = FtpList.facts("Type=file;Size=12;Modify=20260304050607.5;UNIX.mode=0644; a; name=x");
        same("a; name=x", e.name);
        same(12L, e.size);
        same("2026-03-04T05:06:07.500Z", time(e));
        that(!e.local, "the time is exact");
        e = FtpList.facts("type=OS.unix=slink:/a/b;size=3; link");
        that(e.link, "a link");
        same("/a/b", e.target);
        that(FtpList.facts("type=dir;size=4096; f").size < 0, "a folder has no size");
        for (String none : new String[] {"type=cdir; /x", "type=pdir; ..", "", " ", "type=file;", "type=file; "}) {
            that(FtpList.facts(none) == null, "an entry from: " + none);
        }
        e = FtpList.facts("type=file;size=-5;modify=99999999999999; odd");
        that(e.size < 0 && e.modified < 0, "numbers that can't be");
        same(20260304050607L, Long.parseLong(FtpList.stamp(Instant.parse("2026-03-04T05:06:07.9Z").toEpochMilli())));
        same("19691231235959", FtpList.stamp(-1));
    }

    /** A line can be 64 KB long, and a server can put into it what it likes. */
    /** A folder counts as empty only if each of its lines is one of these. */
    @Test
    public void linesThatAreNoFiles() {
        for (String line : new String[] {"", "  ", "total 24", "insgesamt 0", "type=cdir;modify=20260304050607; /x", "Type=pdir; ..", "size=1;type=cdir; ."}) {
            that(FtpList.idle(line), line);
        }
        for (String line : new String[] {"-rw-r--r-- 1 a b 5 Jan  4 10:00 AC/DC", "srwxr-xr-x 1 a b 0 Jan  4 10:00 x", "size=3; x", "type=file; type=cdir; x",
                "x type=cdir; y", "total", "What is this?", "total 24 files"}) {
            that(!FtpList.idle(line), line);
        }
    }

    @Test(seconds = 20)
    public void linesThatNoServerWrites() {
        for (String part : new String[] {"1 ", "x ", " ", "1", "-", "Jan 1 10:00", "\t", "<", "1,"}) {
            String many = part.repeat(65_000 / part.length());
            for (String start : new String[] {"", "-rw-rw-rw- ", "-rw-rw-rw- 1 a b 5 ", "01-01-26 10:00 ", "type=", "type=file;size="}) {
                FtpList.line(start + many, NOW);
                FtpList.line(start + many + "!", NOW);
                FtpList.facts(start + many);
            }
        }
        for (String none : new String[] {"", "total 12", "crw-rw-rw- 1 root root 1, 3 Jan  1 10:00 null", "prw-r--r-- 1 a b 0 Jan  1 10:00 pipe", "."}) {
            that(FtpList.line(none, NOW) == null, "an entry from: " + none);
        }
    }
}
