package dev.thor.livewallpaper;

import dev.thor.lkd.FrameSource;

/** Waves of light that play while the library is empty. They are computed, so the app ships no clip. */
final class IdleClip implements FrameSource {
    private static final double TURN = Math.PI * 2;
    /** Color, height, waves across, laps per loop and width of each ribbon. */
    private static final double[][] RIBBONS = {
            {30, 110, 255, 0.20, 1.0, 1, 0.16},
            {40, 220, 255, 0.26, 1.5, -1, 0.07},
            {130, 100, 255, 0.17, 2.0, 2, 0.09},
    };

    private final int width;
    private final int height;
    private final int frames;

    IdleClip(int width, int height, int frames) {
        this.width = width;
        this.height = height;
        this.frames = frames;
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public int frameCount() {
        return frames;
    }

    @Override
    public void copyRgb(int frame, byte[] dst, int off) {
        double time = TURN * frame / frames;
        double[] middle = new double[RIBBONS.length];
        for (int x = 0; x < width; x++) {
            double across = x / (double) width;
            double ends = Math.sin(Math.PI * (x + 0.5) / width);
            for (int i = 0; i < RIBBONS.length; i++) {
                double[] r = RIBBONS[i];
                middle[i] = 0.5 + r[3] * Math.sin(TURN * across * r[4] + time * r[5])
                        + 0.06 * Math.sin(TURN * across * 3 - time * r[5]);
            }
            for (int y = 0; y < height; y++) {
                double down = (y + 0.5) / height;
                double red = 2;
                double green = 6;
                double blue = 18;
                for (int i = 0; i < RIBBONS.length; i++) {
                    double[] r = RIBBONS[i];
                    double away = (down - middle[i]) / r[6];
                    double light = ends / (1 + away * away * 6);
                    red += r[0] * light;
                    green += r[1] * light;
                    blue += r[2] * light;
                }
                int at = off + (y * width + x) * 3;
                dst[at] = (byte) Math.min(255, (int) red);
                dst[at + 1] = (byte) Math.min(255, (int) green);
                dst[at + 2] = (byte) Math.min(255, (int) blue);
            }
        }
    }
}
