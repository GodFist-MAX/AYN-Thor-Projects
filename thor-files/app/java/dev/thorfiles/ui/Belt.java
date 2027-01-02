package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.HorizontalScrollView;

/** A line that may be longer than its room. Where it goes on there is an arrow, and a tap on that leads there. */
public final class Belt extends HorizontalScrollView {
    private final Kit k;
    private final int ground, wide;
    private final Paint paint = new Paint();
    /** The arrow under the finger: -1 for the left one, 1 for the right one, 0 for none. */
    private int down;
    private float downX;

    Belt(Kit k, View line, int ground) {
        super(k.context);
        this.k = k;
        this.ground = ground;
        wide = k.dp(32);
        setHorizontalScrollBarEnabled(false);
        setFocusable(false);
        setDefaultFocusHighlightEnabled(false);
        setEdgeEffectColor(k.accent);
        // Whatever gets the focus scrolls so far that it doesn't stand below an arrow.
        setHorizontalFadingEdgeEnabled(true);
        setFadingEdgeLength(wide);
        addView(line);
    }

    @Override
    protected float getLeftFadingEdgeStrength() {
        return 0;
    }

    @Override
    protected float getRightFadingEdgeStrength() {
        return 0;
    }

    @Override
    public void onDrawForeground(Canvas c) {
        super.onDrawForeground(c);
        for (int way = -1; way <= 1; way += 2) if (canScrollHorizontally(way)) arrow(c, way);
    }

    private void arrow(Canvas c, int way) {
        float edge = getScrollX() + (way < 0 ? 0 : getWidth()), in = edge - way * wide, size = k.dp(20);
        paint.setShader(new LinearGradient(in, 0, edge, 0, new int[] {ground & 0xffffff, ground, ground}, new float[] {0, 0.4f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(Math.min(in, edge), 0, Math.max(in, edge), getHeight(), paint);
        (way < 0 ? Icons.CHEVRON_LEFT : Icons.CHEVRON_RIGHT).draw(c, edge - way * k.dp(11) - size / 2, (getHeight() - size) / 2, size,
                down == way ? k.accent : k.look.text);
    }

    int arrowAt(float x) {
        if (x < wide && canScrollHorizontally(-1)) return -1;
        return x > getWidth() - wide && canScrollHorizontally(1) ? 1 : 0;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            down = arrowAt(e.getX());
            if (down != 0) return true;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int way = down;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(e.getX() - downX) > ViewConfiguration.get(k.context).getScaledTouchSlop()) down = 0;
                break;
            default:
                down = 0;
        }
        invalidate();
        boolean used = super.onTouchEvent(e);
        if (way != 0 && e.getActionMasked() == MotionEvent.ACTION_UP) smoothScrollBy(way * Math.max(wide, getWidth() - 2 * wide), 0);
        return used;
    }
}
