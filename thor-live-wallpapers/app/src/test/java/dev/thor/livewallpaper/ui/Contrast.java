package dev.thor.livewallpaper.ui;

/** WCAG contrast. */
final class Contrast {
    /** Level AA for text. */
    static final double TEXT = 4.5;
    /** Level AA for icons, outlines and focus rings. */
    static final double SHAPE = 3.0;

    private Contrast() {
    }

    /** From 1, the same, to 21, black on white. Alpha is ignored. */
    static double of(int a, int b) {
        double x = luminance(a);
        double y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    static double luminance(int color) {
        return 0.2126 * linear((color >> 16) & 0xFF)
                + 0.7152 * linear((color >> 8) & 0xFF)
                + 0.0722 * linear(color & 0xFF);
    }

    private static double linear(int channel) {
        double c = channel / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
