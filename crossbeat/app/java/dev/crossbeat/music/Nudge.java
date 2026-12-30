package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.widget.SeekBar;

/** Moves the lyrics a little earlier or later. Left and right do it as well as the two buttons in it. */
final class Nudge extends View implements Nav.Item {
    private static final int STEP = 100, HOLD = 420, EVERY = 110;

    private final Songbook book = App.get.songbook;
    private final Runnable done, again = this::again;
    private boolean lit;
    /** Which way a finger holds it, and for how many steps. */
    private int way, steps;

    Nudge(Context ctx, Runnable done) {
        super(ctx);
        this.done = done;
        setContentDescription("Timing");
    }

    void refresh() {
        setStateDescription(Texts.moved(book.shift()));
        invalidate();
    }

    private void step(int way, int repeat) {
        book.shift(book.shift() + way * STEP * (repeat > 30 ? 10 : repeat > 10 ? 5 : 1));
    }

    private void again() {
        step(way, ++steps);
        postDelayed(again, EVERY);
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        invalidate();
    }

    @Override
    public void navClick() {
        done.run();
    }

    @Override
    public boolean navMove(int dir, int repeat) {
        if (dir != Nav.LEFT && dir != Nav.RIGHT) return false;
        step(dir == Nav.LEFT ? -1 : 1, repeat);
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                Pad.touched(this);
                way = e.getX() < getWidth() / 3f ? -1 : e.getX() > getWidth() * 2 / 3f ? 1 : 0;
                steps = 0;
                if (way == 0) break;
                step(way, 0);
                postDelayed(again, HOLD);
                break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                way = 0;
                removeCallbacks(again);
                break;
            default:
        }
        invalidate();
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(again);
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight(), r = Math.min(h / 2, 26);
        Ui.round(c, 0, 0, w, h, r, lit ? t.high : t.card);
        Ui.outline(c, 0, 0, w, h, r, 3, t.outline);
        Ui.icon(c, R.drawable.ic_minus, h * 0.55f, h / 2, 40, way < 0 ? t.accent : Tone.TEXT);
        Ui.icon(c, R.drawable.ic_plus, w - h * 0.55f, h / 2, 40, way > 0 ? t.accent : Tone.TEXT);
        TextPaint p = Type.digits(Type.MEDIUM, 31, Tone.TEXT);
        String s = Texts.moved(book.shift());
        c.drawText(s, (w - p.measureText(s)) / 2, h / 2 - (p.ascent() + p.descent()) / 2, p);
        if (lit) Ui.ring(c, 0, 0, w, h, r);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return SeekBar.class.getName();
    }
}
