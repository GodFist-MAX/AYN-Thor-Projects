package dev.crossbeat.music;

import android.content.Context;
import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.widget.SeekBar;

/** Where the song is, with its times. Drag it, or step through it with left and right. */
final class Seek extends View implements Nav.Item {
    /** What it needs on both sides of the times, for the highlight around them. */
    static final int ROOM = 18;

    interface Listener {
        void seek(long ms);
    }

    private final float text;
    private final Listener listener;
    private long position, duration;
    private boolean lit, dragging;
    private long target;
    private final Runnable commit = this::commit;
    private boolean pending;

    Seek(Context ctx, float text, Listener listener) {
        super(ctx);
        this.text = text;
        this.listener = listener;
        setContentDescription("Position");
    }

    void set(long position, long duration) {
        if (dragging || pending) return;
        if (this.position / 1000 == position / 1000 && this.duration == duration && Math.abs(x(position) - x(this.position)) < 0.5f) return;
        this.position = position;
        this.duration = duration;
        setStateDescription(Texts.time(position) + " of " + Texts.time(duration));
        invalidate();
    }

    private float side() {
        return ROOM + Type.digits(Type.MEDIUM, text, 0).measureText(duration < 3_600_000 ? "00:00" : "0:00:00") + text;
    }

    private float x(long ms) {
        float l = side(), w = getWidth() - 2 * l;
        return duration <= 0 ? l : l + w * Math.max(0, Math.min(1, ms / (float) duration));
    }

    @Override
    public void navFocus(boolean on) {
        lit = on;
        invalidate();
    }

    @Override
    public void navClick() {
        if (pending) commit();
    }

    @Override
    public boolean navMove(int dir, int repeat) {
        if (dir != Nav.LEFT && dir != Nav.RIGHT) return false;
        if (duration <= 0) return true;
        long step = repeat > 20 ? 20_000 : repeat > 8 ? 10_000 : 5_000;
        target = Math.max(0, Math.min(duration - 500, (pending ? target : position) + (dir == Nav.LEFT ? -step : step)));
        pending = true;
        position = target;
        invalidate();
        removeCallbacks(commit);
        postDelayed(commit, 280);
        return true;
    }

    private void commit() {
        removeCallbacks(commit);
        pending = false;
        listener.seek(target);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (duration <= 0) return false;
        float l = side();
        target = (long) (duration * Math.max(0, Math.min(1, (e.getX() - l) / (getWidth() - 2 * l))));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                Pad.touched(this);
                dragging = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_UP:
                dragging = false;
                position = target;
                listener.seek(target);
                break;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                break;
            default:
        }
        invalidate();
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        Tone t = Ui.tone();
        float w = getWidth(), h = getHeight(), y = h / 2, l = side(), at = x(dragging ? target : position);
        TextPaint p = Type.digits(Type.MEDIUM, text, lit || dragging ? Tone.TEXT : Tone.SOFT);
        float base = y - (p.ascent() + p.descent()) / 2;
        long shown = dragging ? target : position;
        c.drawText(duration > 0 ? Texts.time(shown) : "0:00", ROOM + 4, base, p);
        String total = duration > 0 ? Texts.time(duration) : "0:00";
        c.drawText(total, w - ROOM - 4 - p.measureText(total), base, p);
        Ui.round(c, l, y - 3, w - l, y + 3, 3, t.outline);
        if (duration > 0) {
            Ui.round(c, l, y - 6, at, y + 6, 6, t.accent);
            float r = lit || dragging ? 17 : 13;
            Ui.circle(c, at, y, r + 4, Tone.INK);
            Ui.circle(c, at, y, r, 0xFFFFFFFF);
        }
        if (lit) Ui.ring(c, 0, y - h * 0.46f, w, y + h * 0.46f, h * 0.4f);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return SeekBar.class.getName();
    }
}
