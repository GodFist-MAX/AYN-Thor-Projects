package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.util.function.LongFunction;

/**
 * A line with a value between two ends: a place in a video, a page, a size. By touch it follows the finger, with the
 * controller left and right go one step, L1 and R1 a tenth of the way.
 */
public final class Slide extends Row implements PadView {
    public interface Listener {
        /** Done is false while the finger is still on it. */
        void moved(long value, boolean done);
    }

    private final LongFunction<String> words;
    private final Listener listener;
    private final int slop;
    private long least, most, step, value;
    private boolean dragging;
    private float downX;
    private int trackLeft, trackRight;

    Slide(Kit k, String label, long least, long most, long step, long value, LongFunction<String> words, Listener listener) {
        super(k);
        this.words = words;
        this.listener = listener;
        slop = ViewConfiguration.get(k.context).getScaledTouchSlop();
        title(label);
        setClickable(true);
        range(least, most, step);
        set(value);
    }

    public Slide range(long least, long most, long step) {
        this.least = least;
        this.most = Math.max(least, most);
        this.step = Math.max(1, step);
        set(value);
        return this;
    }

    /** Shows another value, unless the user is just moving it. */
    public void set(long v) {
        if (dragging) return;
        show(v);
    }

    private void show(long v) {
        value = Math.max(least, Math.min(most, v));
        end(words.apply(value));
    }

    public long value() {
        return value;
    }

    private void move(long v, boolean done) {
        long before = value;
        show(v);
        if (before != value || done) listener.moved(value, done);
    }

    @Override
    protected int below() {
        return k.dp(30);
    }

    @Override
    protected void drawBelow(Canvas c, int left, int right, int top) {
        trackLeft = left;
        trackRight = right;
        float y = top + k.dp(8), h = k.dp(6), r = h / 2;
        double part = most == least ? 0 : (value - least) / (double) (most - least);
        float x = (float) (left + (right - left) * part);
        box(c, left, y - r, right, y + r, r, look.edge);
        box(c, left, y - r, x, y + r, r, isEnabled() ? k.accent : look.dim);
        dot(c, x, y, k.dp(dragging ? 12 : 10), look.ground);
        dot(c, x, y, k.dp(dragging ? 10 : 8), isEnabled() ? k.accent : look.dim);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                if (e.getY() > getHeight() - below() - k.dp(6)) start();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(e.getX() - downX) > slop) start();
                if (dragging) move(at(e.getX()), false);
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) return true;
                move(at(e.getX()), false);
                dragging = false;
                listener.moved(value, true);
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) listener.moved(value, true);
                dragging = false;
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void start() {
        dragging = true;
        getParent().requestDisallowInterceptTouchEvent(true);
        invalidate();
    }

    private long at(float x) {
        double part = Math.max(0, Math.min(1, (x - trackLeft) / Math.max(1, trackRight - trackLeft)));
        return least + Math.round((most - least) * part / step) * step;
    }

    @Override
    public boolean press(Press p) {
        long big = Math.max(step, (most - least) / 10 / step * step);
        if (p.is(Press.Key.LEFT)) move(value - step, true);
        else if (p.is(Press.Key.RIGHT)) move(value + step, true);
        else if (p.is(Press.Key.L1)) move(value - big, true);
        else if (p.is(Press.Key.R1)) move(value + big, true);
        else return p.is(Press.Key.A);
        return true;
    }
}
