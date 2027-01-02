package dev.thorfiles.view;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.OverScroller;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;

/**
 * Something larger than its view: one finger moves it, two fingers make it larger or smaller, and so do the stick and
 * the directions of the controller. What shows is up to the subclass.
 */
abstract class PanView extends View implements PadView {
    private static final long SETTLE = 120;
    private static final int BAR_TIME = 900;

    final Kit k;
    /** How much of the content lies to the left of the view and above it, in pixels. */
    float x, y;
    /** 1 is the normal size. */
    float zoom = 1;
    /** What a single tap does; null for nothing. */
    Runnable onTap;
    private final OverScroller moving;
    private final GestureDetector finger;
    private final ScaleGestureDetector fingers;
    private final Runnable rests = this::rest;
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private ValueAnimator zooming;
    private long movedAt;
    private boolean down, ringed = true;

    PanView(Kit k) {
        super(k.context);
        this.k = k;
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        setSoundEffectsEnabled(false);
        moving = new OverScroller(k.context);
        fingers = new ScaleGestureDetector(k.context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomAt(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        fingers.setQuickScaleEnabled(false);
        finger = new GestureDetector(k.context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (!fingers.isInProgress()) drag(dx, dy);
                return true;
            }

            @Override
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (!fingers.isInProgress() && b.getPointerCount() == 1) fling(-vx, -vy);
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                tap(e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                doubleTap(e.getX(), e.getY());
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                if (!fingers.isInProgress()) hold(e.getX(), e.getY());
            }
        });
    }

    /** The size of everything at the current zoom, in pixels. */
    abstract float wide();

    abstract float high();

    float least() {
        return 1;
    }

    float most() {
        return 8;
    }

    /** x, y or the zoom is another one. */
    void moved() {
    }

    /** Nothing has moved for a moment. */
    void settled() {
    }

    void tap(float px, float py) {
        if (onTap != null) onTap.run();
    }

    void hold(float px, float py) {
    }

    void doubleTap(float px, float py) {
        zoomSlowly(zoom > least() * 1.05f ? least() : Math.min(most(), least() * 2.5f), px, py);
    }

    /** Where the content starts. It stands in the middle if it is smaller than the view. */
    final float left() {
        return Math.max(0, (getWidth() - wide()) / 2);
    }

    final float top() {
        return Math.max(0, (getHeight() - high()) / 2);
    }

    final float mostX() {
        return Math.max(0, wide() - getWidth());
    }

    final float mostY() {
        return Math.max(0, high() - getHeight());
    }

    /** Takes what is out of reach back to the edge. */
    final void hold() {
        x = Math.max(0, Math.min(mostX(), x));
        y = Math.max(0, Math.min(mostY(), y));
    }

    final void stop() {
        moving.forceFinished(true);
        if (zooming != null) zooming.cancel();
    }

    final void moveTo(float nx, float ny) {
        float ox = x, oy = y;
        x = nx;
        y = ny;
        hold();
        if (ox != x || oy != y) news();
    }

    final void news() {
        movedAt = System.currentTimeMillis();
        moved();
        removeCallbacks(rests);
        postDelayed(rests, SETTLE);
        invalidate();
    }

    private void rest() {
        if (down || !moving.isFinished() || zooming != null && zooming.isRunning()) postDelayed(rests, SETTLE);
        else settled();
    }

    /** Makes it larger or smaller around a point of the view. */
    final void zoomAt(float z, float px, float py) {
        z = Math.max(least(), Math.min(most(), z));
        if (z == zoom) return;
        float cx = (x + px - left()) / zoom, cy = (y + py - top()) / zoom;
        zoom = z;
        x = cx * zoom - px + left();
        y = cy * zoom - py + top();
        hold();
        news();
    }

    final void zoomSlowly(float z, float px, float py) {
        stop();
        zooming = ValueAnimator.ofFloat(zoom, Math.max(least(), Math.min(most(), z)));
        zooming.setDuration(200);
        zooming.setInterpolator(new DecelerateInterpolator());
        zooming.addUpdateListener(a -> zoomAt((float) a.getAnimatedValue(), px, py));
        zooming.start();
    }

    /** One step of a button, around the middle. */
    final void zoomStep(boolean in) {
        zoomSlowly(in ? zoom * 1.4f : zoom / 1.4f, getWidth() / 2f, getHeight() / 2f);
    }

    void drag(float dx, float dy) {
        moveTo(x + dx, y + dy);
    }

    void fling(float vx, float vy) {
        stop();
        moving.fling(Math.round(x), Math.round(y), Math.round(vx), Math.round(vy), 0, Math.round(mostX()), 0, Math.round(mostY()));
        postInvalidateOnAnimation();
    }

    final void glideTo(float nx, float ny) {
        nx = Math.max(0, Math.min(mostX(), nx));
        ny = Math.max(0, Math.min(mostY(), ny));
        moving.forceFinished(true);
        moving.startScroll(Math.round(x), Math.round(y), Math.round(nx - x), Math.round(ny - y), 220);
        postInvalidateOnAnimation();
    }

    /** Where it is going, or where it is. */
    final float goalX() {
        return moving.isFinished() ? x : moving.getFinalX();
    }

    final float goalY() {
        return moving.isFinished() ? y : moving.getFinalY();
    }

    @Override
    public void computeScroll() {
        if (!moving.computeScrollOffset()) return;
        moveTo(moving.getCurrX(), moving.getCurrY());
        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        if (what == MotionEvent.ACTION_DOWN) {
            down = true;
            stop();
        }
        fingers.onTouchEvent(e);
        finger.onTouchEvent(e);
        if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
            down = false;
            released();
        }
        return true;
    }

    /** The last finger is gone. */
    void released() {
    }

    // The controller.

    /** Whether the ring may go around it. Without any controls in sight it would only disturb. */
    final void ring(boolean on) {
        ringed = on;
    }

    @Override
    public boolean ring(Rect out) {
        if (ringed) return false;
        out.set(-100, -100, -50, -50);
        return true;
    }

    @Override
    public boolean scroll(float dx, float dy) {
        float ox = x, oy = y;
        stop();
        moveTo(x + dx, y + dy);
        return ox != x || oy != y || mostX() > 0 && dx != 0 || mostY() > 0 && dy != 0;
    }

    /** One step in a direction. False at the end, so that the focus can go on. */
    final boolean step(Press.Key way) {
        float nx = goalX(), ny = goalY(), sx = getWidth() * 0.3f, sy = getHeight() * 0.3f;
        switch (way) {
            case LEFT:
                nx -= sx;
                break;
            case RIGHT:
                nx += sx;
                break;
            case UP:
                ny -= sy;
                break;
            case DOWN:
                ny += sy;
                break;
            default:
                return false;
        }
        nx = Math.max(0, Math.min(mostX(), nx));
        ny = Math.max(0, Math.min(mostY(), ny));
        if (Math.abs(nx - goalX()) < 1 && Math.abs(ny - goalY()) < 1) return false;
        glideTo(nx, ny);
        return true;
    }

    /** Thin bars at the edges while it moves, which say where in the whole this is. */
    final void bars(Canvas c) {
        long since = System.currentTimeMillis() - movedAt;
        if (since > BAR_TIME) return;
        int alpha = (int) Math.min(255, (BAR_TIME - since) * 255 / 300);
        float w = getWidth(), h = getHeight(), t = k.dp(4), m = k.dp(3);
        if (mostY() > 0) {
            float len = Math.max(k.dp(28), h * h / high()), at = (h - len) * y / mostY();
            bar(c, w - t - m, at, w - m, at + len, alpha);
        }
        if (mostX() > 0) {
            float len = Math.max(k.dp(28), w * w / wide()), at = (w - len) * x / mostX();
            bar(c, at, h - t - m, at + len, h - m, alpha);
        }
        postInvalidateDelayed(40);
    }

    /** Dark with a light edge, so that it can be seen on everything. */
    private void bar(Canvas c, float l, float t, float r, float b, int alpha) {
        float o = k.dp(1), round = k.dp(3);
        bar.setColor(k.look.onPlate);
        bar.setAlpha(alpha);
        c.drawRoundRect(l - o, t - o, r + o, b + o, round + o, round + o, bar);
        bar.setColor(k.look.plate | 0xFF000000);
        bar.setAlpha(alpha);
        c.drawRoundRect(l, t, r, b, round, round, bar);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stop();
        removeCallbacks(rests);
    }
}
