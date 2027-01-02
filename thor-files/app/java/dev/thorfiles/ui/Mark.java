package dev.thorfiles.ui;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.animation.LinearInterpolator;

/** The sign of the app in the colors of the skin: a folder above, the lower screen below, and a file on its way from one to the other. */
public final class Mark extends Drawn {
    private static final String FOLDER = "M33,29h12.3c1.2,0 2.3,0.5 3.1,1.4l3.2,3.6H76a5,5 0,0 1,5 5v11a5,5 0,0 1,-5 5H32a5,5 0,0 1,-5 -5V35a6,6 0,0 1,6 -6z";
    private static final String LOWER = "M37,58.5H71a5,5 0,0 1,5 5v10.5a5,5 0,0 1,-5 5H37a5,5 0,0 1,-5 -5V63.5a5,5 0,0 1,5 -5z";
    private static final String FILE = "M48,44h7.3a1.6,1.6 0,0 1,1.1 0.5l5.1,5.1a1.6,1.6 0,0 1,0.5 1.1V65a2,2 0,0 1,-2 2H48a2,2 0,0 1,-2 -2V46a2,2 0,0 1,2 -2z";
    private static final float LEFT = 27, TOP = 29, WIDTH = 54, HEIGHT = 50;
    private static final long ROUND = 3600;

    private final Path folder = PathText.read(FOLDER), lower = PathText.read(LOWER), file = PathText.read(FILE);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), gap = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator clock;
    /** How far a round is. It stands still in the middle of the way. */
    private float at = 0.3f;

    public Mark(Kit k) {
        super(k, 0);
        gap.setStyle(Paint.Style.STROKE);
        gap.setStrokeWidth(5);
        gap.setStrokeJoin(Paint.Join.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = resolveSize(k.dp(160), w);
        setMeasuredDimension(width, resolveSize(Math.round(width * HEIGHT / WIDTH), h));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        clock = ValueAnimator.ofFloat(0, 1).setDuration(ROUND);
        clock.setRepeatCount(ValueAnimator.INFINITE);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            at = (float) a.getAnimatedValue();
            invalidate();
        });
        clock.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (clock != null) clock.cancel();
        clock = null;
        super.onDetachedFromWindow();
    }

    /** From 0 to 1 while a round goes from one part of it to another, slow at both ends. */
    private static float between(float at, float from, float to) {
        float x = Math.max(0, Math.min(1, (at - from) / (to - from)));
        return x * x * (3 - 2 * x);
    }

    @Override
    protected void onDraw(Canvas c) {
        float scale = Math.min(getWidth() / WIDTH, getHeight() / HEIGHT);
        c.translate((getWidth() - WIDTH * scale) / 2, (getHeight() - HEIGHT * scale) / 2);
        c.scale(scale, scale);
        c.translate(-LEFT, -TOP);
        paint(c, folder, look.a, 255);
        paint(c, lower, look.b, 255);
        // It shows up in the folder, goes down, stays for a while and is gone.
        int alpha = Math.round(255 * between(at, 0, 0.1f) * (1 - between(at, 0.9f, 1)));
        c.translate(0, -7 + 13 * between(at, 0.2f, 0.42f));
        gap.setColor(look.ground);
        gap.setAlpha(alpha);
        c.drawPath(file, gap);
        paint(c, file, look.text, alpha);
    }

    private void paint(Canvas c, Path p, int color, int alpha) {
        fill.setColor(color);
        fill.setAlpha(alpha);
        c.drawPath(p, fill);
    }
}
