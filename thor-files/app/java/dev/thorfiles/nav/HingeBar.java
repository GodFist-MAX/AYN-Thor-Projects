package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.graphics.Rect;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/**
 * A finger can't get across the hinge. So while files are dragged, two fields stand there: what is let go on them is
 * copied or moved into the pane on the other display.
 */
final class HingeBar extends Drawn {
    private final boolean down;
    private final Spot to;
    private final Words copy, move;
    private int over = -1;

    /** Down: the other display is the one below. To is null if its pane shows no folder that files can go into. */
    HingeBar(Kit other, boolean down, Spot to) {
        super(other, 14);
        this.down = down;
        this.to = to;
        copy = new Words(Type.LABEL.paint(k.context, 0), 2, true);
        move = new Words(Type.LABEL.paint(k.context, 0), 2, true);
        copy.set(to != null ? "Copy to " + to.name() : down ? "Files can't go into the lower pane now" : "Files can't go into the upper pane now");
        move.set(to == null ? null : "Move to " + to.name());
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), k.dp(84));
    }

    private int fields() {
        return to == null ? 1 : 2;
    }

    private Rect field(int i) {
        int gap = k.dp(10), wide = Math.min(getWidth() - 2 * gap, k.dp(640)), x = (getWidth() - wide) / 2, each = (wide - (fields() - 1) * gap) / fields();
        return new Rect(x + i * (each + gap), gap, x + i * (each + gap) + each, getHeight() - gap);
    }

    /** What a drop at this place of the bar means, or null. Only that field lights up. */
    Drag.Target target(float x, float y) {
        int now = -1;
        for (int i = 0; i < fields(); i++) if (to != null && field(i).contains((int) x, (int) y)) now = i;
        if (now != over) {
            over = now;
            invalidate();
        }
        if (now < 0) return null;
        return new Drag.Target(to.name(), to.save(), null, null).move(now == 1);
    }

    @Override
    protected void onDraw(Canvas c) {
        for (int i = 0; i < fields(); i++) {
            Rect r = field(i);
            boolean lit = i == over;
            int ink = lit ? look.on(k.accent) : to == null ? look.dim : look.text;
            box(c, r.left, r.top, r.right, r.bottom, radius(), lit ? k.accent : look.menu);
            frame(c, r.left, r.top, r.right, r.bottom, radius(), k.dp(2), to == null ? look.line : k.accent);
            Words words = i == 0 ? copy : move;
            Icon icon = to == null ? null : i == 1 ? Icons.MOVE : down ? Icons.COPY_DOWN : Icons.COPY_UP;
            float size = icon == null ? 0 : k.dp(24), gap = icon == null ? 0 : k.dp(10);
            words.fit((int) (r.width() - k.dp(24) - size - gap));
            float x = r.centerX() - (words.width() + size + gap) / 2;
            if (icon != null) icon.draw(c, x, r.centerY() - size / 2, size, ink);
            words.draw(c, x + size + gap, r.centerY() - words.height() / 2, ink);
        }
    }
}
