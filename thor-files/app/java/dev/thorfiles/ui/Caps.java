package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.text.TextPaint;

/** Draws the buttons of the controller as they are printed on the device: "A", "L1", or "L2 + A" for two of them. */
final class Caps {
    private static final String AND = " \\+ ";

    private final Kit k;
    private final TextPaint sign;
    /** They grow with the text beside them, but don't get smaller than this. */
    private final float unit;

    Caps(Kit k) {
        this.k = k;
        sign = Type.HEAD.paint(k.context, k.look.text);
        unit = Math.max(k.dp(1f), sign.getTextSize() / 13.5f);
        sign.setTextSize(11.5f * unit);
    }

    float width(String button) {
        float w = 0;
        for (String b : button.split(AND)) w += one(b) + (w == 0 ? 0 : k.dp(4));
        return w;
    }

    private float one(String b) {
        return Math.max(19 * unit, sign.measureText(b) + 10 * unit);
    }

    /** Returns where it ends. */
    float draw(Canvas c, String button, float x, float mid) {
        float half = 9.5f * unit, y = mid - (sign.ascent() + sign.descent()) / 2;
        for (String b : button.split(AND)) {
            float w = one(b), radius = b.length() == 1 ? half : 5 * unit;
            Drawn.box(c, x, mid - half, x + w, mid + half, radius, k.look.press);
            Drawn.frame(c, x, mid - half, x + w, mid + half, radius, k.dp(1), k.look.edge);
            c.drawText(b, x + (w - sign.measureText(b)) / 2, y, sign);
            x += w + k.dp(4);
        }
        return x - k.dp(4);
    }
}
