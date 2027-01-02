package dev.thorfiles.view;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.OverScroller;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Type;

/**
 * Rows of any height below each other, to be read from top to bottom. Only the rows that show are ever measured, so it
 * doesn't matter how many there are.
 */
public abstract class RollView extends View implements PadView {
    private static final int THUMB_MS = 2500, GLIDE_MS = 170;

    protected final Kit k;
    protected final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OverScroller flying;
    private final GestureDetector finger;
    private final ScaleGestureDetector fingers;
    private final Runnable fade = this::invalidate;
    /** The row at the top, and how much of it is out of sight. */
    private int top;
    private float shift;
    /** The same when it is scrolled to the end; last is -1 if that isn't known. */
    private int last = -1;
    private float lastShift;
    private int flown;
    private boolean thumb, ringed = true;
    private long scrolledAt;

    protected RollView(Kit k) {
        super(k.context);
        this.k = k;
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        setSoundEffectsEnabled(false);
        flying = new OverScroller(k.context);
        fingers = new ScaleGestureDetector(k.context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                sized(d.getScaleFactor(), false);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                sized(1, true);
            }
        });
        fingers.setQuickScaleEnabled(false);
        finger = new GestureDetector(k.context, new Finger());
    }

    // What a subclass says about its rows.

    protected abstract int count();

    /** In pixels, at the width that the view has now. */
    protected abstract float height(int row);

    protected abstract void draw(Canvas c, int row, float y, float height);

    /** Draws on top of all rows. */
    protected void over(Canvas c) {
    }

    /** A tap; y counts from the top of the row. Below the last row, row is count(). */
    protected void tapped(int row, float x, float y) {
    }

    /** A long touch. True if it did something. */
    protected boolean held(int row, float x, float y) {
        return false;
    }

    /** Two fingers make everything larger or smaller. done: they are gone now. */
    protected void sized(float by, boolean done) {
    }

    /** Moves the rows sideways. False if they can't move further. */
    protected boolean slide(float dx) {
        return false;
    }

    /** What stands next to the thumb while it is held, such as the number of the row; null for nothing. */
    protected String bubble(int row) {
        return null;
    }

    /** Other rows show now. */
    protected void moved() {
    }

    // Where it stands.

    public final int top() {
        return top;
    }

    /** How much of the row at the top is out of sight, from 0 to 1. */
    public final float part() {
        if (top >= count()) return 0;
        float h = height(top);
        return h <= 0 ? 0 : Math.min(1, shift / h);
    }

    public final void place(int row, float part) {
        flying.forceFinished(true);
        top = Math.max(0, Math.min(count() - 1, row));
        shift = count() == 0 || getWidth() == 0 ? 0 : height(top) * part;
        keepIn();
        invalidate();
    }

    /** Rows were added, taken away, or have another height. What is at the top stays there. */
    public final void anew(float part) {
        last = -1;
        place(top, part);
    }

    /** The row at a height of the view, or count() below the last one. */
    public final int at(float py) {
        float y = -shift;
        for (int i = top; i < count(); i++) {
            y += height(i);
            if (y > py) return i;
        }
        return count();
    }

    /** Where a row begins on the view. Only for rows that show, or nearly so. */
    public final float y(int row) {
        float y = -shift;
        for (int i = top; i < row && y < 3f * getHeight(); i++) y += height(i);
        for (int i = top; i > row && y > -3f * getHeight(); i--) y -= height(i - 1);
        return y;
    }

    /** Brings a row into sight, into the upper part of the view, unless it shows as a whole already. */
    public final void show(int row) {
        if (getHeight() == 0 || row < 0 || row >= count()) return;
        if (row >= top && row - top < 2000) {
            float y = y(row);
            if (y >= 0 && y + Math.min(height(row), getHeight() / 3f) <= getHeight()) return;
        }
        place(row, 0);
        roll(-getHeight() / 4f);
    }

    private void keepIn() {
        int n = count();
        if (n == 0 || getHeight() == 0) {
            if (n == 0) {
                top = 0;
                shift = 0;
            }
            return;
        }
        if (last < 0) {
            float left = getHeight();
            int i = n - 1;
            float h = height(i);
            while (left > h && i > 0) {
                left -= h;
                h = height(--i);
            }
            last = i;
            lastShift = Math.max(0, h - left);
        }
        if (top > last || top == last && shift > lastShift) {
            top = last;
            shift = lastShift;
            flying.forceFinished(true);
        }
    }

    /** Scrolls. False if it was at the end already. */
    protected final boolean roll(float dy) {
        int n = count(), i = top;
        if (n == 0 || dy == 0 || getHeight() == 0) return false;
        float s = shift + dy, before = shift;
        while (s < 0 && i > 0) s += height(--i);
        s = Math.max(0, s);
        for (float h; i < n - 1 && s >= (h = height(i)); i++) s -= h;
        int old = top;
        top = i;
        shift = s;
        keepIn();
        if (top == old && shift == before) return false;
        scrolledAt = SystemClock.uptimeMillis();
        moved();
        invalidate();
        return true;
    }

    /** Scrolls softly. */
    protected final boolean glide(float dy) {
        if (dy > 0 ? atEnd() : atStart()) return false;
        int left = flying.isFinished() ? 0 : flying.getFinalY() - flying.getCurrY();
        if (left * dy < 0) left = 0;
        flown = 0;
        flying.startScroll(0, 0, 0, left + Math.round(dy), GLIDE_MS);
        postInvalidateOnAnimation();
        return true;
    }

    /** Ends a soft movement at the place where it was going to. */
    protected final void arrive() {
        if (flying.isFinished()) return;
        int left = flying.getFinalY() - flown;
        flying.forceFinished(true);
        roll(left);
    }

    public final boolean atStart() {
        return top == 0 && shift <= 0;
    }

    public final boolean atEnd() {
        return last >= 0 && top == last && shift >= lastShift - 0.5f;
    }

    /** All rows together are higher than the view. */
    private boolean isLong() {
        return last > 0 || lastShift > 0;
    }

    @Override
    public void computeScroll() {
        if (!flying.computeScrollOffset()) return;
        int y = flying.getCurrY();
        if (y != flown && !roll(y - flown)) flying.forceFinished(true);
        flown = y;
        postInvalidateOnAnimation();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        last = -1;
        keepIn();
        if (count() > 0) post(this::moved);
    }

    // Drawing.

    @Override
    protected void onDraw(Canvas c) {
        int n = count();
        float y = -shift;
        for (int i = top; i < n && y < getHeight(); i++) {
            float h = height(i);
            if (y + h > 0) draw(c, i, y, h);
            y += h;
        }
        over(c);
        thumb(c);
    }

    private float through() {
        float end = last + lastShift / Math.max(1, height(last));
        return end <= 0 ? 0 : Math.max(0, Math.min(1, (top + part()) / end));
    }

    private void thumb(Canvas c) {
        if (count() == 0 || !isLong() || !thumb && SystemClock.uptimeMillis() - scrolledAt > THUMB_MS) return;
        float h = k.dp(40), y = (getHeight() - h) * through(), r = getWidth() - k.dp(3), wide = k.dp(thumb ? 8 : 5);
        fill.setColor(k.look.ground);
        c.drawRoundRect(r - wide - k.dp(1), y - k.dp(1), r + k.dp(1), y + h + k.dp(1), wide, wide, fill);
        fill.setColor(thumb ? k.accent : k.look.dim);
        c.drawRoundRect(r - wide, y, r, y + h, wide / 2, wide / 2, fill);
        String s = thumb ? bubble(top) : null;
        if (s != null) {
            Paint p = Type.HEAD.paint(getContext(), k.look.on(k.accent));
            float w = p.measureText(s) + k.dp(20), x = r - wide - k.dp(18) - w, mid = Math.max(k.dp(17), Math.min(getHeight() - k.dp(17), y + h / 2));
            fill.setColor(k.accent);
            c.drawRoundRect(x, mid - k.dp(16), x + w, mid + k.dp(16), k.dp(10), k.dp(10), fill);
            c.drawText(s, x + k.dp(10), mid - (p.ascent() + p.descent()) / 2, p);
        }
        removeCallbacks(fade);
        postDelayed(fade, THUMB_MS + 100);
    }

    // Touch.

    private final class Finger extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            int row = at(e.getY());
            tapped(row, e.getX(), e.getY() - y(row));
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            if (fingers.isInProgress() || e.getPointerCount() > 1) return;
            int row = at(e.getY());
            if (held(row, e.getX(), e.getY() - y(row))) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        }

        @Override
        public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
            if (fingers.isInProgress()) return true;
            roll(dy);
            slide(dx);
            return true;
        }

        @Override
        public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
            if (fingers.isInProgress()) return true;
            flown = 0;
            flying.fling(0, 0, 0, Math.round(-vy), 0, 0, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
            postInvalidateOnAnimation();
            return true;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        if (what == MotionEvent.ACTION_DOWN) {
            flying.forceFinished(true);
            thumb = isLong() && e.getX() > getWidth() - k.dp(26) && SystemClock.uptimeMillis() - scrolledAt < THUMB_MS;
            invalidate();
        }
        if (!thumb) {
            fingers.onTouchEvent(e);
            finger.onTouchEvent(e);
            return true;
        }
        if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
            thumb = false;
            invalidate();
        } else if (count() > 0) {
            float to = Math.max(0, Math.min(1, (e.getY() - k.dp(20)) / (getHeight() - k.dp(40)))) * (last + lastShift / Math.max(1, height(last)));
            place((int) to, to - (int) to);
            scrolledAt = SystemClock.uptimeMillis();
            moved();
        }
        return true;
    }

    // The controller.

    @Override
    public boolean comesFirst() {
        return true;
    }

    /** Whether the ring goes around it when it has the focus. */
    public final void ring(boolean on) {
        ringed = on;
    }

    @Override
    public boolean ring(Rect out) {
        if (ringed) return false;
        out.set(-1000, -1000, -900, -900);
        return true;
    }

    @Override
    public boolean scroll(float dx, float dy) {
        boolean a = roll(dy), b = slide(dx);
        return a || b || isLong();
    }

    @Override
    public boolean press(Press p) {
        float step = getHeight() * (p.second ? 0.9f : 0.3f);
        switch (p.key) {
            case UP:
                return glide(-step) || p.again;
            case DOWN:
                return glide(step) || p.again;
            case LEFT:
                return slide(-getWidth() * 0.15f) || p.again;
            case RIGHT:
                return slide(getWidth() * 0.15f) || p.again;
            default:
                return false;
        }
    }

    /** The keys of a keyboard that turn pages. True if it was one of them. */
    public boolean key(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_PAGE_UP:
                if (down) glide(-getHeight() * 0.9f);
                return true;
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (down) glide(getHeight() * 0.9f);
                return true;
            case KeyEvent.KEYCODE_MOVE_HOME:
                if (down) go(0);
                return true;
            case KeyEvent.KEYCODE_MOVE_END:
                if (down) go(count() - 1);
                return true;
            default:
                return false;
        }
    }

    /** Puts a row at the top, or as near to it as it gets. */
    public final void go(int row) {
        place(row, 0);
        scrolledAt = SystemClock.uptimeMillis();
        moved();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        flying.forceFinished(true);
        removeCallbacks(fade);
    }
}
