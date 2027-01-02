package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewOutlineProvider;

/** A view that draws itself, so that the ink fits what is behind it in every state. */
public abstract class Drawn extends View {
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG), LINE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF BOX = new RectF();

    static {
        LINE.setStyle(Paint.Style.STROKE);
    }

    protected final Kit k;
    protected final Look look;
    private final float radius;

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

    protected static void dot(Canvas c, float x, float y, float radius, int color) {
        FILL.setColor(color);
        c.drawCircle(x, y, radius, FILL);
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
