package dev.crossbeat.music;

import java.util.Random;

/**
 * The blurred artwork behind Now Playing. Every pixel stays under MAX luminance, so light text keeps
 * 4.5:1 and icons keep 3:1 over any artwork, a pure white one included. Plain Java.
 */
final class Backdrop {
    static final double MAX = 0.065;
    private static final double CEILING = 0.061;
    /** The blur works on a copy this many times smaller. */
    private static final int COARSE = 4;
    /** From the square root of linear light to a channel. The root spreads the dark levels out. */
    private static final float[] LEVEL = new float[2049];

    static {
        for (int i = 0; i < LEVEL.length; i++) {
            double root = i / (LEVEL.length - 1.0);
            LEVEL[i] = (float) Contrast.srgb(root * root);
        }
    }

    private Backdrop() {}

    /** Blurs the artwork, cropped to fill w by h, and darkens it. */
    static int[] render(int[] art, int aw, int ah, int w, int h) {
        int cw = Math.max(2, w / COARSE), ch = Math.max(2, h / COARSE);
        float[][] c = coarse(art, aw, ah, cw, ch);
        float[] scratch = new float[cw * ch];
        for (float[] channel : c) {
            for (int pass = 0; pass < 3; pass++) {
                blur(channel, scratch, cw, ch, Math.max(1, cw / 11), true);
                blur(scratch, channel, cw, ch, Math.max(1, cw / 11), false);
            }
        }
        for (int i = 0; i < cw * ch; i++) darken(c, i);
        // Less than one level of noise, so the dark gradients do not show bands.
        Random noise = new Random(7);
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0, Math.min(ch - 1.001f, (y + 0.5f) * ch / h - 0.5f)), v = fy - (int) fy;
            int row = (int) fy * cw;
            for (int x = 0; x < w; x++) {
                float fx = Math.max(0, Math.min(cw - 1.001f, (x + 0.5f) * cw / w - 0.5f)), u = fx - (int) fx, d = noise.nextFloat() - 0.5f;
                int i = row + (int) fx;
                out[y * w + x] = 0xFF000000 | level(between(c[0], i, cw, u, v), d) << 16
                        | level(between(c[1], i, cw, u, v), d) << 8 | level(between(c[2], i, cw, u, v), d);
            }
        }
        return out;
    }

    /** The artwork in linear light, cropped to w by h. */
    private static float[][] coarse(int[] art, int aw, int ah, int w, int h) {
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
        return c;
    }

    /** A little more color, and never more light than CEILING. */
    private static void darken(float[][] c, int i) {
        double r = c[0][i], g = c[1][i], b = c[2][i], lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        r = Math.max(0, lum + (r - lum) * 1.35);
        g = Math.max(0, lum + (g - lum) * 1.35);
        b = Math.max(0, lum + (b - lum) * 1.35);
        double k = CEILING / (0.2126 * r + 0.7152 * g + 0.0722 * b + 0.16);
        c[0][i] = (float) (r * k);
        c[1][i] = (float) (g * k);
        c[2][i] = (float) (b * k);
    }

    /** Between four neighbors in linear light, so it's never brighter than the brightest of them. */
    private static float between(float[] c, int i, int w, float u, float v) {
        float top = c[i] + (c[i + 1] - c[i]) * u, below = c[i + w] + (c[i + w + 1] - c[i + w]) * u;
        return top + (below - top) * v;
    }

    private static int level(float linear, float noise) {
        float root = (float) Math.sqrt(Math.max(0, Math.min(1, linear)));
        return Math.max(0, Math.min(255, Math.round(LEVEL[(int) (root * (LEVEL.length - 1) + 0.5f)] + noise)));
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
