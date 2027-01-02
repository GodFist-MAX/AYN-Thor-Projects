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
    /** In a wide font and a large size, "Photos, 2.1 GB free of 64 GB" takes three lines. */
    private static final int NAME_LINES = 2, NOTE_LINES = 3;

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
        name = new Words(Type.NOTE.paint(k.context, 0), NAME_LINES, true);
        name.paint().setTextSize(Type.LABEL.size(k.context) * 0.97f);
        note = new Words(Type.NOTE.paint(k.context, 0), NOTE_LINES, false);
        note.paint().setTextSize(Type.NOTE.size(k.context) * 0.95f);
    }

    /** A number for what has to fit into a row of this width. Rows with the same number are equally high. */
    int shape(int depth, String name, String note, int width) {
        if (note == null) return 0;
        this.depth = depth;
        this.name.set(name);
        this.note.set(note);
        int room = room(width);
        return 1 + Math.max(0, this.name.fit(room).lines() - 1) * NOTE_LINES + Math.max(0, this.note.fit(room).lines() - 1);
    }

    static int height(Kit k, int shape) {
        float name = Type.LABEL.size(k.context) * 1.3f, note = Type.NOTE.size(k.context) * 1.3f;
        if (shape == 0) return Math.round(Math.max(k.dp(40), name * NAME_LINES));
        int names = 1 + (shape - 1) / NOTE_LINES, notes = 1 + (shape - 1) % NOTE_LINES;
        return Math.round(Math.max(k.dp(52), names * name + notes * note + k.dp(14)));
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

    private int icon() {
        return arrow() + k.dp(25);
    }

    private int text() {
        return icon() + k.dp(30);
    }

    private int room(int width) {
        return Math.max(1, width - text() - k.dp(8));
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight(), side = k.dp(4);
        if (isPressed()) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), look.press);
        else if (here) box(c, side, k.dp(1), w - side, h - k.dp(1), radius(), k.mark());
        float x = text(), mid = h / 2f, a = k.dp(16), s = k.dp(21);
        if (open != null) (open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT).draw(c, arrow() + k.dp(4), mid - a / 2, a, look.dim);
        icon.draw(c, icon(), mid - s / 2, s, color);
        name.fit(room(w));
        note.fit(room(w));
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
