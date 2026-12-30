package dev.crossbeat.music;

import java.util.Map;
import java.util.Random;

final class BackdropTest extends Test {
    private static final int SIDE = 48, W = 160, H = 90;

    void staysDarkEnoughForTextOverAnyArtwork() {
        for (Map.Entry<String, int[]> c : ToneTest.covers().entrySet()) {
            for (int p : Backdrop.render(c.getValue(), SIDE, SIDE, W, H)) {
                atLeast(-Backdrop.MAX, -Contrast.luminance(p), "the backdrop of a cover in " + c.getKey());
                eq(0xFF, p >>> 24);
            }
        }
    }

    /** Also where a bright spot is all there is. */
    void brightSpotsStayDark() {
        int[] art = new int[SIDE * SIDE];
        for (int color : new int[]{0xFFFFFFFF, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF00FF}) {
            for (int i = 0; i < art.length; i++) {
                boolean spot = Math.hypot(i % SIDE - 24, i / SIDE - 24) < 14;
                art[i] = spot ? color : 0xFF000000;
            }
            for (int p : Backdrop.render(art, SIDE, SIDE, W, H)) atLeast(-Backdrop.MAX, -Contrast.luminance(p), "a spot");
        }
    }

    void showsTheArtworksColors() {
        int[] art = new int[SIDE * SIDE];
        for (int i = 0; i < art.length; i++) art[i] = i % SIDE < SIDE / 2 ? 0xFFE02020 : 0xFF2040E0;
        int[] b = Backdrop.render(art, SIDE, SIDE, W, H);
        int left = b[W * H / 2 + 4], right = b[W * H / 2 + W - 5];
        yes((left >> 16 & 255) > (left & 255) + 40);
        yes((right & 255) > (right >> 16 & 255) + 40);
    }

    void takesArtworkOfAnyShape() {
        Random r = new Random(2);
        for (int[] size : new int[][]{{1, 1}, {1, 200}, {300, 2}, {33, 47}}) {
            int[] art = new int[size[0] * size[1]];
            for (int i = 0; i < art.length; i++) art[i] = 0xFF000000 | r.nextInt(0x1000000);
            eq(W * H, Backdrop.render(art, size[0], size[1], W, H).length);
        }
    }
}
