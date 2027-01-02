package dev.thorfiles.edit;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.TypedValue;

import dev.thorfiles.ui.Colors;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.view.RollView;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Two texts next to each other. Lines that belong together stand at the same height. What is only in the first text has
 * a minus and the color for bad, what is only in the second one a plus and the color for good.
 */
final class CompareView extends RollView {
    interface Host {
        /** Another difference is the one that is looked at. */
        void moved();

        void next();

        void hold(boolean second, int line);

        void size(float sp);
    }

    private static final int KEPT = 400;

    private final Host host;
    private final Paint digits, note;
    private final int[] soft = new int[2], strong = new int[2], sign = new int[2];
    private final Rope[] text = new Rope[2];
    private final Map<Integer, LineBox> first = boxes(), second = boxes();
    private final Map<Integer, int[][]> inside = boxes();
    private Compare.Rows rows;
    private Compare.Options options;
    private LineBox.Pen pen;
    private boolean wrap = true;
    private float sp = CodeView.NORMAL, gutter, side;
    private int now = -1;
    private boolean jumps;

    private static <T> Map<Integer, T> boxes() {
        return new LinkedHashMap<Integer, T>(128, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, T> e) {
                return size() > KEPT;
            }
        };
    }

    CompareView(Kit k, Host host) {
        super(k);
        this.host = host;
        Look l = k.look;
        digits = new Paint(Type.NOTE.paint(k.context, l.dim));
        digits.setTypeface(Type.MONO.face());
        note = new Paint(Type.LABEL.paint(k.context, l.dim));
        sign[0] = l.bad;
        sign[1] = l.good;
        for (int i = 0; i < 2; i++) {
            soft[i] = l.tint(sign[i]);
            strong[i] = strong(l, sign[i]);
        }
        setBackgroundColor(l.ground);
        setContentDescription("The two texts");
    }

    /** As much of a color as the text on it can bear. */
    static int strong(Look l, int color) {
        for (double share = l.night ? 0.44 : 0.36; share > 0; share -= 0.02) {
            int f = Colors.mix(l.ground, color, share);
            if (Colors.contrast(l.text, f) >= l.ratio) return f;
        }
        return l.ground;
    }

    /** If the texts are the same as before, what the user looks at stays where it is. */
    void set(Rope a, Rope b, Compare.Rows to, Compare.Options options) {
        boolean same = text[0] == a && text[1] == b && count() > 0;
        int row = same ? anchor() : 0, inFirst = same ? rows.a(row) : -1, inSecond = same ? rows.b(row) : -1;
        float y = same ? y(row) : 0;
        text[0] = a;
        text[1] = b;
        rows = to;
        this.options = options;
        inside.clear();
        now = -1;
        if (!same) {
            fresh(0);
            return;
        }
        int i = to.row(inFirst, inSecond);
        jumps = true;
        anew(0);
        place(i, 0);
        roll(-y);
        jumps = false;
        now = to.hunks.length == 0 ? -1 : to.hunk(i);
        host.moved();
    }

    /** What the user looks at: the difference, or else the first line that shows. */
    private int anchor() {
        if (now() >= 0) {
            float y = y(rows.hunks[now]);
            if (y >= 0 && y < getHeight()) return rows.hunks[now];
        }
        int i = top();
        while (i + 1 < count() && (y(i) < 0 || rows.kind(i) == Compare.Rows.FOLDED) && y(i + 1) < getHeight()) i++;
        return i;
    }

    void look(boolean wrap, float sp) {
        this.wrap = wrap;
        this.sp = Math.max(CodeView.LEAST, Math.min(CodeView.MOST, sp));
        if (wrap) side = 0;
        fresh(part());
    }

    private void fresh(float part) {
        pen = null;
        first.clear();
        second.clear();
        if (rows == null || getWidth() == 0) return;
        float size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());
        digits.setTextSize(size * 0.82f);
        int n = Math.max(2, Integer.toString(Math.max(text[0].lines(), text[1].lines())).length());
        gutter = (float) Math.ceil(digits.measureText("0") * (n + 2)) + k.dp(12);
        pen = new LineBox.Pen(size, wrap ? Math.max(1, (int) (column() - gutter - k.dp(8))) : 0, 4);
        anew(part);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float part = pen == null ? 0 : part();
        if (w != ow) fresh(part);
        super.onSizeChanged(w, h, ow, oh);
    }

    /** The width of one of the two columns. At the right edge is the map of all differences. */
    private float column() {
        return (getWidth() - k.dp(10)) / 2f;
    }

    private LineBox box(int i, int line) {
        Map<Integer, LineBox> boxes = i == 0 ? first : second;
        LineBox b = boxes.get(line);
        if (b == null) {
            b = LineBox.of(pen, text[i], line, new LineBox.Ink() {
                @Override
                public void tokens(String piece, int start, boolean last, Tokens out) {
                }

                @Override
                public int ink(int kind) {
                    return k.look.text;
                }
            });
            boxes.put(line, b);
        }
        return b;
    }

    // The rows.

    @Override
    protected int count() {
        return rows == null || pen == null ? 0 : rows.count();
    }

    @Override
    protected float height(int row) {
        if (rows.kind(row) == Compare.Rows.FOLDED) return Math.max(k.dp(34), pen.high * 1.7f);
        int a = rows.a(row), b = rows.b(row);
        return Math.max(a < 0 ? 1 : box(0, a).rows(), b < 0 ? 1 : box(1, b).rows()) * pen.high;
    }

    @Override
    protected void draw(Canvas c, int row, float y, float height) {
        if (rows.kind(row) == Compare.Rows.FOLDED) {
            fill.setColor(k.look.card);
            c.drawRect(0, y + k.dp(2), getWidth() - k.dp(10), y + height - k.dp(2), fill);
            String s = "⋯  " + Texts.count(rows.folded(row), "equal line", "equal lines");
            c.drawText(s, (getWidth() - note.measureText(s)) / 2, y + (height - note.ascent() - note.descent()) / 2, note);
            return;
        }
        side(c, 0, row, rows.a(row), 0, y, height);
        side(c, 1, row, rows.b(row), column(), y, height);
        fill.setColor(k.look.line);
        c.drawRect(column() - k.dp(0.5f), y, column() + k.dp(0.5f), y + height, fill);
    }

    private void side(Canvas c, int i, int row, int line, float x, float y, float height) {
        float left = x + gutter, right = x + column();
        boolean changed = rows.kind(row) != Compare.Rows.SAME;
        if (line < 0) {
            if (!changed) return;
            fill.setColor(k.look.card);
            c.drawRect(left - k.dp(4), y, right, y + height, fill);
            return;
        }
        LineBox b = box(i, line);
        if (changed) {
            fill.setColor(soft[i]);
            c.drawRect(left - k.dp(4), y, right, y + height, fill);
            fill.setColor(sign[i]);
            float mid = y + pen.high / 2f, at = left - k.dp(12), r = k.dp(4);
            c.drawRect(at - r, mid - k.dp(0.8f), at + r, mid + k.dp(0.8f), fill);
            if (i == 1) c.drawRect(at - k.dp(0.8f), mid - r, at + k.dp(0.8f), mid + r, fill);
        }
        String n = Integer.toString(line + 1);
        digits.setColor(changed ? k.look.text : k.look.dim);
        c.drawText(n, left - k.dp(20) - digits.measureText(n), y + pen.base, digits);
        c.save();
        c.clipRect(left - k.dp(2), y, right - k.dp(2), y + height);
        int[] parts = rows.kind(row) == Compare.Rows.CHANGED ? inside(row)[i] : null;
        int from = Math.max(0, (int) (-y / pen.high)), to = Math.min(b.rows(), (int) Math.ceil((getHeight() - y) / pen.high));
        for (int r = from; r < to; r++) {
            float at = y + r * pen.high;
            if (parts != null) for (int p = 0; p < parts.length; p += 2) part(c, i, b, r, Math.max(parts[p], b.start(r)), Math.min(parts[p + 1], b.end(r)), left - side, at);
            b.draw(c, r, left - side, at);
        }
        c.restore();
    }

    private void part(Canvas c, int i, LineBox b, int row, int from, int to, float left, float y) {
        if (from >= to) return;
        fill.setColor(strong[i]);
        b.mark(c, row, from, to, left, y, fill);
        float x1 = left + b.x(from, row), x2 = left + b.x(to, row);
        fill.setColor(sign[i]);
        c.drawRect(Math.min(x1, x2), y + pen.high - k.dp(2), Math.max(x1, x2), y + pen.high - k.dp(0.5f), fill);
    }

    private int[][] inside(int row) {
        int[][] p = inside.get(row);
        if (p == null) {
            String a = text[0].line(rows.a(row)), b = text[1].line(rows.b(row));
            p = Compare.inside(a, b, options);
            // If nothing is left of a line, the color of the whole line says enough.
            if (p[0].length == 2 && p[0][0] == 0 && p[0][1] == a.length() && p[1].length == 2 && p[1][0] == 0 && p[1][1] == b.length()) p = new int[2][0];
            inside.put(row, p);
        }
        return p;
    }

    @Override
    protected void over(Canvas c) {
        if (rows == null || pen == null) return;
        float mid = column(), edge = getWidth() - k.dp(10);
        if (now >= 0 && now < rows.hunks.length) {
            float a = y(rows.hunks[now]), b = y(rows.end(now));
            fill.setColor(k.accent);
            if (b > 0 && a < getHeight()) for (int i = 0; i < 2; i++) c.drawRect(i * mid + k.dp(i == 0 ? 4 : 1), a, i * mid + k.dp(i == 0 ? 7 : 4), b, fill);
        }
        // Where in the whole the differences are.
        fill.setColor(k.look.card);
        c.drawRect(edge + k.dp(2), 0, getWidth(), getHeight(), fill);
        float all = Math.max(1, rows.count()), high = getHeight(), last = -10;
        for (int h = 0; h < rows.hunks.length; h++) {
            float y = rows.hunks[h] / all * high;
            if (y - last < k.dp(1.5f) && h != now) continue;
            last = y;
            byte kind = rows.kind(rows.hunks[h]);
            fill.setColor(h == now ? k.accent : kind == Compare.Rows.ADDED ? sign[1] : sign[0]);
            c.drawRect(edge + k.dp(h == now ? 1 : 3), y, getWidth(), Math.max(y + k.dp(h == now ? 3 : 2), rows.end(h) / all * high), fill);
        }
    }

    // Moving.

    /** The difference that is looked at, or -1 if there is none. */
    int now() {
        return rows == null ? -1 : Math.min(now, rows.hunks.length - 1);
    }

    void jump(int hunk) {
        if (rows == null || hunk < 0 || hunk >= rows.hunks.length) return;
        now = hunk;
        jumps = true;
        show(rows.hunks[hunk]);
        jumps = false;
        invalidate();
        host.moved();
    }

    @Override
    protected void moved() {
        if (jumps || rows == null || rows.hunks.length == 0) return;
        // The one that the user went to stays, as long as it shows.
        if (now >= 0 && now < rows.hunks.length && y(rows.end(now)) > 0 && y(rows.hunks[now]) < getHeight() * 0.9f) return;
        int n = atEnd() && !atStart() ? rows.hunks.length - 1 : rows.hunk(top());
        if (n == now) return;
        now = n;
        host.moved();
    }

    @Override
    public boolean press(Press p) {
        if (!p.is(Press.Key.A)) return super.press(p);
        host.next();
        return true;
    }

    @Override
    public String hint() {
        return rows != null && rows.hunks.length > 0 ? "Next" : null;
    }

    @Override
    protected boolean slide(float dx) {
        if (wrap || pen == null) return false;
        float most = 0;
        for (int i = top(), n = 0; i < count() && n < 200; i++, n++) {
            if (rows.kind(i) == Compare.Rows.FOLDED) continue;
            if (rows.a(i) >= 0) most = Math.max(most, box(0, rows.a(i)).width(0));
            if (rows.b(i) >= 0) most = Math.max(most, box(1, rows.b(i)).width(0));
            if (y(i) > getHeight()) break;
        }
        float to = Math.max(0, Math.min(Math.max(side, most - column() + gutter + k.dp(40)), side + dx));
        if (to == side) return false;
        side = to;
        invalidate();
        return true;
    }

    @Override
    protected void sized(float by, boolean done) {
        if (done) host.size(sp);
        else look(wrap, sp * by);
    }

    @Override
    protected void tapped(int row, float x, float y) {
        if (row >= count()) return;
        if (rows.kind(row) == Compare.Rows.FOLDED) {
            unfold(row);
            return;
        }
        if (rows.kind(row) == Compare.Rows.SAME) return;
        now = rows.hunk(row);
        invalidate();
        host.moved();
    }

    private void unfold(int row) {
        rows = rows.unfold(row);
        inside.clear();
        anew(part());
    }

    @Override
    protected boolean held(int row, float x, float y) {
        if (row >= count() || rows.kind(row) == Compare.Rows.FOLDED) return false;
        boolean right = x >= column();
        int line = right ? rows.b(row) : rows.a(row);
        if (line < 0) return false;
        host.hold(right, line);
        return true;
    }

    @Override
    protected String bubble(int row) {
        int line = rows.a(row) >= 0 ? rows.a(row) : rows.b(row);
        return Integer.toString(line + 1);
    }
}
