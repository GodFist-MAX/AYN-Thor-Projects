package dev.crossbeat.music;

/**
 * The app's colors, tinted by the artwork that plays. Every surface has a fixed luminance and the
 * accent a least one, so text and icons stay readable whatever the artwork is. ToneTest checks every
 * pair the screens use. Plain Java.
 */
final class Tone {
    /** Text, quieter text, and the ink on accent fills. */
    static final int TEXT = 0xFFF6F7FB, SOFT = 0xFFBCC3D0, INK = 0xFF0B0D12;
    /** Errors and warnings, readable on every surface like the accent. */
    static final int WARN = 0xFFFFB454;
    /** The line around a cover. A cover that doesn't stand out from what is behind it by itself does so with this. */
    static final int EDGE = 0x96FFFFFF;

    private static final double BG = 0.0042, PANEL = 0.0092, CARD = 0.0175, HIGH = 0.036, OUTLINE = 0.33, ACCENT = 0.37;
    private static final double BRAND_HUE = 12;

    /** CrossBeat's own colors, for artwork without a color and before anything plays. */
    static final Tone BRAND = new Tone(224, 0.24, BRAND_HUE, 1);

    /** Behind everything, a panel on it, a card or row on that, and a highlighted or pressed one. */
    final int bg, panel, card, high;
    /** Outlines of fields, switches, and tracks: at least 3:1 on every surface and over the backdrop. */
    final int outline;
    /** Selected and playing things: text on any surface, or a fill under INK. */
    final int accent;

    private Tone(double hue, double sat, double accentHue, double accentSat) {
        bg = Contrast.tint(hue, sat, BG);
        panel = Contrast.tint(hue, sat, PANEL);
        card = Contrast.tint(hue, sat, CARD);
        high = Contrast.tint(hue, sat, HIGH);
        outline = Contrast.tint(hue, sat * 0.6, OUTLINE);
        int vivid = Contrast.hsl(accentHue, accentSat, 0.66);
        accent = Contrast.luminance(vivid) >= ACCENT ? vivid : Contrast.tint(accentHue, accentSat, ACCENT);
    }

    private Tone(Tone a, Tone b, float t) {
        bg = Contrast.mix(a.bg, b.bg, t);
        panel = Contrast.mix(a.panel, b.panel, t);
        card = Contrast.mix(a.card, b.card, t);
        high = Contrast.mix(a.high, b.high, t);
        outline = Contrast.mix(a.outline, b.outline, t);
        accent = Contrast.mix(a.accent, b.accent, t);
    }

    static Tone between(Tone a, Tone b, float t) {
        return t <= 0 ? a : t >= 1 ? b : new Tone(a, b, t);
    }

    /** From a small copy of the artwork: its strongest hue, or the brand's colors when it has none. */
    static Tone of(int[] pixels) {
        if (pixels == null || pixels.length == 0) return BRAND;
        double[] weight = new double[36], sat = new double[36], hsv = new double[3];
        double total = 0;
        for (int p : pixels) {
            Contrast.hsv(p, hsv);
            if (hsv[1] < 0.2 || hsv[2] < 0.16) continue;
            int bin = (int) (hsv[0] / 10) % 36;
            double w = Math.pow(hsv[1], 1.3) * Math.sqrt(hsv[2]);
            weight[bin] += w;
            sat[bin] += w * hsv[1];
            total += w;
        }
        if (total / pixels.length < 0.03) return BRAND;
        int best = 0;
        double most = -1;
        for (int i = 0; i < 36; i++) {
            double w = weight[i] + 0.6 * (weight[(i + 1) % 36] + weight[(i + 35) % 36]);
            if (w > most) {
                most = w;
                best = i;
            }
        }
        double shift = 0, near = 0, s = 0;
        for (int d = -1; d <= 1; d++) {
            int i = (best + d + 36) % 36;
            shift += weight[i] * d;
            near += weight[i];
            s += sat[i];
        }
        double hue = best * 10 + 5 + 10 * shift / near;
        s /= near;
        return new Tone(hue, Math.min(0.42, 0.16 + s * 0.3), hue, Math.max(0.62, Math.min(1, s + 0.15)));
    }
}
