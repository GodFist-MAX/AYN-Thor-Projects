package dev.thorfiles.scan.screens;

import android.graphics.Canvas;
import android.text.TextPaint;

/**
 * A text that a row draws itself, with what was found in it in another color and underlined. What doesn't fit is left out
 * in the middle of the last line, so that the end of a name stays. A line of a file begins later instead, so that what was
 * found in it always shows.
 */
final class Found {
    private static final String DOTS = "…", BREAKS = " -_.,)]}/";
    private static final int[] NOTHING = {};
    private static final int LINES = 2;

    private final TextPaint paint;
    private final float ascent, high, thick;
    private final boolean name;
    private String text = "";
    private int[] marks = NOTHING;
    private int fitted = -1, lines;
    /** For each line, where its text begins and ends, and the same for the rest of it behind what is left out. */
    private final int[] at = new int[4 * LINES];

    /** Either a name on up to two lines, or one line out of a file. */
    Found(TextPaint paint, boolean name, float thick) {
        this.paint = paint;
        this.name = name;
        this.thick = thick;
        ascent = -paint.ascent();
        high = (float) Math.ceil((ascent + paint.descent()) * 1.04);
    }

    /** With pairs of places that are marked, in order. */
    void set(String s, int[] found) {
        text = s;
        marks = found;
        fitted = -1;
    }

    float height() {
        return lines * high;
    }

    void fit(int width) {
        if (fitted == width) return;
        fitted = width;
        lines = 0;
        int n = text.length();
        if (n == 0 || width <= 0) return;
        if (!name) {
            int from = marks.length == 0 || paint.measureText(text, 0, marks[1]) <= width - paint.measureText(DOTS) ? 0 : whole(Math.max(0, marks[0] - 12));
            float room = width - (from > 0 ? paint.measureText(DOTS) : 0);
            int fits = paint.breakText(text, from, n, true, room, null);
            if (from + fits < n) fits = paint.breakText(text, from, n, true, room - paint.measureText(DOTS), null);
            int to = whole(from + fits);
            if (from > 0) line(0, 0, from, to);
            else line(0, to, to, to);
            return;
        }
        int from = 0;
        while (lines < LINES) {
            int fits = paint.breakText(text, from, n, true, width, null);
            if (from + fits >= n) {
                line(from, n, n, n);
                return;
            }
            if (lines == LINES - 1) break;
            int to = from + Math.max(1, fits);
            for (int i = to; i > from + fits / 2; i--) {
                if (BREAKS.indexOf(text.charAt(i - 1)) < 0) continue;
                to = i;
                break;
            }
            line(from, whole(to), n, n);
            from = whole(to);
            while (from < n - 1 && text.charAt(from) == ' ') from++;
        }
        // The line above has the start of the name, so the end says more here.
        float room = Math.max(0, width - paint.measureText(DOTS));
        int back = whole(n - paint.breakText(text, from, n, false, room * 0.75f, null));
        int front = whole(from + paint.breakText(text, from, n, true, room - paint.measureText(text, back, n), null));
        line(from, Math.min(front, back), back, n);
    }

    /** Never between the two halves of one character. */
    private int whole(int i) {
        return i > 0 && i < text.length() && Character.isLowSurrogate(text.charAt(i)) ? i - 1 : i;
    }

    private void line(int a, int b, int c, int d) {
        int i = 4 * lines++;
        at[i] = a;
        at[i + 1] = b;
        at[i + 2] = c;
        at[i + 3] = d;
    }

    void draw(Canvas c, float x, float y, int ink, int accent) {
        for (int i = 0; i < lines; i++) {
            float base = y + ascent + i * high;
            int a = at[4 * i], b = at[4 * i + 1], from = at[4 * i + 2], to = at[4 * i + 3];
            float end = part(c, x, base, a, b, ink, accent);
            if (from > b && from < to) end = dots(c, end, base, ink);
            end = part(c, end, base, from, to, ink, accent);
            if (!name && to < text.length()) dots(c, end, base, ink);
        }
    }

    private float dots(Canvas c, float x, float base, int ink) {
        paint.setColor(ink);
        c.drawText(DOTS, x, base, paint);
        return x + paint.measureText(DOTS);
    }

    private float part(Canvas c, float x, float base, int from, int to, int ink, int accent) {
        int pos = from;
        for (int m = 0; m + 1 < marks.length && pos < to; m += 2) {
            if (marks[m + 1] <= pos || marks[m] >= to) continue;
            x = piece(c, x, base, pos, Math.max(pos, marks[m]), ink, false);
            pos = Math.max(pos, marks[m]);
            x = piece(c, x, base, pos, Math.min(to, marks[m + 1]), accent, true);
            pos = Math.min(to, marks[m + 1]);
        }
        return piece(c, x, base, pos, to, ink, false);
    }

    private float piece(Canvas c, float x, float base, int from, int to, int color, boolean marked) {
        if (from >= to) return x;
        float wide = paint.measureText(text, from, to);
        paint.setColor(color);
        c.drawText(text, from, to, x, base, paint);
        if (marked) c.drawRect(x, base + thick * 1.4f, x + wide, base + thick * 2.4f, paint);
        return x + wide;
    }
}
