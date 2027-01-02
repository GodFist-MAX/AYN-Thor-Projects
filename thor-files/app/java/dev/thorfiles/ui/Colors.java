package dev.thorfiles.ui;

/**
 * Colors as 0xAARRGGBB, and the contrast between them as WCAG 2 measures it: from 1 (the same) to 21 (black on white).
 * Text and icons need at least {@link #TEXT}.
 */
public final class Colors {
    /** The least contrast of text and icons against what is behind them. */
    public static final double TEXT = 4.5;
    /** The least contrast of other things that have to be seen, such as the edge of a text field. */
    public static final double SHAPE = 3;

    private static final double[] LINEAR = new double[256];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            LINEAR[i] = c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
        }
    }

    private Colors() {
    }

    public static double luminance(int c) {
        return 0.2126 * LINEAR[c >> 16 & 255] + 0.7152 * LINEAR[c >> 8 & 255] + 0.0722 * LINEAR[c & 255];
    }

    /** Both colors have to be solid. Put a translucent one {@link #over} what is behind it first. */
    public static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /** What one sees when the first color, which may be translucent, lies on the solid second one. */
    public static int over(int top, int below) {
        int a = top >>> 24;
        int r = mix255(top >> 16 & 255, below >> 16 & 255, a);
        int g = mix255(top >> 8 & 255, below >> 8 & 255, a);
        int b = mix255(top & 255, below & 255, a);
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    private static int mix255(int top, int below, int a) {
        return (top * a + below * (255 - a) + 127) / 255;
    }

    /** The color with another opacity, from 0 to 1. */
    public static int alpha(int c, double opacity) {
        return (int) Math.round(Math.max(0, Math.min(1, opacity)) * 255) << 24 | c & 0xFFFFFF;
    }

    /** A color between two others, as the eye sees it: 0 is the first one, 1 the second. */
    public static int mix(int from, int to, double part) {
        double[] a = lab(from), b = lab(to);
        for (int i = 0; i < 3; i++) a[i] += (b[i] - a[i]) * part;
        return rgb(a);
    }

    /** The wanted color, made only as much lighter or darker as it takes to be readable on this background. */
    public static int readable(int wanted, int background, double ratio) {
        return readable(wanted, ratio, background);
    }

    /**
     * The same for a color that is used on several backgrounds: readable on all of them, if they are close enough to
     * each other for that. Otherwise the best there is. On a single background, 4.5 is always possible.
     */
    public static int readable(int wanted, double ratio, int... backgrounds) {
        int solid = wanted | 0xFF000000;
        if (worst(solid, backgrounds) >= ratio) return solid;
        int light = toward(solid, 0xFFFFFFFF, ratio, backgrounds), dark = toward(solid, 0xFF000000, ratio, backgrounds);
        boolean lightWorks = worst(light, backgrounds) >= ratio, darkWorks = worst(dark, backgrounds) >= ratio;
        if (lightWorks && darkWorks) return distance(solid, light) <= distance(solid, dark) ? light : dark;
        if (lightWorks || darkWorks) return lightWorks ? light : dark;
        return worst(light, backgrounds) >= worst(dark, backgrounds) ? light : dark;
    }

    private static int toward(int from, int end, double ratio, int[] backgrounds) {
        double no = 0, yes = 1;
        for (int i = 0; i < 12; i++) {
            double mid = (no + yes) / 2;
            if (worst(mix(from, end, mid), backgrounds) >= ratio) yes = mid;
            else no = mid;
        }
        return yes == 1 ? end : mix(from, end, yes);
    }

    /** The contrast against the background where it is the lowest. */
    public static double worst(int c, int... backgrounds) {
        double w = 21;
        for (int b : backgrounds) w = Math.min(w, contrast(c, b));
        return w;
    }

    private static double distance(int a, int b) {
        double[] x = lab(a), y = lab(b);
        return Math.hypot(Math.hypot(x[0] - y[0], x[1] - y[1]), x[2] - y[2]);
    }

    /** Lightness from 0 to 1, as the eye sees it. */
    public static double lightness(int c) {
        return lab(c)[0];
    }

    /** The color with another lightness and as much of its tint as fits. */
    public static int withLightness(int c, double lightness) {
        double[] x = lab(c);
        x[0] = lightness;
        return withLightness(x);
    }

    private static int withLightness(double[] x) {
        for (int i = 0; i < 20 && !fits(x); i++) {
            x[1] *= 0.9;
            x[2] *= 0.9;
        }
        return rgb(x);
    }

    /** A color from its lightness (0 to 1), its strength (0 gray, 0.15 strong) and its place on the color wheel (degrees). */
    public static int tone(double lightness, double strength, double hue) {
        double h = Math.toRadians(hue);
        double[] x = {lightness, strength * Math.cos(h), strength * Math.sin(h)};
        return withLightness(x);
    }

    /** How different two colors look: about 0.02 is just visible, 0.15 can't be mixed up. */
    public static double difference(int a, int b) {
        return distance(a, b);
    }

    // Björn Ottosson's Oklab: equal steps in it look equally large, whatever the color.

    private static double[] lab(int c) {
        double r = LINEAR[c >> 16 & 255], g = LINEAR[c >> 8 & 255], b = LINEAR[c & 255];
        double l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
        double m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
        double s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
        return new double[] {
                0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
                1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
                0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s};
    }

    private static double[] linear(double[] x) {
        double l = x[0] + 0.3963377774 * x[1] + 0.2158037573 * x[2];
        double m = x[0] - 0.1055613458 * x[1] - 0.0638541728 * x[2];
        double s = x[0] - 0.0894841775 * x[1] - 1.2914855480 * x[2];
        l = l * l * l;
        m = m * m * m;
        s = s * s * s;
        return new double[] {
                4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s};
    }

    private static boolean fits(double[] x) {
        for (double v : linear(x)) {
            if (v < -0.001 || v > 1.001) return false;
        }
        return true;
    }

    private static int rgb(double[] x) {
        int c = 0xFF;
        for (double v : linear(x)) {
            double e = v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
            c = c << 8 | (int) Math.round(Math.max(0, Math.min(1, e)) * 255);
        }
        return c;
    }
}
