package dev.crosswave.launcher;

/**
 * Which part of an .lkd frame a screen shows. The picture always runs to all four edges of the
 * screen, so neither scale leaves a bar: Stretch to fill shows the whole clip in the screen's
 * shape, and Crop/zoom to fill keeps the clip's shape and trims what does not fit.
 */
final class LkdFit {
    /** What a screen shows: the whole picture, or its own half of one clip across both screens. */
    enum Part { ALL, UPPER, LOWER }

    /** The pioneerScale setting for Crop/zoom to fill. Anything else is Stretch to fill. */
    static final String CROP = "crop";
    /** Both screens as one picture: the top (display 0), and the narrower bottom centered under it. */
    private static final int TOP_W = 1920, TOP_H = 1080, BOTTOM_W = 1240, BOTTOM_H = 1080;
    /** The most one drawn row is stretched. The display hardware has a limit, and a very wide clip still needs a few lines. */
    private static final int MOST_STRETCH = 8;

    /** The part of the frame on this screen, 0 to 1, from the frame's top left corner. */
    final float left, top, right, bottom;
    /**
     * Rows for the GPU to draw. A clip wider than the screen is short of lines, so it is drawn as
     * tall as it would be in its own shape, and the display hardware stretches those rows down the
     * whole screen. Filling the screen then takes no more pixels than showing the clip as a strip.
     */
    final int rows;

    private LkdFit(float left, float top, float right, float bottom, int rows) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        this.rows = rows;
    }

    /**
     * @param clipW,clipH one frame, in pixels
     * @param w,h this screen, in pixels
     */
    static LkdFit of(Part part, boolean crop, int clipW, int clipH, int w, int h) {
        if (part == Part.UPPER) return of(crop, clipW, clipH, 0, 0, TOP_W, TOP_H, TOP_W, TOP_H + BOTTOM_H);
        if (part == Part.LOWER) {
            return of(crop, clipW, clipH, (TOP_W - BOTTOM_W) / 2, TOP_H, BOTTOM_W, BOTTOM_H, TOP_W, TOP_H + BOTTOM_H);
        }
        return of(crop, clipW, clipH, 0, 0, w, h, w, h);
    }

    /** The screen is at x,y (y down), w by h, in a picture of allW by allH. */
    private static LkdFit of(boolean crop, int clipW, int clipH, int x, int y, int w, int h, int allW, int allH) {
        float wider = (float) clipW * allH / ((float) clipH * allW);
        float showW = crop && wider > 1 ? 1 / wider : 1;
        float showH = crop && wider < 1 ? wider : 1;
        int rows = wider > 1 ? Math.max(h / MOST_STRETCH, Math.round(h / wider)) : h;
        return new LkdFit(
                inFrame(x, allW, showW), inFrame(y, allH, showH),
                inFrame(x + w, allW, showW), inFrame(y + h, allH, showH), Math.max(1, rows));
    }

    /** Where a line `at` pixels into the picture's `all` falls in a frame whose middle `show` is visible. */
    private static float inFrame(int at, int all, float show) {
        return 0.5f + ((float) at / all - 0.5f) * show;
    }
}
