package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.ReplacementSpan;

import dev.thorfiles.edit.CodeColors;
import dev.thorfiles.edit.Languages;
import dev.thorfiles.edit.Syntax;
import dev.thorfiles.edit.Tokens;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Sets the blocks of a document in type, for one width, one paper and letters of one size. */
final class Typeset {
    /** What it asks about pictures, always on the main thread. */
    interface Pictures {
        /** Null if it isn't there yet. The rows with it have to be set again when it comes. */
        Bitmap get(String name);

        /** Width and height in its own pixels; null as long as they aren't known. */
        int[] size(String name);

        boolean failed(String name);
    }

    enum Letters { PLAIN, SERIF, TYPED }

    /** A text in a row. */
    static final class Piece {
        final Doc.Block block;
        final Layout text;
        final float x, y;
        /** The row of the table that it is in. */
        final int line;

        private Piece(Doc.Block block, Layout text, float x, float y, int line) {
            this.block = block;
            this.text = text;
            this.x = x;
            this.y = y;
            this.line = line;
        }
    }

    /** A picture that stands for itself. */
    static final class Picture {
        final String name;
        final RectF at;

        private Picture(String name, RectF at) {
            this.name = name;
            this.at = at;
        }
    }

    private static final class Fill {
        final int color;
        final RectF at;
        final float radius;

        Fill(int color, RectF at, float radius) {
            this.color = color;
            this.at = at;
            this.radius = radius;
        }
    }

    /** Something short in front of a text. */
    private static final class Sign {
        final String text;
        final float x, y;
        final Paint paint;

        Sign(String text, float x, float y, Paint paint) {
            this.text = text;
            this.x = x;
            this.y = y;
            this.paint = paint;
        }
    }

    /** A block with the room above it. What is in it counts from its left edge and from the top of that room. */
    static final class Row {
        float height;
        /** How wide it is, if that is more than it should be. */
        float wide;
        /** Where the block itself begins and ends. */
        float above, low;
        /** The texts in the order of {@link Doc#texts}. */
        final List<Piece> pieces = new ArrayList<>();
        final List<Picture> pictures = new ArrayList<>();
        private final List<Fill> fills = new ArrayList<>();
        private final List<Sign> signs = new ArrayList<>();
        /** The names of all pictures, also those inside of a line. */
        final List<String> shows = new ArrayList<>();
    }

    /** What a cell holds, before it is known how far down it stands. */
    private static final class Held {
        final Doc.Cell cell;
        final Row row = new Row();
        int line;
        float x, width, height;

        Held(Doc.Cell cell) {
            this.cell = cell;
        }
    }

    private static final float[] HEADS = {1.7f, 1.42f, 1.24f, 1.12f, 1, 0.95f};
    private static final int MOST_MEASURED = 150, DEEPEST = 6;
    /** The height of a line, in sizes of its letters. */
    private static final float LINE = 1.17f;

    private final Doc doc;
    private final Pictures pictures;
    final Paper paper;
    private final CodeColors inks;
    private final Letters letters;
    /** The size of the letters, what one dp is, and the widest and highest that something may be, all in pixels. */
    private final float em, dp, full, highest, leading;
    final float width;
    private final Typeface family;
    private final Map<Integer, TextPaint> paints = new HashMap<>();
    private final Map<Doc.Table, float[]> columns = new IdentityHashMap<>();
    /** What is still open at the end of a piece of code that goes on. */
    private final Map<Doc.Block, Syntax.State> ends = new IdentityHashMap<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), soft = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    /** width: of the texts. full: of tables, if they need more. highest: of a picture. */
    Typeset(Doc doc, Pictures pictures, Paper paper, Letters letters, float em, float leading, float dp, float width, float full, float highest) {
        this.doc = doc;
        this.pictures = pictures;
        this.paper = paper;
        this.letters = letters;
        this.em = em;
        this.leading = leading;
        this.dp = dp;
        this.width = width;
        this.full = Math.max(width, full);
        this.highest = highest;
        inks = new CodeColors(paper.look, paper.night, paper::ink);
        family = letters == Letters.SERIF ? Typeface.SERIF : letters == Letters.TYPED ? Typeface.MONOSPACE : Typeface.SANS_SERIF;
    }

    // Rows.

    Row row(int i) {
        Row r = new Row();
        Doc.Block b = doc.blocks.get(i), before = i == 0 ? null : doc.blocks.get(i - 1), after = i + 1 < doc.blocks.size() ? doc.blocks.get(i + 1) : null;
        r.above = before == null ? em * 1.2f : gap(before, b);
        r.low = r.above + block(r, b, before, after, 0, r.above, width, r.above, 0, 0);
        r.height = r.low + (after == null ? em * 3 : 0);
        return r;
    }

    /** The room between two blocks. */
    private float gap(Doc.Block before, Doc.Block b) {
        // The last line of a text has nothing of the room that lies between its lines.
        float more = before.kind == Doc.Kind.TEXT ? LINE * (leading - 1) : 0;
        if (b.joint != null) return b.kind == Doc.Kind.TABLE || b.kind == Doc.Kind.CODE ? 0 : em * more;
        boolean items = b.marker != null && (before.marker != null || before.indent > b.indent);
        return em * (more + Math.max(below(before), items ? 0.15f : above(b)));
    }

    private static float above(Doc.Block b) {
        switch (b.kind) {
            case HEADING:
                return b.level == 1 ? 1.5f : b.level == 2 ? 1.35f : 1.1f;
            case CODE:
            case TABLE:
            case PICTURE:
                return 0.9f;
            case PAGE:
            case RULE:
                return 0.8f;
            case TEXT:
                return 0.5f;
            default:
                throw new IllegalArgumentException("kind " + b.kind);
        }
    }

    private static float below(Doc.Block b) {
        switch (b.kind) {
            case HEADING:
                return 0.45f;
            case CODE:
            case TABLE:
            case PICTURE:
                return 0.9f;
            case PAGE:
            case RULE:
                return 0.8f;
            case TEXT:
                return 0;
            default:
                throw new IllegalArgumentException("kind " + b.kind);
        }
    }

    /** Puts a block into a row and gives its height. up: how far bars beside it may reach up to the block before. */
    private float block(Row r, Doc.Block b, Doc.Block before, Doc.Block after, float x, float y, float w, float up, int deep, int line) {
        float step = em * (deep == 0 ? 1.7f : 1.1f), quote = em * 1.1f, in = Math.min(w * 0.5f, b.indent * step + b.quotes * quote), h;
        switch (b.kind) {
            case PAGE:
                float third = w / 3;
                r.fills.add(new Fill(paper.line, new RectF(x + third, y + em * 0.7f, x + w - third, y + em * 0.7f + Math.max(1, dp)), 0));
                h = em * 1.4f;
                break;
            case RULE:
                r.fills.add(new Fill(paper.line, new RectF(x + in, y + em * 0.3f, x + w, y + em * 0.3f + Math.max(1, dp)), 0));
                h = em * 0.6f;
                break;
            case PICTURE:
                h = picture(r, b, x + in, y, w - in);
                break;
            case TABLE:
                h = deep >= DEEPEST ? 0 : table(r, b, x + in, y, w - in, deep);
                break;
            case TEXT:
            case HEADING:
            case CODE:
                h = text(r, b, after, x + in, y, w - in, step, deep, line);
                break;
            default:
                throw new IllegalArgumentException("kind " + b.kind);
        }
        for (int q = 0; q < b.quotes && b.indent * step + q * quote < in; q++) {
            float left = x + b.indent * step + q * quote, top = before != null && before.quotes > q ? y - up : y;
            r.fills.add(new Fill(paper.bar, new RectF(left, top, left + 3 * dp, y + h), dp));
        }
        return h;
    }

    // Texts.

    private TextPaint paint(Doc.Block b, boolean small, boolean strong) {
        boolean head = b.kind == Doc.Kind.HEADING, code = b.kind == Doc.Kind.CODE;
        int key = (head ? b.level : 0) | (code ? 16 : 0) | (small ? 32 : 0) | (strong ? 64 : 0);
        TextPaint p = paints.get(key);
        if (p == null) {
            p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            p.setTextSize(em * (small ? 0.92f : 1) * (head ? HEADS[Math.max(1, Math.min(HEADS.length, b.level)) - 1] : code ? 0.86f : 1));
            p.setTypeface(face(head || strong, false, code));
            p.setColor(paper.text);
            paints.put(key, p);
        }
        return p;
    }

    private Typeface face(boolean bold, boolean italic, boolean code) {
        return Typeface.create(code ? Typeface.MONOSPACE : family, bold ? 700 : 400, italic);
    }

    private float text(Row r, Doc.Block b, Doc.Block after, float x, float y, float w, float step, int deep, int line) {
        boolean code = b.kind == Doc.Kind.CODE, head = b.kind == Doc.Kind.HEADING;
        TextPaint p = paint(b, deep > 0, line < 0);
        float mark = 0;
        if (b.marker != null) mark = Math.min(w * 0.6f, Math.max(step, p.measureText(b.marker) + em * 0.45f));
        float side = code ? em * 0.75f : 0, top = code && b.joint == null ? em * 0.55f : 0;
        float low = code && (after == null || after.joint == null || after.kind != Doc.Kind.CODE) ? em * 0.55f : 0;
        float room = Math.max(em, w - mark - 2 * side);
        StaticLayout l = lay(text(b, head || line < 0), p, room, b.align, code ? 1.2f : head ? 1.15f : leading, head);
        boolean back = l.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT;
        float left = x + side + (back ? 0 : mark), base = y + top + l.getLineBaseline(0), h = top + l.getHeight() + low;
        if (code) r.fills.add(new Fill(paper.code, box(x + mark, y, x + w, y + h, top == 0, low == 0), 6 * dp));
        backs(r, b, l, left, y + top);
        if (b.marker != null) {
            float m = p.measureText(b.marker);
            r.signs.add(new Sign(b.marker, back ? left + room + em * 0.45f : left - em * 0.45f - m, base, p));
        }
        r.pieces.add(new Piece(b, l, left, y + top, Math.abs(line)));
        return h;
    }

    /** A frame around code that goes on above or below has no corners there. */
    private RectF box(float left, float top, float right, float bottom, boolean above, boolean below) {
        return new RectF(left, above ? top - 6 * dp : top, right, below ? bottom + 6 * dp : bottom);
    }

    private StaticLayout lay(CharSequence s, TextPaint p, float w, Doc.Align align, float spread, boolean even) {
        Layout.Alignment a = align == Doc.Align.CENTER ? Layout.Alignment.ALIGN_CENTER : align == Doc.Align.END ? Layout.Alignment.ALIGN_OPPOSITE : Layout.Alignment.ALIGN_NORMAL;
        return StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, (int) w)).setAlignment(a).setLineSpacing(0, spread).setIncludePad(false)
                .setTextDirection(doc.rightToLeft ? TextDirectionHeuristics.FIRSTSTRONG_RTL : TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setBreakStrategy(even ? Layout.BREAK_STRATEGY_BALANCED : Layout.BREAK_STRATEGY_SIMPLE).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build();
    }

    private CharSequence text(Doc.Block b, boolean strong) {
        boolean code = b.kind == Doc.Kind.CODE;
        if (b.spans.length == 0 && !code) return b.text;
        SpannableString s = new SpannableString(b.text);
        if (code) color(s, b);
        for (int i = 0; i < b.spans.length; i += 5) {
            int look = b.spans[i + 2], color = b.spans[i + 3], link = b.spans[i + 4];
            Object o;
            if ((look & Doc.PICTURE) != 0 && link >= 0) o = inline(doc.links.get(link));
            else o = new Styled(look, color == 0 ? 0 : paper.ink(color), link >= 0, strong, code);
            s.setSpan(o, b.spans[i], b.spans[i + 1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return s;
    }

    /** Code and marked words inside of a text lie on a ground of their own. */
    private void backs(Row r, Doc.Block b, Layout l, float x, float y) {
        if (b.kind == Doc.Kind.CODE) return;
        for (int i = 0; i < b.spans.length; i += 5) {
            int look = b.spans[i + 2];
            if ((look & (Doc.CODE | Doc.MARKED)) == 0) continue;
            int from = b.spans[i], to = b.spans[i + 1];
            for (int line = l.getLineForOffset(from); line < l.getLineCount() && l.getLineStart(line) < to; line++) {
                int a = Math.max(from, l.getLineStart(line)), z = Math.min(to, l.getLineVisibleEnd(line));
                if (z <= a) continue;
                float left = l.getPrimaryHorizontal(a), right = z == l.getLineVisibleEnd(line) && z < to ? l.getLineMax(line) + l.getLineLeft(line) : l.getPrimaryHorizontal(z);
                float base = y + l.getLineBaseline(line), size = l.getPaint().getTextSize();
                r.fills.add(new Fill((look & Doc.MARKED) != 0 ? paper.found : paper.code, new RectF(x + Math.min(left, right) - 2 * dp, base - size * 0.98f, x + Math.max(left, right) + 2 * dp, base + size * 0.3f), 3 * dp));
            }
        }
    }

    private void color(Spannable s, Doc.Block b) {
        Syntax syntax = b.language == null ? null : Languages.byWord(b.language);
        if (syntax == null) return;
        Syntax.State state = b.joint == null ? null : before(b, syntax);
        Tokens out = new Tokens();
        int at = 0;
        while (at <= b.text.length()) {
            int end = b.text.indexOf('\n', at);
            if (end < 0) end = b.text.length();
            out.clear();
            state = syntax.line(b.text.substring(at, end), state, out);
            for (int i = 0; i < out.count(); i++) {
                int ink = inks.ink(out.kind(i));
                if (ink != paper.text) s.setSpan(new ForegroundColorSpan(ink), at + out.from(i), at + out.to(i), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            at = end + 1;
        }
        ends.put(b, state);
    }

    /** What the code before this piece of it left open. */
    private Syntax.State before(Doc.Block b, Syntax syntax) {
        int i = doc.blocks.indexOf(b);
        if (i < 1) return null;
        int first = i - 1;
        while (first > 0 && doc.blocks.get(first).joint != null && !ends.containsKey(doc.blocks.get(first))) first--;
        Syntax.State state = null;
        Tokens out = new Tokens();
        for (int k = first; k < i; k++) {
            Doc.Block c = doc.blocks.get(k);
            if (!ends.containsKey(c)) {
                for (String line : c.text.split("\n", -1)) {
                    out.clear();
                    state = syntax.line(line, state, out);
                }
                ends.put(c, state);
            }
            state = ends.get(c);
        }
        return state;
    }

    /** How a part of a text looks. */
    private final class Styled extends MetricAffectingSpan {
        private final int look, color;
        private final boolean link, strong, code;

        Styled(int look, int color, boolean link, boolean strong, boolean code) {
            this.look = look;
            this.color = color;
            this.link = link;
            this.strong = strong;
            this.code = code;
        }

        private boolean is(int what) {
            return (look & what) != 0;
        }

        @Override
        public void updateMeasureState(TextPaint p) {
            p.setTypeface(face(strong || is(Doc.BOLD), is(Doc.ITALIC), code || is(Doc.CODE)));
            if (is(Doc.UP)) p.baselineShift += (int) (p.ascent() * 0.38f);
            if (is(Doc.DOWN)) p.baselineShift -= (int) (p.ascent() * 0.16f);
            float by = is(Doc.UP | Doc.DOWN) ? 0.72f : 1;
            if (is(Doc.SMALL)) by *= 0.86f;
            if (is(Doc.BIG)) by *= 1.2f;
            if (is(Doc.CODE) && !code && letters != Letters.TYPED) by *= 0.9f;
            if (by != 1) p.setTextSize(p.getTextSize() * by);
        }

        @Override
        public void updateDrawState(TextPaint p) {
            updateMeasureState(p);
            if (color != 0) p.setColor(color);
            if (link) {
                if (color == 0) p.setColor(paper.link);
                p.setUnderlineText(true);
            }
            if (is(Doc.UNDERLINE)) p.setUnderlineText(true);
            if (is(Doc.STRIKE)) p.setStrikeThruText(true);
        }
    }

    // Pictures.

    /** So large that it fits; null as long as nothing is known about its size. */
    private float[] size(String name, int w, int h, float mostWide, float mostHigh) {
        int[] own = pictures.size(name);
        float wide = w * dp, high = h * dp;
        if (w <= 0 || h <= 0) {
            if (own == null) return null;
            if (w > 0) high = wide * own[1] / own[0];
            else if (h > 0) wide = high * own[0] / own[1];
            else {
                wide = own[0] * dp;
                high = own[1] * dp;
            }
        }
        float s = Math.min(1, Math.min(mostWide / Math.max(1, wide), mostHigh / Math.max(1, high)));
        return new float[] {Math.max(1, wide * s), Math.max(1, high * s)};
    }

    private float picture(Row r, Doc.Block b, float x, float y, float w) {
        r.shows.add(b.picture);
        if (pictures.failed(b.picture)) {
            Doc.Block note = new Doc.Block(Doc.Kind.TEXT);
            note.text = b.text.isEmpty() ? "A picture that can't be shown." : "Picture: " + b.text;
            TextPaint p = new TextPaint(paint(note, true, false));
            p.setColor(paper.dim);
            float side = em * 0.75f;
            StaticLayout l = lay(note.text, p, w - 2 * side, Doc.Align.START, leading, false);
            float h = l.getHeight() + em;
            r.fills.add(new Fill(paper.code, new RectF(x, y, x + w, y + h), 6 * dp));
            for (int i = 0; i < l.getLineCount(); i++) r.signs.add(new Sign(note.text.substring(l.getLineStart(i), l.getLineVisibleEnd(i)), x + side, y + em * 0.5f + l.getLineBaseline(i), p));
            return h;
        }
        float[] s = size(b.picture, b.width, b.height, w, highest);
        if (s == null) s = new float[] {Math.min(w, em * 14), em * 7};
        // A large one that stands for itself looks lost at the side.
        boolean middle = b.align == Doc.Align.CENTER || b.align == Doc.Align.START && b.indent == 0 && b.quotes == 0 && s[0] > width * 0.4f;
        float left = middle ? x + (w - s[0]) / 2 : b.align == Doc.Align.END ? x + w - s[0] : x;
        r.pictures.add(new Picture(b.picture, new RectF(left, y, left + s[0], y + s[1])));
        return s[1];
    }

    private Inline inline(String name) {
        int[] own = doc.sizes.get(name);
        float[] s = size(name, own == null ? 0 : own[0], own == null ? 0 : own[1], width, em * 12);
        return new Inline(name, s == null ? em : s[0], s == null ? em : s[1]);
    }

    /** A picture in the middle of a line. */
    private final class Inline extends ReplacementSpan {
        private final String name;
        private final float wide, high;

        Inline(String name, float wide, float high) {
            this.name = name;
            this.wide = wide;
            this.high = high;
        }

        private float below(Paint p) {
            return Math.min(high * 0.3f, p.descent());
        }

        @Override
        public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt m) {
            if (m != null) {
                int low = (int) Math.ceil(below(p)), up = -(int) Math.ceil(high - low);
                m.ascent = m.top = Math.min(up, (int) p.ascent());
                m.descent = m.bottom = Math.max(low, (int) Math.ceil(p.descent()));
            }
            return (int) Math.ceil(wide + 2 * dp);
        }

        @Override
        public void draw(Canvas c, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            float low = y + below(p);
            put(c, name, new RectF(x + dp, low - high, x + dp + wide, low));
        }
    }

    private void put(Canvas c, String name, RectF at) {
        Bitmap b = pictures.get(name);
        if (b != null) {
            c.drawBitmap(b, null, at, soft);
            return;
        }
        fill.setColor(paper.code);
        c.drawRoundRect(at, 4 * dp, 4 * dp, fill);
    }

    // Tables.

    private float table(Row r, Doc.Block b, float x, float y, float w, int deep) {
        Doc.Table t = b.table;
        float[] columns = columns(t.whole, deep == 0 ? Math.max(w, full) : w, deep);
        float side = em * 0.55f, rim = em * 0.38f, all = 0;
        float[] left = new float[columns.length + 1];
        for (int i = 0; i < columns.length; i++) left[i + 1] = all += columns[i];
        if (deep == 0 && all > w + 1) r.wide = all;
        int n = t.rows.size();
        float[] highs = new float[n];
        List<Held> cells = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            highs[i] = em;
            for (Doc.Cell c : t.rows.get(i)) {
                if (c.column >= columns.length) continue;
                Held h = new Held(c);
                h.line = i;
                int end = Math.min(columns.length, c.column + c.wide);
                h.width = left[end] - left[c.column];
                h.x = doc.rightToLeft ? all - left[end] : left[c.column];
                // A minus stands for a cell at the top, whose letters are strong.
                int line = i < t.heads || c.head ? -i - 1 : i + 1;
                h.height = blocks(h.row, c.blocks, h.width - 2 * side, deep + 1, line) + 2 * rim;
                if (c.high == 1) highs[i] = Math.max(highs[i], h.height);
                cells.add(h);
            }
        }
        for (Held h : cells) {
            int end = Math.min(n, h.line + h.cell.high);
            float have = 0;
            for (int i = h.line; i < end; i++) have += highs[i];
            if (h.height > have) highs[end - 1] += h.height - have;
        }
        float[] tops = new float[n + 1];
        for (int i = 0; i < n; i++) tops[i + 1] = tops[i] + highs[i];
        float thin = Math.max(1, dp);
        for (Held h : cells) {
            float l = x + h.x, top = y + tops[h.line], low = y + tops[Math.min(n, h.line + h.cell.high)];
            if (h.cell.head || h.line < t.heads) r.fills.add(new Fill(paper.head, new RectF(l, top, l + h.width, low), 0));
            r.fills.add(new Fill(paper.line, new RectF(l, low - thin, l + h.width, low), 0));
            r.fills.add(new Fill(paper.line, new RectF(l + h.width - thin, top, l + h.width, low), 0));
            if (h.x == 0) r.fills.add(new Fill(paper.line, new RectF(l, top, l + thin, low), 0));
            if (h.line == 0 && b.joint == null) r.fills.add(new Fill(paper.line, new RectF(l, top, l + h.width, top + thin), 0));
            take(r, h.row, l + side, top + rim);
        }
        return tops[n];
    }

    /** The blocks of a cell below each other; gives their height. */
    private float blocks(Row r, List<Doc.Block> all, float w, int deep, int line) {
        float y = 0;
        for (int i = 0; i < all.size(); i++) {
            Doc.Block b = all.get(i), before = i == 0 ? null : all.get(i - 1);
            float gap = before == null ? 0 : gap(before, b) * 0.7f;
            y += gap;
            y += block(r, b, before, i + 1 < all.size() ? all.get(i + 1) : null, 0, y, Math.max(em, w), gap, deep, line);
        }
        return y;
    }

    /** Puts everything from one row into another, so far to the right and down. */
    private static void take(Row to, Row from, float dx, float dy) {
        for (Fill f : from.fills) {
            f.at.offset(dx, dy);
            to.fills.add(f);
        }
        for (Piece p : from.pieces) to.pieces.add(new Piece(p.block, p.text, p.x + dx, p.y + dy, p.line));
        for (Picture p : from.pictures) {
            p.at.offset(dx, dy);
            to.pictures.add(p);
        }
        for (Sign s : from.signs) to.signs.add(new Sign(s.text, s.x + dx, s.y + dy, s.paint));
        to.shows.addAll(from.shows);
    }

    /** How wide the columns of a table are. They are only narrower than their text if it doesn't fit otherwise. */
    private float[] columns(Doc.Table t, float room, int deep) {
        float[] known = columns.get(t);
        if (known != null) return known;
        int n = Math.min(t.columns, 200);
        float[] least = new float[n], most = new float[n];
        float side = em * 1.1f;
        Arrays.fill(least, em * 1.5f);
        Arrays.fill(most, em * 1.5f);
        int rows = t.rows.size(), step = Math.max(1, rows / MOST_MEASURED);
        for (int i = 0; i < rows; i += i < 20 ? 1 : step) {
            for (Doc.Cell c : t.rows.get(i)) {
                if (c.wide > 1 || c.column >= n) continue;
                float[] w = wide(c.blocks, i < t.heads || c.head, deep);
                least[c.column] = Math.max(least[c.column], Math.min(w[0], em * 12) + side);
                most[c.column] = Math.max(most[c.column], w[1] + side);
            }
        }
        // What one cell over several columns needs more than they have is spread over them.
        for (int i = 0; i < rows; i += i < 20 ? 1 : step) {
            for (Doc.Cell c : t.rows.get(i)) {
                if (c.wide == 1 || c.column >= n) continue;
                float[] w = wide(c.blocks, i < t.heads || c.head, deep);
                spread(least, c, Math.min(w[0], em * 12) + side);
                spread(most, c, Math.min(w[1], room * 0.6f) + side);
            }
        }
        float[] out = fit(least, most, room, em * 7);
        columns.put(t, out);
        return out;
    }

    private static void spread(float[] widths, Doc.Cell c, float need) {
        int end = Math.min(widths.length, c.column + c.wide);
        float have = 0;
        for (int i = c.column; i < end; i++) have += widths[i];
        for (int i = c.column; i < end && have < need; i++) widths[i] += (need - have) / (end - c.column);
    }

    /** Shares the room between columns that need at least and at most so much. Where that isn't possible, they get more than there is. */
    static float[] fit(float[] least, float[] most, float room, float usual) {
        int n = least.length;
        float a = 0, b = 0;
        for (int i = 0; i < n; i++) {
            most[i] = Math.max(most[i], least[i]);
            a += least[i];
            b += most[i];
        }
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            if (b <= room) out[i] = most[i];
            else if (a <= room) out[i] = least[i] + (room - a) * (most[i] - least[i]) / (b - a);
            else out[i] = Math.max(least[i], Math.min(most[i], usual));
        }
        return out;
    }

    /** The width of the longest word and of the longest line in some blocks. */
    private float[] wide(List<Doc.Block> blocks, boolean strong, int deep) {
        float[] w = new float[2];
        for (Doc.Block b : blocks) {
            float in = (b.indent + (b.marker == null ? 0 : 1)) * em * 1.1f + b.quotes * em * 1.1f, word = 0, line = 0;
            if (Doc.isText(b)) {
                TextPaint p = paint(b, true, strong);
                if (b.kind == Doc.Kind.CODE) in += em * 1.5f;
                String s = b.text.length() > 600 ? b.text.substring(0, 600) : b.text;
                for (String l : s.split("\n")) {
                    line = Math.max(line, p.measureText(l));
                    String longest = "";
                    for (String k : l.split("[\\s/\\\\-]+")) if (k.length() > longest.length()) longest = k;
                    word = Math.max(word, p.measureText(longest));
                }
                // Bold letters and the rounding of a layout need a little more.
                line = line * (b.spans.length > 0 ? 1.08f : 1) + 2;
                word = word * (b.spans.length > 0 ? 1.08f : 1) + 2;
            } else if (b.kind == Doc.Kind.PICTURE) {
                float[] s = size(b.picture, b.width, b.height, width, highest);
                line = s == null ? em * 8 : s[0];
                word = Math.min(line, em * 5);
            } else if (b.kind == Doc.Kind.TABLE && deep < DEEPEST) {
                int n = Math.min(b.table.columns, 200);
                word = n * em * 3;
                line = n * em * 8;
            }
            w[0] = Math.max(w[0], in + word);
            w[1] = Math.max(w[1], in + line);
        }
        return w;
    }

    // Drawing.

    /** Draws what lies behind the texts. */
    void under(Canvas c, Row r) {
        for (Fill f : r.fills) {
            fill.setColor(f.color);
            if (f.radius > 0) c.drawRoundRect(f.at, f.radius, f.radius, fill);
            else c.drawRect(f.at, fill);
        }
    }

    void over(Canvas c, Row r) {
        for (Picture p : r.pictures) put(c, p.name, p.at);
        for (Sign s : r.signs) c.drawText(s.text, s.x, s.y, s.paint);
        for (Piece p : r.pieces) {
            c.save();
            c.translate(p.x, p.y);
            p.text.draw(c);
            c.restore();
        }
    }
}
