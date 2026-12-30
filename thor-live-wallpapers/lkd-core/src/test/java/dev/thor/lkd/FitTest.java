package dev.thor.lkd;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class FitTest {
    private static final float EPS = 0.02f;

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

    private static void assertNear(float want, float got) {
        assertEquals(want, got, EPS);
    }
}
