package dev.thor.livewallpaper.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * One plate on the deck: something you can put the cursor on and touch.
 *
 * <p>The view is {@link #MARGIN} larger than the plate on every side, which is the room the focus
 * ring needs. Views are not focusable. {@link Deck} holds the cursor and calls {@link #setCursor}.
 */
abstract class Panel extends View {
    static final int MARGIN = 26;
    private static final int GROW_MS = 150;

    protected final Brush brush;
    protected final RectF plate = new RectF();
    /** Pixels in one design unit. */
    protected float u = 1f;
    private float focus;
    private boolean cursor;
    private ValueAnimator grow;

    Panel(Context context, Brush brush, Runnable onTap) {
        super(context);
        this.brush = brush;
        setFocusable(false);
        setSoundEffectsEnabled(false);
        if (onTap != null) setOnClickListener(v -> onTap.run());
    }

    /** Puts the plate at x, y with a size, all in pixels. */
    final void place(float x, float y, float width, float height, float unit) {
        u = unit;
        int m = Math.round(MARGIN * u);
        int left = Math.round(x) - m;
        int top = Math.round(y) - m;
        int right = Math.round(x + width) + m;
        int bottom = Math.round(y + height) + m;
        measure(MeasureSpec.makeMeasureSpec(right - left, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(bottom - top, MeasureSpec.EXACTLY));
        layout(left, top, right, bottom);
        plate.set(m, m, right - left - m, bottom - top - m);
        invalidate();
    }

    final void setCursor(boolean on) {
        if (cursor == on) return;
        cursor = on;
        setSelected(on);
        if (grow != null) grow.cancel();
        float to = on ? 1f : 0f;
        if (!isAttachedToWindow() || !ValueAnimator.areAnimatorsEnabled()) {
            showFocus(to);
            return;
        }
        grow = ValueAnimator.ofFloat(focus, to);
        grow.setDuration(GROW_MS);
        grow.setInterpolator(new DecelerateInterpolator());
        grow.addUpdateListener(a -> showFocus((float) a.getAnimatedValue()));
        grow.start();
    }

    final boolean hasCursor() {
        return cursor;
    }

    /** How far the ring has faded in, 0 to 1. */
    protected final float focus() {
        return focus;
    }

    protected float growth() {
        return 0.03f;
    }

    protected float radius() {
        return 22f * u;
    }

    private void showFocus(float value) {
        focus = value;
        float scale = 1f + growth() * value;
        setScaleX(scale);
        setScaleY(scale);
        invalidate();
    }

    @Override
    protected final void onDraw(Canvas canvas) {
        brush.ring(canvas, plate, radius(), u, focus);
        drawPlate(canvas);
    }

    protected abstract void drawPlate(Canvas canvas);

    @Override
    public void setPressed(boolean pressed) {
        super.setPressed(pressed);
        animate().cancel();
        if (isAttachedToWindow() && ValueAnimator.areAnimatorsEnabled()) {
            float scale = 1f + growth() * focus - (pressed ? 0.03f : 0f);
            animate().scaleX(scale).scaleY(scale).setDuration(80).start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (grow != null) grow.end();
        super.onDetachedFromWindow();
    }
}
