package dev.thorfiles.scan.screens;

import android.graphics.Canvas;

import dev.thorfiles.scan.Search;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** A file that can lie anywhere: its name, the line with the text that was asked for, its folder, its size and its time. */
final class HitRow extends Row {
    private static final int[] NOTHING = {};
    private static final int WIDE = 620;

    private final Found name, line;
    private final Words folder, size, time;
    private final int timeWidth, sizeWidth;
    private boolean wide;
    private int sizeInk;

    HitRow(Kit k) {
        super(k);
        name = new Found(Type.BODY.paint(k.context, 0), true, k.dp(1));
        line = new Found(Type.NOTE.paint(k.context, 0), false, k.dp(1));
        folder = new Words(Type.NOTE.paint(k.context, 0), 1, true);
        size = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        time = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        timeWidth = (int) Math.ceil(Type.NOTE.paint(k.context, 0).measureText("Dec 28, 2028"));
        sizeWidth = (int) Math.ceil(Type.NOTE.paint(k.context, 0).measureText("888.8 MB"));
    }

    static int heightOf(Kit k, boolean withLine) {
        return Row.height(k, false) + (withLine ? Math.round(Type.NOTE.size(k.context) * 1.3f) : 0);
    }

    /** With the places in the name that were asked for, and the line of text or null. */
    void set(String title, int[] marks, Search.Find find, String in, String bytes, String when) {
        name.set(title, marks);
        line.set(find == null ? "" : find.line + ": " + find.text, find == null ? NOTHING : shift(find));
        folder.set(in);
        size.set(bytes);
        time.set(when);
        setContentDescription(title + ", " + in + ", " + bytes);
        invalidate();
    }

    /** Another ink for what stands in the place of the size. 0 for the usual one. */
    void sizeInk(int color) {
        sizeInk = color;
        invalidate();
    }

    private static int[] shift(Search.Find f) {
        int by = String.valueOf(f.line).length() + 2;
        return new int[]{f.from + by, f.to + by};
    }

    /** It draws all of its texts itself. The icon and what lies behind them stay as they are in every row. */
    @Override
    protected int endWidth(int width) {
        wide = width >= k.dp(WIDE);
        return Math.max(1, width - k.dp(12 + 40 + 12 + 14));
    }

    @Override
    protected void drawEnd(Canvas c, int left, int right, int height) {
        int room = right - left - k.dp(16), ink = sizeInk != 0 ? sizeInk : look.dim;
        size.fit(k.dp(200));
        time.fit(k.dp(200));
        if (wide) {
            size.draw(c, right - size.width(), (height - size.height()) / 2, ink);
            int at = right - Math.max(sizeWidth, (int) size.width()) - k.dp(20);
            time.draw(c, at - time.width(), (height - time.height()) / 2, look.dim);
            room = at - Math.max(timeWidth, (int) time.width()) - k.dp(20) - left;
        } else {
            float all = size.height() + time.height(), widest = Math.max(size.width(), time.width());
            size.draw(c, right - size.width(), (height - all) / 2, ink);
            time.draw(c, right - time.width(), (height - all) / 2 + size.height(), look.dim);
            room -= (int) Math.ceil(widest);
        }
        name.fit(room);
        line.fit(room);
        folder.fit(room);
        float y = (height - name.height() - line.height() - folder.height()) / 2;
        name.draw(c, left, y, look.text, k.accent);
        y += name.height();
        line.draw(c, left, y, look.text, k.accent);
        folder.draw(c, left, y + line.height(), look.dim);
    }
}
