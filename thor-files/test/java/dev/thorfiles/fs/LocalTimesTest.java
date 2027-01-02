package dev.thorfiles.fs;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.TimeZone;

/** Times on FAT32 cards, which move when the clock changes and on trips. */
public class LocalTimesTest {
    private static final long MINUTE = 60_000, HOUR = 60 * MINUTE, THEN = 1_790_000_000_000L;

    /** The device is there from now on. */
    private static void travel(String zone) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        LocalTimes.note();
    }

    /** As if the app had just been installed there. */
    private static File begin(String zone) {
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        File list = new File(Check.folder(), "offsets");
        LocalTimes.start(list);
        return list;
    }

    private static void home(TimeZone home) {
        TimeZone.setDefault(home);
        LocalTimes.start(new File(Check.folder(), "offsets"));
    }

    private static void differ(boolean same, long... by) {
        for (long d : by) {
            Check.same(same, LocalTimes.same(THEN, THEN + d), d / MINUTE + " minutes later");
            Check.same(same, LocalTimes.same(THEN + d, THEN), d / MINUTE + " minutes earlier");
        }
    }

    @Test
    public void knowsAClockChange() throws Exception {
        TimeZone home = TimeZone.getDefault();
        try {
            for (String zone : Arrays.asList("Europe/Berlin", "Europe/Dublin", "America/New_York", "Australia/Sydney")) {
                begin(zone);
                Check.same("[-3600000, 3600000]", Arrays.toString(LocalTimes.steps()), zone);
            }
            differ(true, 0, 1999, HOUR - 1999, HOUR, HOUR + 1999);
            differ(false, 2001, 15 * MINUTE, 30 * MINUTE, HOUR - 2001, HOUR + 2001, 2 * HOUR, 24 * HOUR);
            begin("Australia/Lord_Howe");
            differ(true, 30 * MINUTE);
            differ(false, HOUR);
            // No clock changes here.
            for (String zone : Arrays.asList("UTC", "Asia/Tokyo", "Asia/Kolkata")) {
                begin(zone);
                Check.same(0, LocalTimes.steps().length, zone);
                differ(true, 0, 2000);
                differ(false, 15 * MINUTE, 30 * MINUTE, HOUR);
            }
            Check.that(!LocalTimes.same(-1, -1) && !LocalTimes.same(-1, 500) && !LocalTimes.same(500, -1), "a time that nobody knows");
        } finally {
            home(home);
        }
    }

    @Test
    public void remembersTrips() throws Exception {
        TimeZone home = TimeZone.getDefault();
        try {
            File list = begin("Asia/Tokyo");
            travel("Asia/Kolkata");
            long trip = 3 * HOUR + 30 * MINUTE;
            differ(true, trip);
            differ(false, HOUR, 3 * HOUR, 4 * HOUR);
            travel("Asia/Tokyo");
            differ(true, trip);
            LocalTimes.start(list);
            differ(true, trip);
            differ(false, HOUR);
            // Berlin is seven or eight hours from Tokyo, and four and a half or three and a half from Kolkata.
            travel("Europe/Berlin");
            differ(true, trip, HOUR, 7 * HOUR, 8 * HOUR, trip + HOUR);
            differ(false, 2 * HOUR, 6 * HOUR, 9 * HOUR);
            LocalTimes.start(new File(Check.folder(), "offsets"));
            differ(true, HOUR);
            differ(false, trip, 7 * HOUR, 8 * HOUR);
        } finally {
            home(home);
        }
    }

    @Test
    public void keepsAShortList() throws Exception {
        TimeZone home = TimeZone.getDefault();
        try {
            File list = begin("GMT-11:00");
            for (int h = -10; h <= 9; h++) travel("GMT" + (h < 0 ? "-" : "+") + Math.abs(h) + ":00");
            travel("GMT+2:00");
            Check.same(12, Files.readAllLines(list.toPath()).size());
            Check.same("7200", Files.readAllLines(list.toPath()).get(11), "the newest is the last one");
            Check.that(Files.readAllLines(list.toPath()).contains("-7200") && !Files.readAllLines(list.toPath()).contains("-10800"), "the oldest go first");
            long before = list.lastModified() - HOUR;
            Check.that(list.setLastModified(before), "a time");
            LocalTimes.note();
            LocalTimes.steps();
            LocalTimes.start(list);
            Check.same(before, list.lastModified(), "nothing new is nothing to write");
            // One that was cut off, one that is damaged, and none at all.
            Files.write(list.toPath(), "3600\n72".getBytes(StandardCharsets.UTF_8));
            LocalTimes.start(list);
            differ(true, HOUR);
            differ(false, 2 * HOUR - 72_000, 2 * HOUR);
            Files.write(list.toPath(), new byte[] {'1', '\n', (byte) 0xff});
            LocalTimes.start(list);
            Check.same(0, LocalTimes.steps().length);
            Check.same("[7200]", Files.readAllLines(list.toPath()).toString());
            LocalTimes.start(new File(list, "nothing can be written here"));
            travel("GMT+3:00");
            differ(true, HOUR);
        } finally {
            home(home);
        }
    }

    /** A source whose volumes have the biggest file that their names say. */
    private static FileSource cards(Set<Can> can) {
        return (FileSource) Proxy.newProxyInstance(LocalTimesTest.class.getClassLoader(), new Class<?>[] {FileSource.class}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "can": return can;
                case "volume": return "/" + ((String) args[0]).split("/")[1];
                case "space": return args[0].equals("/none") ? null : new Space(10, 5, Long.parseLong(((String) args[0]).substring(1)));
                default: throw new AssertionError(m);
            }
        });
    }

    @Test
    public void asksThePlaceItself() throws Exception {
        FileSource s = cards(EnumSet.of(Can.SPACE));
        Check.that(LocalTimes.moves(s, "/4294967295/a/b.txt", Stop.NEVER), "FAT32");
        for (String path : Arrays.asList("/-1/a", "/none/a", "/4294967296/a", "/2147483647/a")) Check.that(!LocalTimes.moves(s, path, Stop.NEVER), path);
        Check.that(!LocalTimes.moves(cards(EnumSet.noneOf(Can.class)), "/4294967295/a", Stop.NEVER), "a source that doesn't say how much room it has");
        Check.that(!LocalTimes.moves(new DeviceSource("device", "Device", Check.folder(), null), "/a", Stop.NEVER), "the storage of this device");
    }
}
