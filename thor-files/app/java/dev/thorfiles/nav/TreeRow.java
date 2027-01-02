package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.view.MotionEvent;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** One line of the tree: an arrow if there are folders below it, an icon and a name. */
final class TreeRow extends Drawn {
    private final Words name, note;
    private Icon icon;
    private int depth, color, noteColor;
    private Boolean open;
    private boolean here;
    private double used;
    private Runnable onArrow;
    private boolean downOnArrow;

    TreeRow(Kit k) {
        super(k, 9);
        name = new Words(Type.NOTE.paint(k.context, 0), 2, true);
        name.paint().setTextSize(Type.LABEL.size(k.context) * 0.97f);
        note = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        note.paint().setTextSize(Type.NOTE.size(k.context) * 0.95f);
    }

    static int height(Kit k, boolean noted) {
        float name = Type.LABEL.size(k.context), note = Type.NOTE.size(k.context);
        return Math.round(noted ? Math.max(k.dp(52), name * 1.3f + note * 1.3f + k.dp(14)) : Math.max(k.dp(40), name * 2.5f + k.dp(2)));
    }

    /** Open is null where nothing is below. Used is how full it is, or less than 0. */
    void set(int depth, Icon icon, int color, String name, String note, int noteColor, double used, Boolean open, boolean here, Runnable onArrow) {
        this.depth = depth;
        this.icon = icon;
        this.color = color;
        this.name.set(name);
        this.note.set(note);
        this.noteColor = noteColor == 0 ? look.dim : noteColor;
        this.used = used;
        this.open = open;
        this.here = here;
        this.onArrow = onArrow;
        setSelected(here);
        setContentDescription(name);
        setStateDescription(open == null ? null : open ? "Open" : "Closed");
        invalidate();
    }

    private int arrow() {
        return k.dp(4) + Math.min(depth, 8) * k.dp(13);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), side = k.dp(4);
        if (isPressed()) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), look.press);
        else if (here) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), k.mark());
        float x = arrow() + k.dp(4), mid = h / 2f, a = k.dp(16), s = k.dp(21);
        if (open != null) (open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT).draw(c, x, mid - a / 2, a, look.dim);
        x += a + k.dp(5);
        icon.draw(c, x, mid - s / 2, s, color);
        x += s + k.dp(9);
        int room = Math.max(1, (int) (w - x - k.dp(8)));
        name.fit(room);
        note.fit(room);
        float bar = used >= 0 ? k.dp(8) : 0, y = mid - (name.height() + note.height() + bar) / 2;
        name.draw(c, x, y, here ? k.accent : look.text);
        note.draw(c, x, y + name.height(), noteColor);
        if (used < 0) return;
        float t = y + name.height() + note.height() + k.dp(4), b = t + k.dp(3), r = w - k.dp(14);
        box(c, x, t, r, b, k.dp(1.5), look.press);
        box(c, x, t, (float) (x + Math.max(k.dp(3), (r - x) * used)), b, k.dp(1.5), used > 0.92 ? look.bad : k.accent);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean on = open != null && e.getX() < arrow() + k.dp(28);
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) downOnArrow = on;
        if (e.getActionMasked() == MotionEvent.ACTION_UP && downOnArrow && on && isPressed()) {
            setPressed(false);
            cancelLongPress();
            onArrow.run();
            return true;
        }
        return super.onTouchEvent(e);
    }
}
