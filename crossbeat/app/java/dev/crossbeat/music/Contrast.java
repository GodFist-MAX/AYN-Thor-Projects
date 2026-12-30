package dev.crossbeat.music;

/** WCAG 2.1 contrast and color conversions on 0xAARRGGBB ints. Plain Java, so the tests run on any JVM. */
final class Contrast {
    /** The least contrast for text, and for icons, outlines, and the focus ring. */
    static final double TEXT = 4.5, ICON = 3;

    private static final double[] LINEAR = new double[256];

    static {
        for (int i = 0; i < 256; i++) {
            double v = i / 255.0;
            LINEAR[i] = v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
    }

    private Contrast() {}

    /** One 0-255 channel in linear light, 0 to 1. */
    static double linear(int channel) {
        return LINEAR[channel & 255];
    }

    /** Linear light back to a 0-255 channel. */
    static double srgb(double v) {
        if (v <= 0) return 0;
        if (v >= 1) return 255;
        return 255 * (v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055);
    }

    static double luminance(int c) {
        return 0.2126 * linear(c >> 16) + 0.7152 * linear(c >> 8) + 0.0722 * linear(c);
    }

    static double ratio(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** A translucent color drawn over an opaque one, the way the screen blends it. */
    static int over(int top, int bottom) {
        int a = top >>> 24;
        return 0xFF000000 | blend(top >> 16, bottom >> 16, a) << 16 | blend(top >> 8, bottom >> 8, a) << 8 | blend(top, bottom, a);
    }

    private static int blend(int top, int bottom, int a) {
        return ((top & 255) * a + (bottom & 255) * (255 - a) + 127) / 255;
    }

    static int alpha(int c, float a) {
        return Math.round(255 * Math.max(0, Math.min(1, a))) << 24 | c & 0xFFFFFF;
    }

    /** Between two opaque colors in linear light, so the luminance never leaves the range between them. */
    static int mix(int a, int b, float t) {
        if (t <= 0) return a;
        if (t >= 1) return b;
        return 0xFF000000 | mixed(a >> 16, b >> 16, t) << 16 | mixed(a >> 8, b >> 8, t) << 8 | mixed(a, b, t);
    }

    private static int mixed(int a, int b, float t) {
        double x = linear(a), y = linear(b);
        return (int) Math.round(srgb(x + (y - x) * t));
    }

    /** Hue in degrees, saturation and lightness 0 to 1. */
    static int hsl(double h, double s, double l) {
        double c = (1 - Math.abs(2 * l - 1)) * s, hp = ((h % 360) + 360) % 360 / 60, x = c * (1 - Math.abs(hp % 2 - 1)), m = l - c / 2;
        double r = hp < 1 || hp >= 5 ? c : hp < 2 || hp >= 4 ? x : 0;
        double g = hp >= 1 && hp < 3 ? c : hp < 4 && hp >= 3 || hp < 1 ? x : 0;
        double b = hp >= 3 && hp < 5 ? c : hp >= 5 || hp >= 2 && hp < 3 ? x : 0;
        return 0xFF000000 | channel(r + m) << 16 | channel(g + m) << 8 | channel(b + m);
    }

    private static int channel(double v) {
        return (int) Math.round(255 * Math.max(0, Math.min(1, v)));
    }

    /** The color of this hue and saturation whose luminance is closest to the target from above. */
    static int tint(double hue, double sat, double luminance) {
        double lo = 0, hi = 1;
        for (int i = 0; i < 24; i++) {
            double mid = (lo + hi) / 2;
            if (luminance(hsl(hue, sat, mid)) < luminance) lo = mid;
            else hi = mid;
        }
        return hsl(hue, sat, hi);
    }

    /** Hue, saturation, and value of a color: degrees, 0 to 1, 0 to 1. */
    static void hsv(int c, double[] out) {
        int r = c >> 16 & 255, g = c >> 8 & 255, b = c & 255;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
        double h = 0;
        if (d > 0) {
            if (max == r) h = 60.0 * (g - b) / d;
            else if (max == g) h = 120 + 60.0 * (b - r) / d;
            else h = 240 + 60.0 * (r - g) / d;
            if (h < 0) h += 360;
        }
        out[0] = h;
        out[1] = max == 0 ? 0 : (double) d / max;
        out[2] = max / 255.0;
    }
}
