package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.text.TextPaint;
import android.view.MotionEvent;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Type;

import java.util.function.Consumer;

/**
 * The names of the {@link Columns}. A tap on one sorts by it, a second tap turns the order round. The controller has a
 * menu for that, so the focus never stops here on its way from the list to the path.
 */
final class ColumnHead extends Drawn {
    private static final Order.By[] ALL = {Order.By.NAME, Order.By.KIND, Order.By.TIME, Order.By.SIZE};

    private final Consumer<Order> sort;
    private final TextPaint paint;
    private Order order = Order.NORMAL;
    private Columns columns;
    private int down = -1;

    ColumnHead(Kit k, Consumer<Order> sort) {
        super(k, 0);
        this.sort = sort;
        paint = Type.NOTE.paint(k.context, 0);
    }

    void set(Order o) {
        if (o.equals(order)) return;
        order = o;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        if (columns == null || columns.width != width) columns = new Columns(k, width);
        setMeasuredDimension(width, columns.any() ? (int) Math.max(k.dp(26), paint.getTextSize() * 1.8f) : 0);
    }

    /** Where the column starts, or -1 if it isn't there. */
    private int start(int i) {
        Columns c = columns;
        int end = getWidth() - k.dp(14), first = end - c.all();
        switch (ALL[i]) {
            case KIND: return c.kind > 0 ? first : -1;
            case TIME: return c.kind > 0 ? first + c.kind + c.gap : first;
            case SIZE: return end - c.size;
            default: return k.dp(12);
        }
    }

    private int at(float x) {
        for (int i = ALL.length - 1; i > 0; i--) {
            int s = start(i);
            if (s >= 0 && x >= s - columns.gap / 2f) return i;
        }
        return 0;
    }

    @Override
    protected void onDraw(Canvas c) {
        float mid = getHeight() / 2f, y = mid - (paint.ascent() + paint.descent()) / 2, arrow = k.dp(14);
        for (int i = 0; i < ALL.length; i++) {
            int x = start(i);
            if (x < 0) continue;
            boolean by = order.by == ALL[i];
            String s = ALL[i].label;
            float w = paint.measureText(s), from = ALL[i] == Order.By.SIZE ? getWidth() - k.dp(14) - w : x;
            if (down == i) box(c, from - k.dp(6), k.dp(2), from + w + k.dp(6), getHeight() - k.dp(2), k.dp(6), look.press);
            paint.setColor(by ? k.accent : look.dim);
            c.drawText(s, from, y, paint);
            if (!by) continue;
            // Up for what grows downwards: A to Z, old to new, small to large.
            boolean grows = (order.by == Order.By.NAME || order.by == Order.By.KIND) != order.turned;
            Icon a = grows ? Icons.CHEVRON_UP : Icons.CHEVRON_DOWN;
            a.draw(c, ALL[i] == Order.By.SIZE ? from - arrow - k.dp(2) : from + w + k.dp(2), mid - arrow / 2, arrow, k.accent);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                down = at(e.getX());
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                int i = down;
                down = -1;
                invalidate();
                if (i >= 0 && i == at(e.getX()) && e.getY() > -k.dp(10) && e.getY() < getHeight() + k.dp(10)) {
                    sort.accept(order.by == ALL[i] ? new Order(order.by, !order.turned, order.foldersFirst) : new Order(ALL[i], false, order.foldersFirst));
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                down = -1;
                invalidate();
                return true;
            default:
                return true;
        }
    }
}
