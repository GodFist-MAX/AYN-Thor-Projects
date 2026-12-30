package dev.crossbeat.music;

import java.util.Random;

/**
 * The blurred artwork behind Now Playing. Every pixel stays under MAX luminance, so light text keeps
 * 4.5:1 and icons keep 3:1 over any artwork, a pure white one included. Plain Java.
 */
final class Backdrop {
    static final double MAX = 0.065;
    private static final double CEILING = 0.061;

    private Backdrop() {}

    /** Blurs the artwork, cropped to fill w by h, and darkens it. */
    static int[] render(int[] art, int aw, int ah, int w, int h) {
        float[][] c = new float[3][w * h];
        double scale = Math.min((double) aw / w, (double) ah / h), x0 = (aw - w * scale) / 2, y0 = (ah - h * scale) / 2;
        for (int y = 0; y < h; y++) {
            int sy = Math.min(ah - 1, (int) (y0 + (y + 0.5) * scale));
            for (int x = 0; x < w; x++) {
                int p = art[sy * aw + Math.min(aw - 1, (int) (x0 + (x + 0.5) * scale))], i = y * w + x;
                c[0][i] = (float) Contrast.linear(p >> 16);
                c[1][i] = (float) Contrast.linear(p >> 8);
                c[2][i] = (float) Contrast.linear(p);
            }
        }
        float[] scratch = new float[w * h];
        for (float[] channel : c) {
            for (int pass = 0; pass < 3; pass++) {
                blur(channel, scratch, w, h, Math.max(1, w / 11), true);
                blur(scratch, channel, w, h, Math.max(1, w / 11), false);
            }
        }
        // Less than one level of noise, so the dark gradients do not show bands.
        Random noise = new Random(7);
        int[] out = new int[w * h];
        for (int i = 0; i < out.length; i++) {
            double r = c[0][i], g = c[1][i], b = c[2][i], lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            r = Math.max(0, lum + (r - lum) * 1.35);
            g = Math.max(0, lum + (g - lum) * 1.35);
            b = Math.max(0, lum + (b - lum) * 1.35);
            lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            double k = CEILING / (lum + 0.16), d = noise.nextDouble() - 0.5;
            out[i] = 0xFF000000 | level(r * k, d) << 16 | level(g * k, d) << 8 | level(b * k, d);
        }
        return out;
    }

    private static int level(double linear, double noise) {
        return (int) Math.max(0, Math.min(255, Math.round(Contrast.srgb(linear) + noise)));
    }

    /** One box blur along x or y, edges repeated. */
    private static void blur(float[] in, float[] out, int w, int h, int radius, boolean across) {
        int lines = across ? h : w, n = across ? w : h, step = across ? 1 : w, next = across ? w : 1;
        float share = 1f / (2 * radius + 1);
        for (int line = 0; line < lines; line++) {
            int at = line * next;
            float sum = 0;
            for (int k = -radius; k <= radius; k++) sum += in[at + Math.max(0, Math.min(n - 1, k)) * step];
            for (int i = 0; i < n; i++) {
                out[at + i * step] = sum * share;
                sum += in[at + Math.min(n - 1, i + radius + 1) * step] - in[at + Math.max(0, i - radius) * step];
            }
        }
    }
}
