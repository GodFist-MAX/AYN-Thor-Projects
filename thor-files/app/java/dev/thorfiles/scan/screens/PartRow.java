package dev.thorfiles.scan.screens;

import android.graphics.Canvas;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;

/** A row with a bar below it that says how much of the whole it is, in the color that it has in the chart. */
final class PartRow extends Row {
    private double share = -1;
    private int color;

    PartRow(Kit k) {
        super(k);
    }

    static int heightOf(Kit k) {
        return Row.height(k, false) + k.dp(6);
    }

    /** From 0 to 1, or less than 0 for no bar. */
    PartRow share(double s, int c) {
        share = Math.min(1, s);
        color = c;
        changed();
        return this;
    }

    @Override
    protected int below() {
        return share < 0 ? 0 : k.dp(8);
    }

    @Override
    protected void drawBelow(Canvas c, int left, int right, int top) {
        float high = k.dp(4), y = top - k.dp(1);
        box(c, left, y, right, y + high, high / 2, look.press);
        if (share > 0) box(c, left, y, left + (float) Math.max(high, (right - left) * share), y + high, high / 2, color);
    }
}
