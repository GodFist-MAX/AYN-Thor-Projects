package dev.crosswave.launcher;

/**
 * The soft light around a small .lkd clip. A pixel takes in some of the light beside it, and the
 * darker it is the more it takes: light spills into the dark, while a bright area keeps the
 * clip's own color and detail. It is worked out once, when the clip loads, so that drawing a
 * frame costs the GPU one texture read for each pixel.
 */
final class LkdGlow {
    /** The old car displays were at most this tall. A bigger clip is a picture, and is left as it is. */
    private static final int TALLEST = 80;
    private static final float STRENGTH = 0.35f;

    private LkdGlow() {
    }

    static void add(LkdFile clip) {
        if (clip.height > TALLEST) return;
        int row = clip.width * 3, size = clip.frameBytes();
        byte[] was = new byte[size];
        for (int base = 0; base < clip.rgb.length; base += size) {
            System.arraycopy(clip.rgb, base, was, 0, size);
            for (int y = 0; y < clip.height; y++) {
                int up = y > 0 ? -row : 0, down = y < clip.height - 1 ? row : 0;
                for (int x = 0; x < clip.width; x++) {
                    int before = x > 0 ? -3 : 0, after = x < clip.width - 1 ? 3 : 0;
                    int at = y * row + x * 3;
                    int brightest = Math.max(was[at] & 255, Math.max(was[at + 1] & 255, was[at + 2] & 255));
                    float take = STRENGTH * (255 - brightest) / 255f;
                    for (int c = at; c < at + 3; c++) {
                        int own = was[c] & 255;
                        float beside = ((was[c + before] & 255) + (was[c + after] & 255)
                                + (was[c + up] & 255) + (was[c + down] & 255)) / 4f;
                        if (beside > own) clip.rgb[base + c] = (byte) Math.round(own + take * (beside - own));
                    }
                }
            }
        }
    }
}
