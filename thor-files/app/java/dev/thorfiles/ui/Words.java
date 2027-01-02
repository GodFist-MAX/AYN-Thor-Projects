package dev.thorfiles.ui;

import android.graphics.Canvas;
import android.text.TextPaint;

/**
 * Text that a view draws itself, in up to a given number of lines. What doesn't fit is left out in the middle, so the
 * end of a file name stays, or at the end for other text. {@link #cut} says so, and the view then shows all of it
 * elsewhere.
 */
public final class Words {
    private static final String DOTS = "…";
    /** Where a line may end. The second ones only count if there is none of the first. */
    private static final String BREAKS = " -_,)]}/", WEAK = ".(+&'";

    private final TextPaint paint;
    private final float ascent, line;
    private final boolean middle;
    private int most;
    private CharSequence text = "";
    private String[] lines = {};
    private int fitted = -1;
    private float width;
    private boolean cut;

    public Words(TextPaint paint, int most, boolean middle) {
        this.paint = paint;
        this.most = most;
        this.middle = middle;
        ascent = -paint.ascent();
        line = (float) Math.ceil((ascent + paint.descent()) * 1.04);
    }

    public void set(CharSequence s) {
        text = s == null ? "" : s;
        fitted = -1;
    }

    public void most(int lines) {
        if (most == lines) return;
        most = lines;
        fitted = -1;
    }

    public CharSequence text() {
        return text;
    }

    public boolean isEmpty() {
        return text.length() == 0;
    }

    public TextPaint paint() {
        return paint;
    }

    /** Breaks the text into lines for this width. */
    public Words fit(int w) {
        if (fitted == w) return this;
        fitted = w;
        cut = false;
        width = 0;
        String s = text.toString();
        if (s.isEmpty() || w <= 0) {
            lines = new String[0];
            return this;
        }
        String[] found = new String[Math.min(most, 64)];
        int n = 0, at = 0;
        while (n < found.length) {
            int end = s.indexOf('\n', at);
            if (end < 0) end = s.length();
            int fits = paint.breakText(s, at, end, true, w, null);
            boolean whole = at + fits >= end;
            if (!whole && n == found.length - 1) {
                found[n++] = shorten(s.substring(at, end), w);
                cut = true;
                break;
            }
            if (whole) {
                found[n++] = s.substring(at, end);
                if (end == s.length()) break;
                at = end + 1;
                continue;
            }
            int to = at + Math.max(1, fits), strong = -1, weak = -1;
            // A name may break anywhere rather than leave half a line empty. Words stay whole.
            for (int i = to; i > at + (middle ? fits / 2 : 0) && strong < 0; i--) {
                if (i < end && s.charAt(i) == ' ' || BREAKS.indexOf(s.charAt(i - 1)) >= 0) strong = i;
                // The dot goes along with the ending.
                else if (weak < 0 && i < end && WEAK.indexOf(s.charAt(i)) >= 0) weak = i;
            }
            if (strong > 0) to = strong;
            else if (weak > 0) to = weak;
            if (Character.isLowSurrogate(s.charAt(to))) to--;
            found[n++] = s.substring(at, to);
            at = to;
            while (at < end && s.charAt(at) == ' ') at++;
        }
        lines = new String[n];
        System.arraycopy(found, 0, lines, 0, n);
        for (String l : lines) width = Math.max(width, paint.measureText(l));
        return this;
    }

    private String shorten(String s, int w) {
        float room = w - paint.measureText(DOTS);
        if (room <= 0) return DOTS;
        if (!middle) return s.substring(0, paint.breakText(s, true, room, null)) + DOTS;
        // With lines before it, this line is the rest of the name, and its end says more than its start.
        float tail = most > 1 ? room * 0.75f : room * 0.5f;
        int back = paint.breakText(s, false, tail, null);
        float used = paint.measureText(s, s.length() - back, s.length());
        int front = paint.breakText(s, true, room - used, null);
        if (front > 0 && Character.isHighSurrogate(s.charAt(front - 1))) front--;
        if (back > 0 && Character.isLowSurrogate(s.charAt(s.length() - back))) back--;
        return s.substring(0, front) + DOTS + s.substring(s.length() - back);
    }

    /** These count for the last {@link #fit}. */
    public int lines() {
        return lines.length;
    }

    public float width() {
        return width;
    }

    public float height() {
        return lines.length * line;
    }

    public float lineHeight() {
        return line;
    }

    /** Whether some of the text was left out. */
    public boolean cut() {
        return cut;
    }

    /** The width of the whole text in one line. */
    public float whole() {
        return paint.measureText(text, 0, text.length());
    }

    /** The width of its longest word, which a line needs if no word is to be broken. */
    public float longest() {
        float w = 0;
        for (String s : text.toString().split("\\s")) w = Math.max(w, paint.measureText(s));
        return w;
    }

    /** Draws with its upper left corner there. */
    public void draw(Canvas c, float x, float y, int color) {
        paint.setColor(color);
        for (int i = 0; i < lines.length; i++) c.drawText(lines[i], x, y + ascent + i * line, paint);
    }

    /** Draws every line in the middle of this width, or at its right end. */
    public void draw(Canvas c, float x, float y, float width, boolean center, int color) {
        paint.setColor(color);
        for (int i = 0; i < lines.length; i++) {
            float free = width - paint.measureText(lines[i]);
            c.drawText(lines[i], x + (center ? free / 2 : free), y + ascent + i * line, paint);
        }
    }
}
