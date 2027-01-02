package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.text.TextPaint;

/** Draws the buttons of the controller as they are printed on the device: "A", "L1", or "L2 + A" for two of them. */
final class Caps {
    private static final String AND = " \\+ ";

    private final Kit k;
    private final TextPaint sign;

    Caps(Kit k) {
        this.k = k;
        sign = Type.HEAD.paint(k.context, k.look.text);
        sign.setTextSize(k.dp(11.5));
    }

    float width(String button) {
        float w = 0;
        for (String b : button.split(AND)) w += one(b) + (w == 0 ? 0 : k.dp(4));
        return w;
    }

    private float one(String b) {
        return Math.max(k.dp(19), sign.measureText(b) + k.dp(10));
    }

    /** Returns where it ends. */
    float draw(Canvas c, String button, float x, float mid) {
        float half = k.dp(9.5), y = mid - (sign.ascent() + sign.descent()) / 2;
        for (String b : button.split(AND)) {
            float w = one(b), radius = b.length() == 1 ? half : k.dp(5);
            Drawn.box(c, x, mid - half, x + w, mid + half, radius, k.look.press);
            Drawn.frame(c, x, mid - half, x + w, mid + half, radius, k.dp(1), k.look.edge);
            c.drawText(b, x + (w - sign.measureText(b)) / 2, y, sign);
            x += w + k.dp(4);
        }
        return x - k.dp(4);
    }
}
