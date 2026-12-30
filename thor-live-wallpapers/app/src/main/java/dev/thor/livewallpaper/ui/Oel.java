package dev.thor.livewallpaper.ui;

/**
 * The picker's colors.
 *
 * <p>Text and icons are only drawn on one of the opaque surfaces below, never straight on a clip.
 * A clip can be any color, so nothing here depends on what a clip looks like. The tests hold every
 * text color to a WCAG contrast of 4.5:1 on each surface it is used on.
 */
public final class Oel {
    // Surfaces. All opaque.
    public static final int VOID = 0xFF02050B;
    public static final int GLASS = 0xFF030A15;
    public static final int PLATE = 0xFF0A1728;
    public static final int PLATE_LIT = 0xFF11365F;
    public static final int CYAN = 0xFF63E6FF;
    public static final int AMBER = 0xFFFFC44D;

    // Text and icons.
    public static final int INK = 0xFFF5FAFF;
    public static final int SOFT = 0xFFB9CDE6;
    public static final int NIGHT = 0xFF03101D;
    public static final int ROSE = 0xFFFF9C8F;

    // Decoration. Never used for text.
    public static final int EDGE = 0xFF5288C1;
    public static final int BLUE = 0xFF1F7BFF;
    public static final int VIOLET = 0xFF8A6BFF;
    public static final int UNLIT = 0xFF10243D;

    private Oel() {
    }

    /** The same color with another opacity, 0 to 1. */
    public static int fade(int color, float alpha) {
        int a = Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static int mix(int from, int to, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int out = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = (from >>> shift) & 0xFF;
            int b = (to >>> shift) & 0xFF;
            out |= Math.round(a + (b - a) * k) << shift;
        }
        return out;
    }
}
