package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OelTest {
    private static final int[] DARK = {Oel.VOID, Oel.GLASS, Oel.PLATE, Oel.PLATE_LIT};
    private static final int[] LIT = {Oel.CYAN, Oel.AMBER, Oel.INK};

    @Test
    public void contrastFollowsWcag() {
        assertEquals(21.0, Contrast.of(0xFF000000, 0xFFFFFFFF), 0.001);
        assertEquals(1.0, Contrast.of(Oel.CYAN, Oel.CYAN), 0.001);
        assertEquals(4.48, Contrast.of(0xFF777777, 0xFFFFFFFF), 0.01);
        assertEquals(Contrast.of(Oel.INK, Oel.PLATE), Contrast.of(Oel.PLATE, Oel.INK), 0);
    }

    @Test
    public void everySurfaceIsOpaque() {
        for (int surface : DARK) assertEquals(255, surface >>> 24);
        for (int surface : LIT) assertEquals(255, surface >>> 24);
    }

    @Test
    public void textIsReadableOnEverySurfaceItIsDrawnOn() {
        for (int surface : DARK) {
            for (int text : new int[]{Oel.INK, Oel.SOFT, Oel.CYAN, Oel.AMBER, Oel.ROSE}) readable(text, surface);
        }
        for (int surface : LIT) readable(Oel.NIGHT, surface);
    }

    /** A plate keeps its outline, and the focus ring brings its own dark and light. */
    @Test
    public void shapesStandOut() {
        assertTrue(Contrast.of(Oel.EDGE, Oel.PLATE) >= Contrast.SHAPE);
        assertTrue(Contrast.of(Oel.EDGE, Oel.VOID) >= Contrast.SHAPE);
        assertTrue(Contrast.of(Oel.INK, Oel.VOID) >= Contrast.SHAPE);
        assertTrue(Contrast.of(Oel.CYAN, Oel.PLATE_LIT) >= Contrast.SHAPE);
    }

    private static void readable(int text, int surface) {
        double contrast = Contrast.of(text, surface);
        assertTrue(String.format("%08X on %08X is only %.2f", text, surface, contrast), contrast >= Contrast.TEXT);
    }
}
