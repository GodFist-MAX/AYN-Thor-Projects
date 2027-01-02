package dev.thorfiles.scan.screens;

import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Which color of the chart stands for what, and how large it is. Two columns, read from top to bottom. */
final class Legend extends ViewGroup {
    private static final int COLUMNS = 2, LINE = 46;

    private final Kit k;
    /** A part keeps its view when its place changes, so that the focus stays where the user has put it. */
    private final Map<Object, Entry> entries = new HashMap<>();
    private List<Part> parts = Collections.emptyList();
    private Object lit;

    private static final class Entry extends Drawn {
        private final Words name, size;
        private Part part;
        private boolean lit;

        Entry(Kit k) {
            super(k, 10);
            name = new Words(Type.BODY.paint(k.context, 0), 1, true);
            size = new Words(Type.LABEL.paint(k.context, 0), 1, false);
        }

        void set(Part p) {
            part = p;
            name.set(p.name);
            size.set(Texts.size(p.bytes));
            setContentDescription(p.name + ", " + Texts.size(p.bytes));
            setOnClickListener(p.open == null ? null : v -> p.open.run());
            setClickable(p.open != null);
            invalidate();
        }

        void lit(boolean on) {
            if (lit == on) return;
            lit = on;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (isPressed()) box(c, 0, 0, w, h, radius(), look.press);
            else if (lit) box(c, 0, 0, w, h, radius(), k.mark());
            float s = k.dp(14), x = k.dp(10), y = (h - s) / 2;
            if (part.color != 0) box(c, x, y, x + s, y + s, k.dp(4), part.color);
            else frame(c, x, y, x + s, y + s, k.dp(4), k.dp(1.5), look.edge);
            size.fit(w / 2);
            size.draw(c, w - k.dp(10) - size.width(), (h - size.height()) / 2, look.text);
            int left = k.dp(34);
            name.fit((int) (w - k.dp(10) - size.width() - k.dp(10) - left));
            name.draw(c, left, (h - name.height()) / 2, look.text);
        }
    }

    Legend(Kit k) {
        super(k.context);
        this.k = k;
    }

    void set(List<Part> now) {
        parts = now;
        Set<Object> ids = new HashSet<>();
        for (Part p : now) {
            ids.add(p.id);
            Entry e = entries.get(p.id);
            if (e == null) {
                e = new Entry(k);
                entries.put(p.id, e);
                addView(e);
            }
            e.set(p);
            e.lit(p.id.equals(lit));
        }
        entries.entrySet().removeIf(e -> {
            if (ids.contains(e.getKey())) return false;
            removeView(e.getValue());
            return true;
        });
        requestLayout();
    }

    void light(Object id) {
        if (Objects.equals(lit, id)) return;
        lit = id;
        entries.forEach((other, e) -> e.lit(other.equals(id)));
    }

    /** The part that this view stands for, or null. */
    Object id(View v) {
        for (Map.Entry<Object, Entry> e : entries.entrySet()) if (e.getValue() == v) return e.getKey();
        return null;
    }

    private int rows() {
        return Math.max(1, (parts.size() + COLUMNS - 1) / COLUMNS);
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w), most = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(h);
        int line = Math.min(k.dp(LINE), most / rows());
        int cell = MeasureSpec.makeMeasureSpec((width - k.dp(12)) / COLUMNS, MeasureSpec.EXACTLY), high = MeasureSpec.makeMeasureSpec(line, MeasureSpec.EXACTLY);
        for (Entry e : entries.values()) e.measure(cell, high);
        setMeasuredDimension(width, resolveSize(line * rows(), h));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int rows = rows(), line = Math.min(k.dp(LINE), (b - t) / rows), cell = (r - l - k.dp(12)) / COLUMNS, top = (b - t - rows * line) / 2;
        for (int i = 0; i < parts.size(); i++) {
            int x = i / rows * (cell + k.dp(12)), y = top + i % rows * line;
            entries.get(parts.get(i).id).layout(x, y, x + cell, y + line);
        }
    }
}
