package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.os.SystemClock;

/** How far something is: from 0 to 1, or a light that runs along it while nobody knows. */
public final class Bar extends Drawn {
    private static final long ROUND = 1300;
    private double part;
    private int color;

    Bar(Kit k, double part) {
        super(k, 3);
        color = k.accent;
        set(part);
    }

    /** Less than 0: not known. */
    public Bar set(double p) {
        part = Math.min(1, p);
        setStateDescription(p < 0 ? null : Math.round(part * 100) + "%");
        invalidate();
        return this;
    }

    public Bar color(int c) {
        color = c;
        invalidate();
        return this;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(resolveSize(k.dp(160), w), resolveSize(k.dp(7), h));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float r = h / 2f;
        box(c, 0, 0, w, h, r, look.press);
        if (part >= 0) {
            box(c, 0, 0, (float) Math.max(part == 0 ? 0 : h, w * part), h, r, color);
            return;
        }
        float at = SystemClock.uptimeMillis() % ROUND / (float) ROUND, wide = w * 0.3f;
        float x = -wide + (w + wide) * at;
        box(c, Math.max(0, x), 0, Math.max(h, Math.min(w, x + wide)), h, r, color);
        postInvalidateOnAnimation();
    }
}
