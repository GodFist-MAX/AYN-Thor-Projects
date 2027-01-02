package dev.thorfiles.nav;

import android.graphics.Canvas;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Row;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

/** A file in a list, with its type, date and size in {@link Columns}, or date and size below each other in a narrow list. */
final class FileRow extends Row {
    private final Words kind, date, size;
    private Columns columns;

    FileRow(Kit k) {
        super(k);
        kind = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        date = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        size = new Words(Type.NOTE.paint(k.context, 0), 1, false);
        iconSize(34);
    }

    /** With room for a name of two lines. The density goes from 0 for many rows to 2 for large ones. */
    static int height(Kit k, int density) {
        int least = k.dp(density == 0 ? 41 : density == 1 ? 47 : 56);
        return Math.max(least, Math.round(Type.BODY.size(k.context) * 2.45f + k.dp(4)));
    }

    void set(Columns c, String kindNow, String dateNow, String sizeNow) {
        columns = c;
        kind.set(kindNow);
        date.set(dateNow);
        size.set(sizeNow);
        if (c.any()) end(null);
        else end(sizeNow.isEmpty() || dateNow.isEmpty() ? sizeNow + dateNow : sizeNow + "\n" + dateNow);
    }

    /** Only the size is different. */
    void size(String now) {
        if (now.contentEquals(size.text())) return;
        set(columns, kind.text().toString(), date.text().toString(), now);
    }

    @Override
    protected int endWidth(int width) {
        return columns == null ? 0 : columns.all();
    }

    @Override
    protected void drawEnd(Canvas c, int left, int right, int height) {
        int ink = look.dim, x = left;
        if (columns.kind > 0) {
            kind.fit(columns.kind);
            kind.draw(c, x, (height - kind.height()) / 2, ink);
            x += columns.kind + columns.gap;
        }
        date.fit(columns.date + columns.gap);
        date.draw(c, x, (height - date.height()) / 2, ink);
        size.fit(columns.size);
        size.draw(c, right - size.width(), (height - size.height()) / 2, ink);
    }
}
