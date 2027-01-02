package dev.thorfiles.edit;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.TabStopSpan;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One line of a text as it stands on the display, in one or more rows. Places count from the start of the line. Most
 * lines are a {@link Grid} of letters of the same width. Lines with anything else, such as Arabic, Chinese or emojis,
 * are laid out by Android. Lines that are longer than a book are cut into pieces that only exist while they show.
 */
abstract class LineBox {
    /** What all lines of a view share: the letters and how many fit next to each other. */
    static final class Pen {
        private static final char LAST = 0x530;
        final TextPaint ink = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        final float wide, base;
        final int high, tab;
        /** The columns of a row, and the same in pixels; 0 if lines are never cut. */
        final int columns, width;
        private final byte[] same = new byte[LAST];

        /** room: the width for the text in pixels, or 0 to cut nothing. */
        Pen(float size, int room, int tab) {
            ink.setTypeface(Typeface.MONOSPACE);
            ink.setTextSize(size);
            wide = ink.measureText("0");
            Paint.FontMetricsInt m = ink.getFontMetricsInt();
            high = Math.round((m.descent - m.ascent) * 1.12f);
            base = (high - (m.descent - m.ascent)) / 2 - m.ascent;
            columns = room == 0 ? 0 : Math.max(8, (int) (room / wide));
            width = room;
            this.tab = tab;
        }

        /** Whether all letters are as wide as the others, and stand one after the other. */
        boolean even(String s) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= ' ' && c < 0x7F || c == '\t') continue;
                if (c < 0xA1 || c >= LAST) return false;
                if (same[c] == 0) same[c] = (byte) (Math.abs(ink.measureText(String.valueOf(c)) - wide) < wide * 0.004f ? 1 : 2);
                if (same[c] == 2) return false;
            }
            return true;
        }
    }

    final Pen pen;

    LineBox(Pen pen) {
        this.pen = pen;
    }

    abstract int rows();

    abstract int start(int row);

    abstract int end(int row);

    /** The row of a place. Where a row is cut, it is the later one. */
    abstract int row(int at);

    /** How far a place is from the left edge of its row. */
    abstract float x(int at, int row);

    abstract int at(int row, float x);

    abstract float width(int row);

    /** Draws the text of a row, whose top left corner is at left and top. */
    abstract void draw(Canvas c, int row, float left, float top);

    /** Fills what is behind a part of a row. */
    abstract void mark(Canvas c, int row, int from, int to, float left, float top, Paint fill);

    /** The colors may be different now. */
    abstract void fade();

    /** Where the colors of a line come from. */
    interface Ink {
        void tokens(String piece, int start, boolean last, Tokens out);

        int ink(int kind);
    }

    static LineBox of(Pen pen, Rope text, int line, Ink ink) {
        int from = text.lineStart(line), to = text.lineEnd(line);
        if (to - from > Highlighter.LONG) return new Pieces(pen, text, from, to, ink);
        String s = text.text(from, to);
        return pen.even(s) ? new Even(pen, s, Grid.of(s, pen.columns, pen.tab), ink, 0, true) : new Laid(pen, s, true, ink, 0, true);
    }

    // Letters of one width.

    private static final class Even extends LineBox {
        private final String s;
        private final Grid grid;
        private final Ink ink;
        private final int start;
        private final boolean last;
        private Tokens tokens;

        Even(Pen pen, String s, Grid grid, Ink ink, int start, boolean last) {
            super(pen);
            this.s = s;
            this.grid = grid;
            this.ink = ink;
            this.start = start;
            this.last = last;
        }

        @Override
        int rows() {
            return grid.rows();
        }

        @Override
        int start(int row) {
            return grid.start(row);
        }

        @Override
        int end(int row) {
            return grid.end(row);
        }

        @Override
        int row(int at) {
            return grid.row(at);
        }

        @Override
        float x(int at, int row) {
            float x = grid.column(at, row) * pen.wide;
            // Spaces that stick out at the end of a row.
            return pen.width > 0 ? Math.min(x, pen.width) : x;
        }

        @Override
        int at(int row, float x) {
            return grid.at(row, x / pen.wide);
        }

        @Override
        float width(int row) {
            return grid.width(row) * pen.wide;
        }

        @Override
        void fade() {
            tokens = null;
        }

        @Override
        void draw(Canvas c, int row, float left, float top) {
            if (tokens == null) {
                tokens = new Tokens();
                ink.tokens(s, start, last, tokens);
            }
            int at = grid.start(row), end = grid.end(row), i = 0;
            while (i < tokens.count() && tokens.to(i) <= at) i++;
            while (at < end) {
                int kind = Tokens.TEXT, to = end;
                if (i < tokens.count()) {
                    if (tokens.from(i) > at) {
                        to = Math.min(end, tokens.from(i));
                    } else {
                        kind = tokens.kind(i);
                        to = Math.min(end, tokens.to(i++));
                    }
                }
                pen.ink.setColor(ink.ink(kind));
                while (at < to) {
                    int tab = s.indexOf('\t', at), stop = tab < 0 || tab > to ? to : tab;
                    if (stop > at) c.drawText(s, at, stop, left + grid.column(at, row) * pen.wide, top + pen.base, pen.ink);
                    at = stop == tab ? stop + 1 : stop;
                }
            }
        }

        @Override
        void mark(Canvas c, int row, int from, int to, float left, float top, Paint fill) {
            c.drawRect(left + x(from, row), top, left + x(to, row), top + pen.high, fill);
        }
    }

    // Everything else.

    private static final class Laid extends LineBox {
        private final SpannableString shown;
        private final StaticLayout layout;
        private final Ink ink;
        private final String s;
        private final int start;
        private final boolean last;
        private final Path path = new Path();
        private boolean colored;

        Laid(Pen pen, String s, boolean cut, Ink ink, int start, boolean last) {
            super(pen);
            this.s = s;
            this.ink = ink;
            this.start = start;
            this.last = last;
            shown = new SpannableString(visible(s));
            if (s.indexOf('\t') >= 0) {
                for (int i = 1; i <= 60; i++) shown.setSpan(new TabStopSpan.Standard(Math.round(i * pen.tab * pen.wide)), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            }
            TextPaint p = new TextPaint(pen.ink);
            p.setColor(ink.ink(Tokens.TEXT));
            int width = cut && pen.width > 0 ? pen.width : (int) Math.ceil(Layout.getDesiredWidth(shown, p)) + 2;
            Paint.FontMetricsInt m = p.getFontMetricsInt();
            layout = StaticLayout.Builder.obtain(shown, 0, s.length(), p, width).setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
                    .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).setLineSpacing(pen.high - (m.descent - m.ascent), 1).setUseLineSpacingFromFallbacks(false).build();
        }

        /**
         * Signs that nobody would see get a form that can be seen. Some of them turn the order of a line around, so that
         * code looks like other code than it is.
         */
        private static String visible(String s) {
            StringBuilder b = null;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i), to = c;
                if (c < ' ' && c != '\t') to = (char) (0x2400 + c);
                else if (c == 0x7F) to = 0x2421;
                else if (c >= 0x80 && c < 0xA0 || c == 0x200B || c == 0x200E || c == 0x200F || c >= 0x202A && c <= 0x202E || c >= 0x2060 && c <= 0x206F || c == 0xFEFF) to = 0xFFFD;
                else if (c == 0xAD) to = '-';
                else if (c == 0x2028 || c == 0x2029 || c == 0x85) to = 0x21B5;
                if (to == c) continue;
                if (b == null) b = new StringBuilder(s);
                b.setCharAt(i, to);
            }
            return b == null ? s : b.toString();
        }

        @Override
        int rows() {
            return layout.getLineCount();
        }

        @Override
        int start(int row) {
            return layout.getLineStart(row);
        }

        @Override
        int end(int row) {
            return layout.getLineEnd(row);
        }

        @Override
        int row(int at) {
            return layout.getLineForOffset(at);
        }

        @Override
        float x(int at, int row) {
            if (row < rows() - 1 && at >= layout.getLineEnd(row)) return layout.getParagraphDirection(row) > 0 ? layout.getLineRight(row) : layout.getLineLeft(row);
            return layout.getPrimaryHorizontal(at);
        }

        @Override
        int at(int row, float x) {
            return layout.getOffsetForHorizontal(row, x);
        }

        @Override
        float width(int row) {
            return layout.getLineRight(row);
        }

        @Override
        void fade() {
            colored = false;
        }

        private void color() {
            colored = true;
            for (Object o : shown.getSpans(0, shown.length(), ForegroundColorSpan.class)) shown.removeSpan(o);
            Tokens t = new Tokens();
            ink.tokens(s, start, last, t);
            for (int i = 0; i < t.count(); i++) {
                shown.setSpan(new ForegroundColorSpan(ink.ink(t.kind(i))), t.from(i), Math.min(t.to(i), s.length()), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        @Override
        void draw(Canvas c, int row, float left, float top) {
            if (!colored) color();
            c.save();
            c.translate(left, top - layout.getLineTop(row));
            // Android only draws the rows inside of the clip.
            c.clipRect(-pen.wide, layout.getLineTop(row) + 1, layout.getWidth() + pen.wide, layout.getLineTop(row) + pen.high - 1);
            layout.draw(c);
            c.restore();
        }

        @Override
        void mark(Canvas c, int row, int from, int to, float left, float top, Paint fill) {
            if (from >= to) return;
            layout.getSelectionPath(from, to, path);
            c.save();
            c.translate(left, top - layout.getLineTop(row));
            c.clipRect(0, layout.getLineTop(row), layout.getWidth(), layout.getLineTop(row) + pen.high);
            c.drawPath(path, fill);
            c.restore();
        }
    }

    // Very long lines.

    private static final class Pieces extends LineBox {
        private static final int ALWAYS = 1000;
        private final Rope text;
        private final int from, length, step;
        private final Ink ink;
        private final Map<Integer, LineBox> boxes = new LinkedHashMap<Integer, LineBox>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, LineBox> e) {
                return size() > 120;
            }
        };
        private final Map<Integer, Tokens> tokens = new LinkedHashMap<Integer, Tokens>(8, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, Tokens> e) {
                return size() > 4;
            }
        };

        Pieces(Pen pen, Rope text, int from, int to, Ink ink) {
            super(pen);
            this.text = text;
            this.from = from;
            length = to - from;
            this.ink = ink;
            int most = pen.columns == 0 ? ALWAYS : pen.columns;
            step = Math.max(2, wide(text, from, to) ? most / 2 : most);
        }

        /** Whether some letters take the room of two. */
        private static boolean wide(Rope text, int from, int to) {
            Rope.Walk walk = new Rope.Walk(text, from);
            for (Rope.Leaf leaf = walk.next(); leaf != null && walk.at < to; leaf = walk.next()) {
                String s = leaf.once();
                for (int i = Math.max(0, from - walk.at); i < s.length() && walk.at + i < to; i++) if (s.charAt(i) == '\t' || s.charAt(i) >= 0x1100) return true;
            }
            return false;
        }

        @Override
        int rows() {
            return (length + step - 1) / step;
        }

        @Override
        int start(int row) {
            return row == 0 ? 0 : TextDoc.snap(text, from + row * step) - from;
        }

        @Override
        int end(int row) {
            return row + 1 < rows() ? start(row + 1) : length;
        }

        @Override
        int row(int at) {
            int r = Math.min(at / step, rows() - 1);
            return r + 1 < rows() && at >= start(r + 1) ? r + 1 : r;
        }

        private LineBox box(int row) {
            LineBox b = boxes.get(row);
            if (b != null) return b;
            int a = start(row), z = end(row);
            String s = text.text(from + a, from + z);
            Ink part = new Ink() {
                @Override
                public void tokens(String piece, int start, boolean last, Tokens out) {
                    cut(a, z, out);
                }

                @Override
                public int ink(int kind) {
                    return ink.ink(kind);
                }
            };
            b = pen.even(s) ? new Even(pen, s, Grid.of(s, 0, 2), part, a, false) : new Laid(pen, s, false, part, a, false);
            boxes.put(row, b);
            return b;
        }

        /** The colors of a part of the line. They are found for larger pieces. */
        private void cut(int a, int z, Tokens out) {
            for (int p = a / Highlighter.LONG; p * Highlighter.LONG < z; p++) {
                int start = p * Highlighter.LONG, end = Math.min(length, start + Highlighter.LONG);
                Tokens t = tokens.get(p);
                if (t == null) {
                    t = new Tokens();
                    ink.tokens(text.text(from + start, from + end), start, end == length, t);
                    tokens.put(p, t);
                }
                for (int i = 0; i < t.count(); i++) {
                    int f = Math.max(a, start + t.from(i)), e = Math.min(z, start + t.to(i));
                    if (f < e) out.add(f - a, e - a, t.kind(i));
                }
            }
        }

        @Override
        float x(int at, int row) {
            return box(row).x(at - start(row), 0);
        }

        @Override
        int at(int row, float x) {
            int a = start(row), i = a + box(row).at(0, x);
            return i == end(row) && row + 1 < rows() && i > a ? TextDoc.snap(text, from + i - 1) - from : i;
        }

        @Override
        float width(int row) {
            return box(row).width(0);
        }

        @Override
        void draw(Canvas c, int row, float left, float top) {
            box(row).draw(c, 0, left, top);
        }

        @Override
        void mark(Canvas c, int row, int from, int to, float left, float top, Paint fill) {
            box(row).mark(c, 0, from - start(row), to - start(row), left, top, fill);
        }

        @Override
        void fade() {
            tokens.clear();
            for (LineBox b : boxes.values()) b.fade();
        }
    }
}
