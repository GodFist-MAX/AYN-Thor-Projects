package dev.thorfiles.ops.screens;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** How far a job is, large enough to see it from across the room: a ring with the percentage in it, or an icon at the end. */
final class Ring extends Drawn {
    private static final long ROUND = 1600;

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Words number, below;
    private double part = -1;
    private int color;
    private Icon icon;
    private boolean turns;

    Ring(Kit k) {
        super(k, 0);
        number = new Words(Type.HUGE.paint(k.context, 0), 1, false);
        number.paint().setTextSize(k.dp(46));
        below = new Words(Type.LABEL.paint(k.context, 0), 2, false);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        color = k.accent;
    }

    /** Part: from 0 to 1, or less if nobody knows. Turns: something is going on. With an icon, no number shows. */
    void set(double part, boolean turns, int color, Icon icon, String text) {
        this.part = part;
        this.turns = turns;
        this.color = color;
        this.icon = icon;
        number.set(icon != null || part < 0 ? "" : Math.round(Math.floor(part * 100)) + "%");
        below.set(text);
        setContentDescription(number.text() + " " + text);
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int size = k.dp(210);
        setMeasuredDimension(resolveSize(size, w), resolveSize(size, h));
    }

    @Override
    protected void onDraw(Canvas c) {
        float size = Math.min(getWidth(), getHeight()), wide = k.dp(13), x = getWidth() / 2f, y = getHeight() / 2f, r = size / 2 - wide;
        oval.set(x - r, y - r, x + r, y + r);
        line.setStrokeWidth(wide);
        line.setColor(look.press);
        c.drawOval(oval, line);
        line.setColor(color);
        if (part >= 0) {
            if (part > 0) c.drawArc(oval, -90, (float) Math.max(1, 360 * part), false, line);
        } else if (turns) {
            c.drawArc(oval, SystemClock.uptimeMillis() % ROUND * 360f / ROUND - 90, 70, false, line);
            postInvalidateOnAnimation();
        }
        int room = (int) (r * 1.5f);
        below.fit(room);
        float top = icon != null ? k.dp(56) : number.isEmpty() ? 0 : number.fit(room).height(), all = top + below.height() + k.dp(2), at = y - all / 2;
        if (icon != null) icon.draw(c, x - k.dp(26), at, k.dp(52), color);
        else if (!number.isEmpty()) number.draw(c, x - room / 2f, at, room, true, look.text);
        below.draw(c, x - room / 2f, at + top + k.dp(2), room, true, icon != null ? look.text : look.dim);
    }
}
