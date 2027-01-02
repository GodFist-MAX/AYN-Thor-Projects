package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.TextPaint;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** A small picture of a page or of a file, with its number or name below. The one that shows large has a thick frame. */
final class Stamp extends Drawn {
    private static final Paint PICTURE = new Paint(Paint.FILTER_BITMAP_FLAG);

    private final Rect from = new Rect();
    private final RectF to = new RectF();
    private final TextPaint ink = new TextPaint(Type.NOTE.paint(k.context, look.text));
    private final Words label = new Words(ink, 1, true);
    private Bitmap picture;
    private Icon icon;
    private int color;
    private boolean whole, now;

    Stamp(Kit k) {
        super(k, 8);
    }

    /** What shows while there is no picture. */
    Stamp icon(Icon i, int color) {
        icon = i;
        this.color = color;
        return this;
    }

    /** whole: nothing of the picture is cut off. */
    Stamp picture(Bitmap b, boolean whole) {
        picture = b;
        this.whole = whole;
        invalidate();
        return this;
    }

    Stamp label(String s) {
        label.set(s);
        setContentDescription(s);
        invalidate();
        return this;
    }

    Stamp now(boolean b) {
        now = b;
        setSelected(b);
        invalidate();
        return this;
    }

    private static int line(Kit k) {
        return (int) Math.ceil(Type.NOTE.size(k.context) * 1.3);
    }

    /** The height of a cell of this width, with a picture that is so many times as high as wide. */
    static int height(Kit k, int width, double ratio, boolean label) {
        return (int) Math.round((width - 2 * k.dp(7)) * ratio) + 2 * k.dp(7) + (label ? line(k) + k.dp(2) : 0);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), m = k.dp(7), thick = k.dp(3);
        float under = label.isEmpty() ? 0 : line(k) + k.dp(2), r = w - m, b = h - m - under, round = k.dp(4);
        if (isPressed()) box(c, k.dp(1), k.dp(1), w - k.dp(1), h - k.dp(1), radius(), look.press);
        to.set(m, m, r, b);
        if (picture == null) {
            box(c, m, m, r, b, round, look.tint(color));
            float s = Math.min(r - m, b - m) * 0.45f;
            if (icon != null) icon.draw(c, (w - s) / 2, m + (b - m - s) / 2, s, look.onTint(color));
        } else {
            float pw = picture.getWidth(), ph = picture.getHeight(), a = (r - m) / pw, z = (b - m) / ph, s = whole ? Math.min(a, z) : Math.max(a, z);
            float cw = Math.min(pw, (r - m) / s), ch = Math.min(ph, (b - m) / s);
            from.set(Math.round((pw - cw) / 2), Math.round((ph - ch) / 2), Math.round((pw + cw) / 2), Math.round((ph + ch) / 2));
            float x = (m + r) / 2, y = (m + b) / 2;
            to.set(x - cw * s / 2, y - ch * s / 2, x + cw * s / 2, y + ch * s / 2);
            PICTURE.setFilterBitmap(s < 3);
            c.drawBitmap(picture, from, to, PICTURE);
            frame(c, to.left, to.top, to.right, to.bottom, k.dp(1), Math.max(1, k.dp(1)), look.edge);
        }
        if (now) frame(c, to.left - thick - 1, to.top - thick - 1, to.right + thick + 1, to.bottom + thick + 1, round + thick, thick, k.accent);
        if (under == 0) return;
        ink.setColor(now ? k.accent : look.text);
        ink.setFakeBoldText(now);
        label.fit(w - 2 * k.dp(4)).draw(c, k.dp(4), b + k.dp(5), w - 2 * k.dp(4), true, ink.getColor());
    }
}
