package dev.thorfiles.view;

import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Slide;
import dev.thorfiles.ui.Type;

import java.util.function.LongFunction;

/**
 * Where a film, a book or a picture among others stands, all in one line, because there is little room below the content:
 * a text, the track to move along, and another text. By touch it follows the finger, with the controller left and right
 * go one step, L1 and R1 a tenth of the way.
 */
final class Track extends Drawn implements PadView {
    private final LongFunction<String> left, right;
    private final Slide.Listener moved;
    private final TextPaint ink;
    private final int slop;
    private long least, most = 1, step = 1, value;
    private boolean dragging;
    private float downX, from, to;

    /** name: what it is, for screen readers. left: what stands before the track, or null. */
    Track(Kit k, String name, LongFunction<String> left, LongFunction<String> right, Slide.Listener moved) {
        super(k, 10);
        this.left = left;
        this.right = right;
        this.moved = moved;
        ink = Type.NOTE.paint(k.context, 0);
        slop = ViewConfiguration.get(k.context).getScaledTouchSlop();
        setContentDescription(name);
        setClickable(true);
    }

    Track range(long least, long most, long step) {
        this.least = least;
        this.most = Math.max(least, most);
        this.step = Math.max(1, step);
        set(value);
        return this;
    }

    Track enabled(boolean b) {
        setEnabled(b);
        setClickable(b);
        invalidate();
        return this;
    }

    /** Shows another value, unless the user is just moving it. */
    void set(long v) {
        if (!dragging) show(v);
    }

    long value() {
        return value;
    }

    private void show(long v) {
        value = Math.max(least, Math.min(most, v));
        setStateDescription(left == null ? right.apply(value) : left.apply(value));
        invalidate();
    }

    private void move(long v, boolean done) {
        long before = value;
        show(v);
        if (before != value || done) moved.moved(value, done);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int high = (int) Math.ceil(ink.descent() - ink.ascent()) + k.dp(18);
        setMeasuredDimension(resolveSize(k.dp(320), w), resolveSize(Math.max(k.dp(44), high), h));
    }

    /** The room that a text needs, wherever it stands. Otherwise the track would change its length under the finger. */
    private float room(LongFunction<String> text) {
        if (text == null) return 0;
        float w = Math.max(ink.measureText(text.apply(value)), Math.max(ink.measureText(text.apply(least)), ink.measureText(text.apply(most))));
        return w == 0 ? 0 : w + k.dp(14);
    }

    @Override
    protected void onDraw(Canvas c) {
        int side = k.dp(14);
        float y = getHeight() / 2f, base = y - (ink.ascent() + ink.descent()) / 2, r = k.dp(3), knob = k.dp(dragging ? 10 : 8);
        from = side + room(left);
        to = getWidth() - side - room(right);
        if (left != null) {
            ink.setColor(isEnabled() ? look.text : look.dim);
            c.drawText(left.apply(value), side, base, ink);
        }
        String end = right.apply(value);
        ink.setColor(left == null && isEnabled() ? look.text : look.dim);
        c.drawText(end, getWidth() - side - ink.measureText(end), base, ink);
        double part = most == least ? 0 : (value - least) / (double) (most - least);
        float x = (float) (from + (to - from) * part);
        int color = isEnabled() ? k.accent : look.dim;
        box(c, from, y - r, to, y + r, r, look.edge);
        box(c, from, y - r, x, y + r, r, color);
        dot(c, x, y, knob + k.dp(2), look.ground);
        dot(c, x, y, knob, color);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                if (downX > from - k.dp(16) && downX < to + k.dp(16)) start();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.abs(e.getX() - downX) > slop) start();
                if (dragging) move(at(e.getX()), false);
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) return true;
                move(at(e.getX()), false);
                end();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) end();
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

    private void end() {
        dragging = false;
        moved.moved(value, true);
        invalidate();
    }

    private long at(float x) {
        double part = Math.max(0, Math.min(1, (x - from) / Math.max(1, to - from)));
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

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.SeekBar";
    }
}
