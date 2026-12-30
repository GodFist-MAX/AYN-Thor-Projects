package dev.crosswave.launcher;

/**
 * Where one .lkd frame sits in a screen. A clip wider than the screen is contained, so its full
 * width stays visible. A clip that is as tall as the screen or taller is covered, which crops
 * height and still keeps the width.
 */
final class LkdFit {
    final float ndcL, ndcB, ndcR, ndcT;
    final float u0, v0, u1, v1;
    final boolean draws;

    private LkdFit(float ndcL, float ndcB, float ndcR, float ndcT, float u0, float v0, float u1, float v1, boolean draws) {
        this.ndcL = ndcL;
        this.ndcB = ndcB;
        this.ndcR = ndcR;
        this.ndcT = ndcT;
        this.u0 = u0;
        this.v0 = v0;
        this.u1 = u1;
        this.v1 = v1;
        this.draws = draws;
    }

    /**
     * @param fw,fh frame size in pixels
     * @param winX,winY,winW,winH the screen's window inside the shared canvas, y down
     * @param canvasW,canvasH the shared picture (the view itself, or 1920×2160 when spanning)
     */
    static LkdFit place(int fw, int fh, float winX, float winY, float winW, float winH, float canvasW, float canvasH) {
        if (fw <= 0 || fh <= 0 || winW <= 0 || winH <= 0 || canvasW <= 0 || canvasH <= 0) {
            return new LkdFit(0, 0, 0, 0, 0, 0, 0, 0, false);
        }
        float clipAspect = fw / (float) fh;
        float canvasAspect = canvasW / canvasH;
        float scale = clipAspect > canvasAspect
                ? Math.min(canvasW / fw, canvasH / fh)
                : Math.max(canvasW / fw, canvasH / fh);
        float dw = fw * scale;
        float dh = fh * scale;
        float ix = (canvasW - dw) / 2f;
        float iy = (canvasH - dh) / 2f;
        float x0 = Math.max(winX, ix);
        float y0 = Math.max(winY, iy);
        float x1 = Math.min(winX + winW, ix + dw);
        float y1 = Math.min(winY + winH, iy + dh);
        if (x1 <= x0 || y1 <= y0) return new LkdFit(0, 0, 0, 0, 0, 0, 0, 0, false);
        float u0 = (x0 - ix) / dw;
        float u1 = (x1 - ix) / dw;
        float v0 = (y0 - iy) / dh;
        float v1 = (y1 - iy) / dh;
        float ndcL = (x0 - winX) / winW * 2f - 1f;
        float ndcR = (x1 - winX) / winW * 2f - 1f;
        float ndcT = 1f - (y0 - winY) / winH * 2f;
        float ndcB = 1f - (y1 - winY) / winH * 2f;
        return new LkdFit(ndcL, ndcB, ndcR, ndcT, u0, v0, u1, v1, true);
    }

    /** Prints how a classic 256×64 clip sits on the 1920×1080 top screen. */
    public static void main(String[] args) {
        LkdFit fit = place(256, 64, 0, 0, 1920, 1080, 1920, 1080);
        float width = fit.u1 - fit.u0;
        System.out.println("fit 256x64 on 1920x1080 u=" + fit.u0 + ".." + fit.u1
                + " v=" + fit.v0 + ".." + fit.v1
                + " ndcX=" + fit.ndcL + ".." + fit.ndcR);
        if (!fit.draws || width < 0.99f || fit.ndcR - fit.ndcL < 1.99f) {
            System.out.println("width cropped");
            System.exit(1);
        }
        System.out.println("256x64 fitted without cropping its width");
    }
}
