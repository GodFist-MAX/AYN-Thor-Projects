package dev.thorfiles.ui;

import java.text.DateFormat;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Sizes, times and numbers in words, the same everywhere in the app. */
public final class Texts {
    static final String[] UNITS = {"B", "kB", "MB", "GB", "TB", "PB"};

    private Texts() {
    }

    /** "1.4 MB", with 1 MB as 1,000,000 bytes, like Android itself counts. "" if it isn't known. */
    public static String size(long bytes) {
        if (bytes < 0) return "";
        double v = bytes;
        int u = 0;
        // 999.95 kB would be written as 1,000.
        while (v >= (u == 0 ? 1000 : 999.5) && u < UNITS.length - 1) {
            v /= 1000;
            u++;
        }
        DecimalFormat f = new DecimalFormat(u == 0 || v >= 99.5 ? "0" : v >= 9.95 ? "0.#" : "0.##", new DecimalFormatSymbols(Locale.getDefault()));
        return f.format(v) + " " + UNITS[u];
    }

    /** All bytes as well: "1.4 MB (1,400,123 bytes)". */
    public static String exactSize(long bytes) {
        if (bytes < 0) return "Not known";
        return bytes < 1000 ? count(bytes, "byte", "bytes") : size(bytes) + " (" + count(bytes, "byte", "bytes") + ")";
    }

    public static String number(long n) {
        return NumberFormat.getIntegerInstance().format(n);
    }

    /** "1 file", "3 files". */
    public static String count(long n, String one, String many) {
        return number(n) + " " + (n == 1 ? one : many);
    }

    /** As short as it can be: the time for today, the day for everything else. "" if it isn't known. */
    public static String when(long time) {
        if (time < 0) return "";
        Calendar then = Calendar.getInstance(), now = Calendar.getInstance();
        then.setTimeInMillis(time);
        boolean today = then.get(Calendar.YEAR) == now.get(Calendar.YEAR) && then.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR);
        return (today ? DateFormat.getTimeInstance(DateFormat.SHORT) : DateFormat.getDateInstance(DateFormat.MEDIUM)).format(new Date(time));
    }

    /** The day and the time. */
    public static String exactly(long time) {
        return time < 0 ? "Not known" : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(new Date(time));
    }

    /** "4:07", "1:02:33". */
    public static String length(long milliseconds) {
        long s = Math.max(0, milliseconds) / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** How long something will still take, roughly: "5 seconds", "3 minutes", "2 hours". */
    public static String about(long milliseconds) {
        long s = Math.max(1, Math.round(milliseconds / 1000.0));
        if (s < 60) return count(s, "second", "seconds");
        if (s < 3600) return count(Math.round(s / 60.0), "minute", "minutes");
        return count(Math.round(s / 3600.0), "hour", "hours");
    }
}
