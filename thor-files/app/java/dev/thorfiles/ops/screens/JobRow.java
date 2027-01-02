package dev.thorfiles.ops.screens;

import android.graphics.Canvas;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;

/** A line of a list with how far something is below it. The one of {@link Row} turns red at its end, as for a full disk. */
final class JobRow extends Row {
    private double done = -1;
    private boolean chosen;

    JobRow(Kit k) {
        super(k);
    }

    /** The one that the other display shows. It has the color of a marked one, but no check mark. */
    void chosen(boolean b) {
        chosen = b;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (chosen && !isPressed()) box(c, k.dp(4), k.dp(1), getWidth() - k.dp(4), getHeight() - k.dp(1), radius(), k.mark());
        super.onDraw(c);
    }

    /** From 0 to 1, or less for none. */
    void done(double part) {
        done = part;
        changed();
    }

    @Override
    protected int below() {
        return done < 0 ? 0 : k.dp(9);
    }

    @Override
    protected void drawBelow(Canvas c, int left, int right, int top) {
        if (done < 0) return;
        int height = k.dp(4);
        box(c, left, top, right, top + height, height / 2f, look.press);
        box(c, left, top, left + (float) Math.max(height, (right - left) * done), top + height, height / 2f, k.accent);
    }
}
