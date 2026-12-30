package dev.thor.lkd;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class FitTest {
    private static final float EPS = 0.02f;
    /** Pioneer sizes, what people import, and shapes no screen has. */
    private static final int[][] SIZES = {
            {256, 64}, {256, 48}, {192, 48}, {128, 33}, {96, 96}, {64, 66}, {320, 180}, {640, 360}, {1240, 1080}, {1920, 1080},
            {1080, 1920}, {1920, 2160}, {1920, 480}, {1, 1}, {1920, 1}, {1, 1920}, {7, 5}
    };
    private static final int[][] VIEWS = {{1920, 1080}, {1240, 1080}, {1240, 756}, {1, 1}};
    private static final Fit.Scale[] FILLS = {Fit.Scale.STRETCH, Fit.Scale.CROP};

    @Test
    public void letterboxKeepsAWideStrip() {
        Fit.Quad q = Fit.place(256, 64, 1920, 1080, Fit.Crop.FIT);
        // scale = min(1920/256, 1080/64) = 7.5, so the frame uses the full width and sits in the middle.
        assertNear(-1f, q.left);
        assertNear(1f, q.right);
        assertNear(0f, q.u0);
        assertNear(1f, q.u1);
        assertNear(0f, q.v0);
        assertNear(1f, q.v1);
        float band = (1080f - 64f * 7.5f) / 2f / 1080f;
        assertNear(1f - band * 2f, q.top);
        assertNear(-q.top, q.bottom);
    }

    @Test
    public void spanSplitsTheLetterboxedCanvas() {
        Fit.Quad top = Fit.place(256, 64, 1920, 1080, Fit.Crop.SPAN_TOP);
        Fit.Quad bottom = Fit.place(256, 64, 1240, 1080, Fit.Crop.SPAN_BOTTOM);
        assertNear(-1f, top.left);
        assertNear(1f, top.right);
        // The strip is letterboxed onto 1920x2160 at scale 7.5, so it occupies y 840..1320.
        // The top panel (y 0..1080) shows black, then the upper half of the strip.
        assertNear(0f, top.u0);
        assertNear(1f, top.u1);
        assertNear((0f - 840f) / 480f, top.v0);
        assertNear((1080f - 840f) / 480f, top.v1);
        // The bottom panel is the centered 1240 of y 1080..2160, which starts at the strip's midline.
        assertNear(340f / 1920f, bottom.u0);
        assertNear(1580f / 1920f, bottom.u1);
        assertNear(0.5f, bottom.v0);
        assertNear((2160f - 840f) / 480f, bottom.v1);
    }

    @Test
    public void displayIdsPickTheWindow() {
        assertEquals(Fit.Crop.FIT, Fit.Crop.forDisplay(false, 0));
        assertEquals(Fit.Crop.FIT, Fit.Crop.forDisplay(false, 4));
        assertEquals(Fit.Crop.SPAN_TOP, Fit.Crop.forDisplay(true, 0));
        assertEquals(Fit.Crop.SPAN_BOTTOM, Fit.Crop.forDisplay(true, 4));
        assertEquals(Fit.Crop.SPAN_TOP, Fit.Crop.forDisplay(true, 2));
    }

    @Test
    public void aFilledScreenHasNoBars() {
        for (int[] size : SIZES) {
            for (Fit.Scale scale : FILLS) {
                for (int[] view : VIEWS) covers(size, view, Fit.Crop.FIT, scale);
                covers(size, VIEWS[0], Fit.Crop.SPAN_TOP, scale);
                covers(size, VIEWS[1], Fit.Crop.SPAN_BOTTOM, scale);
            }
        }
    }

    /** The quad is the whole screen, so a bar could only come from outside the frame. */
    private static void covers(int[] size, int[] view, Fit.Crop crop, Fit.Scale scale) {
        Fit.Quad q = Fit.place(size[0], size[1], view[0], view[1], crop, scale);
        String at = name(size) + " on " + name(view) + ' ' + crop + ' ' + scale;
        assertTrue(at + " covers the screen", q.left == -1f && q.right == 1f && q.bottom == -1f && q.top == 1f);
        assertTrue(at + " stays in the frame", q.u0 >= 0f && q.v0 >= 0f && q.u1 <= 1f && q.v1 <= 1f);
        assertTrue(at + " shows something", q.u0 < q.u1 && q.v0 < q.v1);
    }

    @Test
    public void stretchShowsAllOfTheFrame() {
        for (int[] size : SIZES) {
            for (int[] view : VIEWS) {
                Fit.Quad q = Fit.place(size[0], size[1], view[0], view[1], Fit.Crop.FIT, Fit.Scale.STRETCH);
                assertTrue(name(size), q.u0 == 0f && q.v0 == 0f && q.u1 == 1f && q.v1 == 1f);
            }
            Fit.Quad top = Fit.place(size[0], size[1], 1920, 1080, Fit.Crop.SPAN_TOP, Fit.Scale.STRETCH);
            Fit.Quad bottom = Fit.place(size[0], size[1], 1240, 1080, Fit.Crop.SPAN_BOTTOM, Fit.Scale.STRETCH);
            assertTrue(name(size), top.u0 == 0f && top.u1 == 1f && top.v0 == 0f && bottom.v1 == 1f);
        }
    }

    @Test
    public void cropKeepsTheShapeAndCutsOneWayOnly() {
        for (int[] size : SIZES) {
            for (int[] view : VIEWS) {
                Fit.Quad q = Fit.place(size[0], size[1], view[0], view[1], Fit.Crop.FIT, Fit.Scale.CROP);
                sameShape(q, size, view);
                assertTrue(name(size) + " loses nothing the other way", q.u1 - q.u0 == 1f || q.v1 - q.v0 == 1f);
                assertEquals("the same on both sides", 1f, q.u0 + q.u1, 1e-6f);
                assertEquals("the same above and below", 1f, q.v0 + q.v1, 1e-6f);
            }
            sameShape(Fit.place(size[0], size[1], 1920, 1080, Fit.Crop.SPAN_TOP, Fit.Scale.CROP), size, VIEWS[0]);
            sameShape(Fit.place(size[0], size[1], 1240, 1080, Fit.Crop.SPAN_BOTTOM, Fit.Scale.CROP), size, VIEWS[1]);
        }
    }

    private static void sameShape(Fit.Quad q, int[] size, int[] view) {
        double across = view[0] / ((double) (q.u1 - q.u0) * size[0]);
        double down = view[1] / ((double) (q.v1 - q.v0) * size[1]);
        assertEquals(name(size) + " on " + name(view), 1, across / down, 0.002);
    }

    /** The bottom screen is narrower, and centered under the top one. */
    @Test
    public void theHalvesOfAFilledSpanLineUp() {
        for (int[] size : SIZES) {
            for (Fit.Scale scale : FILLS) {
                Fit.Quad top = Fit.place(size[0], size[1], 1920, 1080, Fit.Crop.SPAN_TOP, scale);
                Fit.Quad bottom = Fit.place(size[0], size[1], 1240, 1080, Fit.Crop.SPAN_BOTTOM, scale);
                String at = name(size) + ' ' + scale;
                assertEquals(at + " goes on where the top screen ends", top.v1, bottom.v0, 0f);
                assertEquals(at + " is as tall on both", top.v1 - top.v0, bottom.v1 - bottom.v0, 1e-6f);
                float perPixel = (top.u1 - top.u0) / 1920f;
                assertEquals(at + " left edge", top.u0 + 340f * perPixel, bottom.u0, 1e-6f);
                assertEquals(at + " right edge", top.u0 + 1580f * perPixel, bottom.u1, 1e-6f);
            }
        }
    }

    /** Crosswave can take this library without setting a scale. */
    @Test
    public void withoutAScaleItIsStillTheLetterbox() {
        for (int[] size : SIZES) {
            for (Fit.Crop crop : Fit.Crop.values()) {
                int[] view = crop == Fit.Crop.SPAN_BOTTOM ? VIEWS[1] : VIEWS[0];
                Fit.Quad before = Fit.place(size[0], size[1], view[0], view[1], crop);
                for (Fit.Scale scale : new Fit.Scale[]{null, Fit.Scale.LETTERBOX}) {
                    same(before, Fit.place(size[0], size[1], view[0], view[1], crop, scale));
                }
            }
        }
    }

    private static void same(Fit.Quad a, Fit.Quad b) {
        assertTrue(a.left == b.left && a.right == b.right && a.bottom == b.bottom && a.top == b.top);
        assertTrue(a.u0 == b.u0 && a.v0 == b.v0 && a.u1 == b.u1 && a.v1 == b.v1);
    }

    @Test
    public void aWideClipInNumbers() {
        // 4:1 on 16:9: the middle 1920/4320 of its width. Across both screens: the middle 1920/8640.
        Fit.Quad one = Fit.place(256, 64, 1920, 1080, Fit.Crop.FIT, Fit.Scale.CROP);
        assertEquals(0.5f - 0.5f * 1920f / 4320f, one.u0, 1e-6f);
        Fit.Quad span = Fit.place(256, 64, 1920, 1080, Fit.Crop.SPAN_TOP, Fit.Scale.CROP);
        assertEquals(0.5f - 0.5f * 1920f / 8640f, span.u0, 1e-6f);
        assertEquals(0.5f, span.v1, 0f);
    }

    private static String name(int[] size) {
        return size[0] + "x" + size[1];
    }

    private static void assertNear(float want, float got) {
        assertEquals(want, got, EPS);
    }
}
