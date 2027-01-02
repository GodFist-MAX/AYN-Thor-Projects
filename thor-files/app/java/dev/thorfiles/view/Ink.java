package dev.thorfiles.view;

/** Colors that can be read: how far two are apart, and the nearest one to a wish that stands out enough. */
public final class Ink {
    /** What text and icons need at least. */
    public static final double LEAST = 4.5;

    private Ink() {
    }

    private static double line(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** How bright a color is to the eye, from 0 to 1. Alpha doesn't count. */
    public static double light(int c) {
        return 0.2126 * line(c >> 16 & 255) + 0.7152 * line(c >> 8 & 255) + 0.0722 * line(c & 255);
    }

    /** From 1 to 21. */
    public static double contrast(int a, int b) {
        double x = light(a), y = light(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** What is seen of a color with some alpha in front of an opaque one. */
    public static int over(int front, int back) {
        int a = front >>> 24, out = 0xFF;
        for (int s = 16; s >= 0; s -= 8) out = out << 8 | ((front >> s & 255) * a + (back >> s & 255) * (255 - a) + 127) / 255;
        return out;
    }

    /** As much of b as the share says, and a for the rest. */
    public static int mix(int a, int b, double share) {
        int out = 0xFF;
        for (int s = 16; s >= 0; s -= 8) out = out << 8 | (int) Math.round((a >> s & 255) * (1 - share) + (b >> s & 255) * share);
        return out;
    }

    /** The wanted color if it can be read on all of these, or else the nearest lighter or darker one that can. */
    public static int readable(int wanted, double least, int... on) {
        wanted |= 0xFF000000;
        if (reads(wanted, least, on)) return wanted;
        int white = toward(wanted, 0xFFFFFFFF, least, on), black = toward(wanted, 0xFF000000, least, on);
        boolean w = reads(white, least, on), b = reads(black, least, on);
        if (w && b) return Math.abs(light(white) - light(wanted)) <= Math.abs(light(black) - light(wanted)) ? white : black;
        if (w || b) return w ? white : black;
        return worst(0xFFFFFFFF, on) >= worst(0xFF000000, on) ? 0xFFFFFFFF : 0xFF000000;
    }

    private static int toward(int from, int to, double least, int... on) {
        double low = 0, high = 1;
        for (int i = 0; i < 12; i++) {
            double m = (low + high) / 2;
            if (reads(mix(from, to, m), least, on)) high = m;
            else low = m;
        }
        return mix(from, to, high);
    }

    private static boolean reads(int c, double least, int... on) {
        return worst(c, on) >= least;
    }

    /** The smallest contrast with any of them. */
    public static double worst(int c, int... on) {
        double w = 21;
        for (int o : on) w = Math.min(w, contrast(c, o));
        return w;
    }
}
