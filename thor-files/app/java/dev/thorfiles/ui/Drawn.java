package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;

/** A view that draws itself, so that the ink fits what is behind it in every state. */
public abstract class Drawn extends View {
    private static final long GLOW = 1800;
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG), LINE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF BOX = new RectF();

    static {
        LINE.setStyle(Paint.Style.STROKE);
    }

    protected final Kit k;
    protected final Look look;
    private final float radius;
    private long glowFrom;
    private Runnable onPart;
    private boolean downOnPart;
    private String does;

    /** The radius in dp is that of the view's corners, for the ring around it. */
    protected Drawn(Kit k, double radius) {
        super(k.context);
        this.k = k;
        look = k.look;
        this.radius = k.dp(radius);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Drawn.this.radius);
            }
        });
        setDefaultFocusHighlightEnabled(false);
        setFocusable(false);
        setSoundEffectsEnabled(false);
    }

    /** What the A button does here, for the line with the buttons, where the view's own name would say something else. */
    public final void does(String s) {
        does = s;
    }

    final String does() {
        return does;
    }

    protected float radius() {
        return radius;
    }

    protected static void box(Canvas c, float l, float t, float r, float b, float radius, int color) {
        FILL.setColor(color);
        BOX.set(l, t, r, b);
        c.drawRoundRect(BOX, radius, radius, FILL);
    }

    /** A line along the inside of the box. */
    protected static void frame(Canvas c, float l, float t, float r, float b, float radius, float width, int color) {
        LINE.setColor(color);
        LINE.setStrokeWidth(width);
        BOX.set(l + width / 2, t + width / 2, r - width / 2, b - width / 2);
        c.drawRoundRect(BOX, radius - width / 2, radius - width / 2, LINE);
    }

    /** Lights up for a moment from this time on, in the time of {@link SystemClock#uptimeMillis}, because it has just arrived. 0 for not. */
    public final void glow(long since) {
        if (glowFrom == since) return;
        glowFrom = since;
        invalidate();
    }

    /** Draws that light, behind everything else. */
    protected final void drawGlow(Canvas c, float l, float t, float r, float b) {
        if (glowFrom == 0) return;
        float left = 1 - (SystemClock.uptimeMillis() - glowFrom) / (float) GLOW;
        if (left <= 0) return;
        // Between two fills that each text can be read on, all in between can be too.
        int full = k.mark();
        box(c, l, t, r, b, radius, full & 0xffffff | Math.round(Math.min(1, left * 1.6f) * (full >>> 24)) << 24);
        postInvalidateOnAnimation();
    }

    protected static void dot(Canvas c, float x, float y, float radius, int color) {
        FILL.setColor(color);
        c.drawCircle(x, y, radius, FILL);
    }

    // A part of it with an action of its own, such as the icon of a row.

    protected final void onPart(Runnable r) {
        onPart = r;
    }

    final boolean hasPart() {
        return onPart != null;
    }

    protected boolean isPart(float x, float y) {
        return false;
    }

    /** Whether the finger went down on that part and is still there. */
    final boolean downOnPart() {
        return downOnPart;
    }

    @Override
    public boolean performLongClick() {
        boolean taken = super.performLongClick();
        // The finger that goes up after this is no tap.
        if (taken) downOnPart = false;
        return taken;
    }

    @Override
    public void onCancelPendingInputEvents() {
        super.onCancelPendingInputEvents();
        downOnPart = false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        boolean on = onPart != null && isPart(e.getX(), e.getY());
        if (what == MotionEvent.ACTION_DOWN) downOnPart = on;
        else if (what == MotionEvent.ACTION_CANCEL || !on) downOnPart = false;
        if (what != MotionEvent.ACTION_UP || !downOnPart) return super.onTouchEvent(e);
        downOnPart = false;
        MotionEvent end = MotionEvent.obtain(e);
        end.setAction(MotionEvent.ACTION_CANCEL);
        super.onTouchEvent(end);
        end.recycle();
        onPart.run();
        return true;
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }
}
