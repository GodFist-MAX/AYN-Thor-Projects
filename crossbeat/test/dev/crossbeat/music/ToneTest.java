package dev.crossbeat.music;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Text keeps 4.5:1 and icons, outlines, and the highlight 3:1 on every surface, whatever artwork colors it. */
final class ToneTest extends Test {
    private static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF000000, SIDE = 48;

    /** Small copies of made-up covers, as {@link Tone#of} gets them. */
    static Map<String, int[]> covers() {
        Map<String, int[]> out = new LinkedHashMap<>();
        out.put("white", plain(WHITE));
        out.put("black", plain(BLACK));
        for (int gray = 32; gray < 256; gray += 32) out.put("gray " + gray, plain(0xFF000000 | gray * 0x010101));
        for (int hue = 0; hue < 360; hue += 15) {
            out.put("bright " + hue, plain(Contrast.hsl(hue, 1, 0.5)));
            out.put("dark " + hue, plain(Contrast.hsl(hue, 1, 0.12)));
            out.put("pale " + hue, plain(Contrast.hsl(hue, 0.5, 0.9)));
        }
        int[] halves = plain(WHITE), noise = new int[SIDE * SIDE];
        for (int i = 0; i < halves.length / 2; i++) halves[i] = BLACK;
        Random r = new Random(1);
        for (int i = 0; i < noise.length; i++) noise[i] = 0xFF000000 | r.nextInt(0x1000000);
        out.put("black over white", halves);
        out.put("noise", noise);
        return out;
    }

    private static int[] plain(int color) {
        int[] p = new int[SIDE * SIDE];
        Arrays.fill(p, color);
        return p;
    }

    void everySurfaceKeepsItsTextReadable() {
        check("brand", Tone.BRAND);
        for (Map.Entry<String, int[]> c : covers().entrySet()) check(c.getKey(), Tone.of(c.getValue()));
    }

    void theFadeBetweenTwoCoversDoesToo() {
        List<Tone> tones = new ArrayList<>();
        tones.add(Tone.BRAND);
        for (int hue = 0; hue < 360; hue += 45) tones.add(Tone.of(plain(Contrast.hsl(hue, 1, 0.5))));
        for (Tone a : tones) for (Tone b : tones) {
            for (int i = 1; i < 10; i++) check("a fade", Tone.between(a, b, i / 10f));
        }
    }

    private static void check(String cover, Tone t) {
        for (int surface : new int[]{t.bg, t.panel, t.card, t.high}) {
            text(cover, Tone.TEXT, surface);
            text(cover, Tone.SOFT, surface);
            text(cover, Tone.WARN, surface);
            text(cover, t.accent, surface);
            icon(cover, t.outline, surface);
            icon(cover, WHITE, surface);
        }
        // Labels on filled buttons, also while one is pressed.
        text(cover, Tone.INK, t.accent);
        text(cover, Tone.INK, Contrast.mix(t.accent, WHITE, 0.35f));
        // The highlight is a white ring with a dark one inside, for buttons in the accent's color.
        icon(cover, WHITE, Tone.INK);
        icon(cover, Tone.INK, t.accent);
        // The bar of a song against the part that is still to come.
        for (int behind : new int[]{over(Backdrop.MAX), BLACK}) {
            text(cover, Tone.TEXT, behind);
            text(cover, Tone.SOFT, behind);
            icon(cover, Tone.WARN, behind);
            icon(cover, t.accent, behind);
            icon(cover, t.outline, behind);
        }
    }

    /** A cover stands out from what is behind it by itself or by the line around it. */
    void everyCoverHasAnEdge() {
        for (int gray = 0; gray < 256; gray++) {
            int cover = 0xFF000000 | gray * 0x010101, line = Contrast.over(Tone.EDGE, cover);
            for (int i = 0; i <= 10; i++) {
                int behind = over(Backdrop.MAX * i / 10);
                atLeast(Contrast.ICON, Math.max(Contrast.ratio(cover, behind), Contrast.ratio(line, behind)), "a cover of gray " + gray);
            }
        }
    }

    void coversWithoutAColorGetTheBrands() {
        eq(Tone.BRAND, Tone.of(plain(WHITE)));
        eq(Tone.BRAND, Tone.of(plain(BLACK)));
        eq(Tone.BRAND, Tone.of(plain(0xFF808080)));
        eq(Tone.BRAND, Tone.of(new int[0]));
        eq(Tone.BRAND, Tone.of(null));
    }

    void theAccentFollowsTheStrongestHue() {
        for (int hue = 5; hue < 360; hue += 10) {
            int[] cover = plain(WHITE);
            for (int i = 0; i < cover.length / 3; i++) cover[i] = Contrast.hsl(hue, 0.9, 0.5);
            double[] hsv = new double[3];
            Contrast.hsv(Tone.of(cover).accent, hsv);
            double off = Math.abs(hsv[0] - hue);
            atLeast(-12, -Math.min(off, 360 - off), "the accent for a hue of " + hue);
        }
    }

    /** A gray that is just this bright. */
    private static int over(double luminance) {
        return Contrast.tint(0, 0, luminance);
    }

    private static void text(String cover, int ink, int behind) {
        atLeast(Contrast.TEXT, Contrast.ratio(ink, behind), pair(cover, ink, behind));
    }

    private static void icon(String cover, int ink, int behind) {
        atLeast(Contrast.ICON, Contrast.ratio(ink, behind), pair(cover, ink, behind));
    }

    private static String pair(String cover, int ink, int behind) {
        return String.format("%s: %08X on %08X", cover, ink, behind);
    }
}
