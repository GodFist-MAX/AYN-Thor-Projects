package dev.thor.lkd;

/**
 * Where a frame lands on a Thor screen. {@link Scale} decides whether it keeps its shape.
 * Span treats the two panels as one 1920×2160 picture: display 0 is the upper 1920×1080,
 * and display 4 is a centered 1240-wide window of the lower half.
 */
public final class Fit {
    public static final int TOP_W = 1920;
    public static final int TOP_H = 1080;
    public static final int BOT_W = 1240;
    public static final int BOT_H = 1080;
    public static final int CANVAS_W = TOP_W;
    public static final int CANVAS_H = TOP_H + BOT_H;

    /** How this screen takes its piece of the picture. */
    public enum Crop {
        FIT,
        SPAN_TOP,
        SPAN_BOTTOM;

        public static Crop forDisplay(boolean span, int displayId) {
            if (!span) return FIT;
            if (displayId == 4) return SPAN_BOTTOM;
            return SPAN_TOP;
        }
    }

    /** How a picture fills its screen. A span scales it to both screens at once, so the halves line up. */
    public enum Scale {
        /** All of it in its own shape, with black bars where it does not reach. */
        LETTERBOX,
        /** All of it, stretched to all four edges. */
        STRETCH,
        /** Its own shape, enlarged to all four edges. The rest is cut off, the same amount on opposite sides. */
        CROP
    }

    /**
     * A triangle-strip quad. {@code left/right/bottom/top} are clip space, y up.
     * {@code u0/v0} is the top-left of the frame window and {@code u1/v1} the bottom-right,
     * y down. Values outside 0..1 are the black margin around a letterboxed span window.
     */
    public static final class Quad {
        public final float left;
        public final float bottom;
        public final float right;
        public final float top;
        public final float u0;
        public final float v0;
        public final float u1;
        public final float v1;

        public Quad(float left, float bottom, float right, float top, float u0, float v0, float u1, float v1) {
            this.left = left;
            this.bottom = bottom;
            this.right = right;
            this.top = top;
            this.u0 = u0;
            this.v0 = v0;
            this.u1 = u1;
            this.v1 = v1;
        }
    }

    private Fit() {
    }

    /** The letterbox. */
    public static Quad place(int srcW, int srcH, int viewW, int viewH, Crop crop) {
        if (srcW < 1 || srcH < 1 || viewW < 1 || viewH < 1) {
            return new Quad(-1f, -1f, 1f, 1f, 0f, 0f, 1f, 1f);
        }
        Crop mode = crop == null ? Crop.FIT : crop;
        return switch (mode) {
            case FIT -> letterbox(srcW, srcH, viewW, viewH);
            case SPAN_TOP -> spanWindow(0f, 0f, TOP_W, TOP_H, srcW, srcH);
            case SPAN_BOTTOM -> spanWindow((TOP_W - BOT_W) / 2f, TOP_H, BOT_W, BOT_H, srcW, srcH);
        };
    }

    public static Quad place(int srcW, int srcH, int viewW, int viewH, Crop crop, Scale scale) {
        if (scale == null || scale == Scale.LETTERBOX || srcW < 1 || srcH < 1 || viewW < 1 || viewH < 1) {
            return place(srcW, srcH, viewW, viewH, crop);
        }
        Crop mode = crop == null ? Crop.FIT : crop;
        boolean cut = scale == Scale.CROP;
        return switch (mode) {
            case FIT -> fill(cut, srcW, srcH, 0, 0, viewW, viewH, viewW, viewH);
            case SPAN_TOP -> fill(cut, srcW, srcH, 0, 0, TOP_W, TOP_H, CANVAS_W, CANVAS_H);
            case SPAN_BOTTOM -> fill(cut, srcW, srcH, (TOP_W - BOT_W) / 2, TOP_H, BOT_W, BOT_H, CANVAS_W, CANVAS_H);
        };
    }

    private static Quad letterbox(int srcW, int srcH, int viewW, int viewH) {
        float scale = Math.min(viewW / (float) srcW, viewH / (float) srcH);
        float dw = srcW * scale;
        float dh = srcH * scale;
        float x0 = (viewW - dw) / 2f;
        float y0 = (viewH - dh) / 2f;
        float left = x0 / viewW * 2f - 1f;
        float right = (x0 + dw) / viewW * 2f - 1f;
        float top = 1f - y0 / viewH * 2f;
        float bottom = 1f - (y0 + dh) / viewH * 2f;
        return new Quad(left, bottom, right, top, 0f, 0f, 1f, 1f);
    }

    /** The frame is letterboxed onto the 1920×2160 canvas, then this window of that canvas is shown. */
    private static Quad spanWindow(float vx, float vy, float vw, float vh, int srcW, int srcH) {
        float scale = Math.min(CANVAS_W / (float) srcW, CANVAS_H / (float) srcH);
        float dw = srcW * scale;
        float dh = srcH * scale;
        float offX = (CANVAS_W - dw) / 2f;
        float offY = (CANVAS_H - dh) / 2f;
        float u0 = (vx - offX) / dw;
        float v0 = (vy - offY) / dh;
        float u1 = (vx + vw - offX) / dw;
        float v1 = (vy + vh - offY) / dh;
        return new Quad(-1f, -1f, 1f, 1f, u0, v0, u1, v1);
    }

    /** The frame covers all of allW×allH, and the screen is the w×h window at x,y of that. */
    private static Quad fill(boolean cut, int srcW, int srcH, int x, int y, int w, int h, int allW, int allH) {
        float wider = (float) srcW * allH / ((float) srcH * allW);
        float showW = cut && wider > 1f ? 1f / wider : 1f;
        float showH = cut && wider < 1f ? wider : 1f;
        return new Quad(-1f, -1f, 1f, 1f, inFrame(x, allW, showW), inFrame(y, allH, showH),
                inFrame(x + w, allW, showW), inFrame(y + h, allH, showH));
    }

    /** Where a line {@code at} pixels into {@code all} falls in a frame whose middle {@code show} is visible. */
    private static float inFrame(int at, int all, float show) {
        return 0.5f + ((float) at / all - 0.5f) * show;
    }
}
