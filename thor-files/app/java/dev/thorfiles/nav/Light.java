package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.graphics.Rect;

import dev.thorfiles.ui.Colors;
import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;

/** A frame around the place where files would land. It covers the whole layer for effects and draws only there. */
final class Light extends Drawn {
    private Rect box;

    Light(Kit k) {
        super(k, 10);
    }

    /** In the coordinates of the layer. Null for nowhere. */
    void at(Rect r) {
        if (r == null ? box == null : r.equals(box)) return;
        box = r == null ? null : new Rect(r);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (box == null) return;
        int l = Math.max(0, box.left), t = Math.max(0, box.top), r = Math.min(getWidth(), box.right), b = Math.min(getHeight(), box.bottom);
        if (l >= r || t >= b) return;
        // So thin that the names below it can still be read.
        box(c, l, t, r, b, radius(), Colors.alpha(k.accent, 0.10));
        frame(c, l, t, r, b, radius(), k.dp(3), k.accent);
    }
}
