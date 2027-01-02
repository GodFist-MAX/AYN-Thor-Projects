package dev.thorfiles.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Views side by side, as many as fit, and the rest on further lines. */
public final class Flow extends ViewGroup {
    private final int gap;
    private final boolean atEnd;

    Flow(Context c, int gap, boolean atEnd) {
        super(c);
        this.gap = gap;
        this.atEnd = atEnd;
    }

    @Override
    protected void onMeasure(int w, int h) {
        int room = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE / 2 : MeasureSpec.getSize(w);
        int inner = room - getPaddingLeft() - getPaddingRight();
        int y = place(inner, false), widest = 0, x = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            x += (x == 0 ? 0 : gap) + v.getMeasuredWidth();
            widest = Math.max(widest, x);
        }
        int width = MeasureSpec.getMode(w) == MeasureSpec.EXACTLY ? room : Math.min(room, widest + getPaddingLeft() + getPaddingRight());
        setMeasuredDimension(width, resolveSize(y, h));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        place(r - l - getPaddingLeft() - getPaddingRight(), true);
    }

    /** Goes through the lines, and lays them out if asked to. Returns the height. */
    private int place(int inner, boolean layout) {
        int y = getPaddingTop(), from = 0, n = getChildCount();
        boolean any = false;
        while (from < n) {
            int x = 0, high = 0, to = from;
            for (; to < n; to++) {
                View v = getChildAt(to);
                if (v.getVisibility() == GONE) continue;
                if (!layout) v.measure(MeasureSpec.makeMeasureSpec(inner, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                int next = x + (x == 0 ? 0 : gap) + v.getMeasuredWidth();
                if (next > inner && x > 0) break;
                x = next;
                high = Math.max(high, v.getMeasuredHeight());
            }
            if (high > 0) {
                if (any) y += gap;
                any = true;
                if (layout) line(from, to, getPaddingLeft() + (atEnd ? inner - x : 0), y, high);
                y += high;
            }
            from = to;
        }
        return y + getPaddingBottom();
    }

    private void line(int from, int to, int x, int y, int high) {
        for (int i = from; i < to; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            int top = y + (high - v.getMeasuredHeight()) / 2;
            v.layout(x, top, x + v.getMeasuredWidth(), top + v.getMeasuredHeight());
            x += v.getMeasuredWidth() + gap;
        }
    }
}
