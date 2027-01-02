package dev.thorfiles.view;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** What a camera wrote into a picture, in words. */
final class PhotoFacts {
    private static final DateTimeFormatter EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT);
    private static final int MOST = 300;

    static final class Fact {
        final String name, value;
        /** Latitude and longitude, or null. */
        final float[] place;

        Fact(String name, String value, float[] place) {
            this.name = name;
            this.value = value;
            this.place = place;
        }
    }

    private PhotoFacts() {
    }

    /** exif: gives the value of a tag by its name, or null. */
    static List<Fact> of(Function<String, String> exif, float[] place) {
        List<Fact> all = new ArrayList<>();
        String when = text(exif, "DateTimeOriginal");
        add(all, "Taken", time(when != null ? when : text(exif, "DateTime")));
        String make = text(exif, "Make"), model = text(exif, "Model");
        add(all, "Camera", model == null ? make : make == null || begins(model, make) ? model : make + " " + model);
        add(all, "Lens", text(exif, "LensModel"));
        add(all, "Exposure", exposure(exif));
        double flash = number(exif.apply("Flash"));
        if (flash >= 0) add(all, "Flash", ((int) flash & 1) == 1 ? "On" : "Off");
        add(all, "Title", text(exif, "ImageDescription"));
        add(all, "Artist", text(exif, "Artist"));
        add(all, "Copyright", text(exif, "Copyright"));
        add(all, "Software", text(exif, "Software"));
        if (place != null && Math.abs(place[0]) <= 90 && Math.abs(place[1]) <= 180 && (place[0] != 0 || place[1] != 0)) {
            double high = number(exif.apply("GPSAltitude"));
            String s = String.format(Locale.ROOT, "%.5f, %.5f", place[0], place[1]);
            all.add(new Fact("Place", high > 0 ? s + String.format(Locale.ROOT, "  ·  %.0f m high", high) : s, place));
        }
        return all;
    }

    private static void add(List<Fact> all, String name, String value) {
        if (value != null && !value.isEmpty()) all.add(new Fact(name, value, null));
    }

    private static boolean begins(String s, String with) {
        return s.regionMatches(true, 0, with, 0, with.length());
    }

    private static String text(Function<String, String> exif, String tag) {
        String s = exif.apply(tag);
        if (s == null) return null;
        s = s.replaceAll("\\p{Cntrl}+", " ").trim();
        return s.isEmpty() ? null : s.length() > MOST ? s.substring(0, MOST) + "…" : s;
    }

    private static String time(String s) {
        if (s == null) return null;
        try {
            return LocalDateTime.parse(s, EXIF).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT));
        } catch (DateTimeException e) {
            return s.startsWith("0000") ? null : s;
        }
    }

    private static String exposure(Function<String, String> exif) {
        List<String> parts = new ArrayList<>();
        double t = number(exif.apply("ExposureTime")), f = number(exif.apply("FNumber")), iso = number(exif.apply("PhotographicSensitivity")), mm = number(exif.apply("FocalLength")),
                film = number(exif.apply("FocalLengthIn35mmFilm"));
        if (iso <= 0) iso = number(exif.apply("ISOSpeedRatings"));
        if (t > 0) parts.add(t >= 0.3 ? plain(t) + " s" : "1/" + Math.round(1 / t) + " s");
        if (f > 0) parts.add("f/" + plain(f));
        if (iso > 0) parts.add("ISO " + Math.round(iso));
        if (mm > 0) parts.add(plain(mm) + " mm" + (film > 0 && Math.round(film) != Math.round(mm) ? " (like " + Math.round(film) + " mm)" : ""));
        return String.join("  ·  ", parts);
    }

    /** With one digit behind the point if it isn't 0. */
    private static String plain(double d) {
        long tenths = Math.round(d * 10);
        return tenths % 10 == 0 ? Long.toString(tenths / 10) : String.format(Locale.ROOT, "%.1f", tenths / 10.0);
    }

    /** A number, or a fraction such as 28/10. -1 if it is neither. */
    private static double number(String s) {
        if (s == null) return -1;
        try {
            int i = s.indexOf('/');
            double d = i < 0 ? Double.parseDouble(s) : Double.parseDouble(s.substring(0, i)) / Double.parseDouble(s.substring(i + 1));
            return Double.isNaN(d) || Double.isInfinite(d) || d > 1e9 ? -1 : d;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
