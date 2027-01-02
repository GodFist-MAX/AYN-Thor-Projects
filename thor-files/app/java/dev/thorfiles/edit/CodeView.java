package dev.thorfiles.edit;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Magnifier;
import android.widget.OverScroller;

import dev.thorfiles.ui.Field;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Type;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shows a text of any length, moves a caret in it, selects and types. Only the lines that show are laid out, so the
 * length of the text doesn't matter.
 */
final class CodeView extends View implements PadView, TextDoc.Watcher, LineBoxes {
    /** What the screen around it does. */
    interface Host {
        /** The user wants to type here. byPad: with the controller in the hands. */
        void type(boolean byPad);

        /** Something was picked that one can do something with, by a long touch or a touch on the selection. */
        void picked();

        /** The caret, the selection or what shows is different. */
        void moved();

        /** Two fingers changed the size of the text. */
        void size(float sp);

        /** A key that isn't about the text itself, such as Ctrl and S. True if it means something. */
        boolean command(int key, boolean shift);

        /** It is higher or lower than before, for example because Android's keyboard came up. */
        void resized();

        /** The user comes back to it from somewhere else, perhaps from an app that changed the file. */
        void back();
    }

    static final float LEAST = 7, MOST = 48, NORMAL = 13.5f;
    private static final int BLINK = 530, KEPT = 500;
    private static final float BELOW = 0.6f;
    private static final int NONE = -1, CARET = 0, FROM = 1, TO = 2, THUMB = 3, WORDS = 4;

    private final Kit k;
    private final Host host;
    private final CodeColors inks;
    private final OverScroller flying;
    private final GestureDetector finger;
    private final ScaleGestureDetector fingers;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint digits;
    private final Runnable blink = this::blink, pull = this::pull, fade = this::invalidate;
    private final Map<Integer, LineBox> boxes = new LinkedHashMap<Integer, LineBox>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, LineBox> e) {
            return size() > KEPT;
        }
    };

    private TextDoc doc;
    private Typing typing;
    /** Whoever made it tells it about changes, before this view hears of them. */
    private Highlighter colors;
    private boolean editable, wrap = true, numbers = true, secret;
    private float sp = NORMAL;
    private LineBox.Pen pen;
    private float gutter;
    /** The row at the top of the view, and how much of it is out of sight. */
    private int line, row;
    private float shift, side;
    /** The furthest that one can scroll; line is -1 if that isn't known. */
    private int lastLine = -1, lastRow;
    private float goal = -1;
    private int steps;
    private Search.Hits hits;
    private Rope hitsOf;
    private boolean caretOn = true, typingNow, down, handles, ringed = true;
    private int grabbed = NONE;
    private float grabX, grabY, touchX, touchY;
    /** The word under a long press, where the finger was then, and whether it has left that place. */
    private int[] picked;
    private float fromX, fromY;
    private boolean left;
    private float lastFly;
    private long scrolledAt;
    private int[] pair;
    private boolean pairKnown;
    private Magnifier glass;
    private int accent;

    // What a keyboard app has not finished yet, such as a word that it may still correct. -1 for nothing.
    int openFrom = -1, openTo = -1;
    int batch;
    boolean byKeyboard;

    CodeView(Kit k, Host host) {
        super(k.context);
        this.k = k;
        this.host = host;
        inks = new CodeColors(k.look);
        digits = new Paint(Type.NOTE.paint(k.context, k.look.dim));
        edge.setStyle(Paint.Style.STROKE);
        flying = new OverScroller(k.context);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        setSoundEffectsEnabled(false);
        setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        setContentDescription("The text");
        setBackgroundColor(k.look.ground);
        fingers = new ScaleGestureDetector(k.context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                size(sp * d.getScaleFactor());
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                host.size(sp);
            }
        });
        fingers.setQuickScaleEnabled(false);
        finger = new GestureDetector(k.context, new Finger());
    }

    // What it shows.

    void set(TextDoc d, Typing t, Highlighter h, boolean editable) {
        if (doc != null) doc.unwatch(this);
        doc = d;
        typing = t;
        colors = h;
        this.editable = editable;
        hits = null;
        line = row = 0;
        shift = side = 0;
        openFrom = openTo = -1;
        d.watch(this);
        anew();
    }

    /** Other colors for the same text. */
    void colors(Typing t, Highlighter h) {
        typing = t;
        colors = h;
        anew();
    }

    void editable(boolean on) {
        editable = on;
    }

    /** What is typed is nothing for the memory of a keyboard app. */
    void secret(boolean on) {
        secret = on;
    }

    void look(boolean wrap, boolean numbers, float sp) {
        this.wrap = wrap;
        this.numbers = numbers;
        this.sp = Math.max(LEAST, Math.min(MOST, sp));
        if (wrap) side = 0;
        anew();
    }

    private void size(float to) {
        to = Math.max(LEAST, Math.min(MOST, to));
        if (to == sp) return;
        sp = to;
        anew();
    }

    /** What the search found. It is only drawn on the text that it was found in. */
    void hits(Search.Hits h, Rope of) {
        hits = h;
        hitsOf = of;
        invalidate();
    }

    /** The colors of some lines are others now. */
    void faded() {
        for (LineBox b : boxes.values()) b.fade();
        pairKnown = false;
        invalidate();
    }

    private void anew() {
        int at = doc == null ? 0 : topPlace();
        pen = null;
        boxes.clear();
        lastLine = -1;
        if (doc == null || getWidth() == 0) return;
        makePen();
        line = Math.min(doc.text().lines() - 1, doc.text().lineAt(at));
        row = box(line).row(Math.min(at, doc.text().lineEnd(line)) - doc.text().lineStart(line));
        keepIn();
        invalidate();
    }

    private void makePen() {
        float size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());
        digits.setTextSize(size * 0.82f);
        digits.setTypeface(Type.MONO.face());
        int n = Math.max(2, Integer.toString(doc.text().lines()).length());
        gutter = numbers ? (float) Math.ceil(digits.measureText("0") * n) + k.dp(20) : k.dp(10);
        pen = new LineBox.Pen(size, wrap ? Math.max(1, (int) (getWidth() - gutter - k.dp(12))) : 0, typing.indent().size);
        shift = Math.min(shift, pen.high - 1);
    }

    /** The place at the start of the row at the top. */
    int topPlace() {
        if (pen == null || doc == null) return wanted;
        Rope t = doc.text();
        int l = Math.min(line, t.lines() - 1);
        LineBox b = box(l);
        return t.lineStart(l) + b.start(Math.min(row, b.rows() - 1));
    }

    private int wanted;
    /** Whether that place is to show in the upper part, and not as the first line. */
    private boolean shown;

    /** Puts a place at the top. */
    void top(int at) {
        wanted = at;
        shown = false;
        if (pen == null) {
            line = doc.text().lineAt(Math.min(at, doc.text().length()));
            return;
        }
        line = doc.text().lineAt(Math.min(at, doc.text().length()));
        row = box(line).row(Math.min(at, doc.text().lineEnd(line)) - doc.text().lineStart(line));
        shift = 0;
        keepIn();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (doc == null) return;
        boolean first = pen == null;
        int full = oh == 0 || pen == null ? 0 : rows();
        boolean seen = !first && seen(full);
        anew();
        if (first && shown) reveal(wanted, true);
        else if (first && wanted > 0) top(wanted);
        // The keyboard came up, and what is typed stays in sight.
        if (seen && h < oh) reveal(doc.caret(), false);
        if (oh > 0 && h != oh) host.resized();
    }

    private boolean seen(int rows) {
        Rope t = doc.text();
        int l = t.lineAt(doc.caret());
        int away = away(l, box(l).row(doc.caret() - t.lineStart(l)), rows + 1);
        return away >= 0 && away < rows;
    }

    // Lines and rows.

    @Override
    public LineBox box(int l) {
        LineBox b = boxes.get(l);
        if (b == null) {
            b = LineBox.of(pen, doc.text(), l, new LineBox.Ink() {
                @Override
                public void tokens(String piece, int start, boolean last, Tokens out) {
                    colors.tokens(l, piece, start, last, out);
                }

                @Override
                public int ink(int kind) {
                    return inks.ink(kind);
                }
            });
            boxes.put(l, b);
        }
        return b;
    }

    /** So many rows fit as a whole. */
    private int rows() {
        return Math.max(1, (int) (getHeight() / pen.high));
    }

    /** The row that stands so many rows further down, or up if by is less than 0; the line in the upper half. steps says how many it were. */
    private long step(int l, int r, int by) {
        steps = 0;
        int lines = doc.text().lines();
        while (by > 0) {
            int left = box(l).rows() - 1 - r;
            if (left >= by) {
                steps += by;
                return pack(l, r + by);
            }
            if (l + 1 >= lines) {
                steps += left;
                return pack(l, r + left);
            }
            steps += left + 1;
            by -= left + 1;
            l++;
            r = 0;
        }
        while (by < 0) {
            if (r >= -by) {
                steps -= by;
                return pack(l, r + by);
            }
            if (l == 0) {
                steps += r;
                return pack(0, 0);
            }
            steps += r + 1;
            by += r + 1;
            l--;
            r = box(l).rows() - 1;
        }
        return pack(l, r);
    }

    private static long pack(int l, int r) {
        return (long) l << 32 | r;
    }

    /** How many rows a row is below the one at the top, or above it if it is less than 0. Never says more than limit. */
    private int away(int l, int r, int limit) {
        if (l == line) return Math.max(-limit, Math.min(limit, r - row));
        if (Math.abs((long) l - line) > limit) return l > line ? limit : -limit;
        boolean below = l > line;
        int a = below ? line : l, b = below ? l : line, sum = below ? r - row : row - r;
        for (int i = a; i < b && sum < limit + LineBoxes.MANY; i++) sum += box(i).rows();
        return below ? Math.min(limit, sum) : -Math.min(limit, sum);
    }

    /** Never further than a good part of the view behind the end. */
    private void keepIn() {
        if (lastLine < 0) {
            int lines = doc.text().lines(), fits = rows();
            int l = lines - 1, r = box(l).rows() - 1;
            long p = step(l, r, -fits);
            if (steps < fits) {
                lastLine = lastRow = 0;
            } else {
                p = step(l, r, -Math.max(0, Math.round(fits * BELOW) - 1));
                lastLine = (int) (p >> 32);
                lastRow = (int) p;
            }
        }
        if (line > lastLine || line == lastLine && row >= lastRow) {
            line = lastLine;
            row = lastRow;
            shift = 0;
            flying.forceFinished(true);
        }
        row = Math.min(row, box(line).rows() - 1);
    }

    private boolean atEnd() {
        return line == lastLine && row == lastRow;
    }

    /** Scrolls. False if it was at the end already. */
    private boolean roll(float dy) {
        if (pen == null || dy == 0) return false;
        int l = line, r = row;
        float s = shift;
        shift += dy;
        int by = (int) Math.floor(shift / pen.high);
        if (by != 0) {
            long p = step(line, row, by);
            shift = steps < Math.abs(by) ? 0 : shift - by * pen.high;
            line = (int) (p >> 32);
            row = (int) p;
        }
        keepIn();
        if (l == line && r == row && s == shift) return false;
        scrolledAt = SystemClock.uptimeMillis();
        host.moved();
        invalidate();
        return true;
    }

    private boolean slide(float dx) {
        if (wrap || pen == null) return false;
        float most = 0;
        int l = line, r = row;
        for (float y = -shift; y < getHeight(); y += pen.high) {
            most = Math.max(most, box(l).width(r));
            long p = step(l, r, 1);
            if (steps == 0) break;
            l = (int) (p >> 32);
            r = (int) p;
        }
        float to = Math.max(0, Math.min(Math.max(side, most - (getWidth() - gutter) + k.dp(40)), side + dx));
        if (to == side) return false;
        side = to;
        scrolledAt = SystemClock.uptimeMillis();
        invalidate();
        return true;
    }

    /** Scrolls so that a place shows, no more than it takes, or so that it stands in the upper part of the view. */
    void reveal(int at, boolean middle) {
        if (pen == null) {
            wanted = at;
            shown = true;
            return;
        }
        Rope t = doc.text();
        int l = t.lineAt(at), fits = rows(), rim = Math.min(2, (fits - 1) / 2);
        LineBox b = box(l);
        int r = b.row(at - t.lineStart(l)), away = away(l, r, 2 * fits);
        int by;
        if (Math.abs(away) >= 2 * fits || middle && (away < rim || away > fits - 1 - rim)) by = -fits / 3;
        else if (away < rim || away == rim && shift > 0) by = -rim;
        else if (away > fits - 1 - rim) by = -(fits - 1 - rim);
        else by = 1;
        if (by <= 0) {
            long p = step(l, r, by);
            line = (int) (p >> 32);
            row = (int) p;
            shift = 0;
            keepIn();
        }
        if (!wrap) {
            float x = b.x(at - t.lineStart(l), r), room = getWidth() - gutter, in = Math.min(room / 4, pen.wide * 6);
            if (x < side + in) side = Math.max(0, x - room / 4);
            if (x > side + room - in) side = x - room * 3 / 4;
        }
        invalidate();
    }

    /** The place under a point of the view. */
    private int place(float px, float py) {
        int by = (int) Math.floor((py + shift) / pen.high);
        long p = step(line, row, by);
        int l = (int) (p >> 32), r = (int) p;
        LineBox b = box(l);
        int start = doc.text().lineStart(l);
        if (steps < Math.abs(by)) return by > 0 ? doc.text().length() : 0;
        return TextDoc.snap(doc.text(), start + b.at(r, px - gutter + side));
    }

    /** Where the row of a place starts on the view, far outside if it doesn't show. */
    private float y(int l, int r) {
        int limit = rows() + 3;
        int a = away(l, r, limit);
        return a * pen.high - shift;
    }

    // Changes of the text.

    @Override
    public void changed(TextDoc.Change c) {
        Rope t = doc.text();
        int more = c.linesAdded - c.linesRemoved;
        if (more != 0) boxes.keySet().removeIf(l -> l >= c.firstLine);
        else for (int i = 0; i <= c.linesAdded && i < KEPT; i++) boxes.remove(c.firstLine + i);
        if (c.linesAdded >= KEPT) boxes.clear();
        lastLine = -1;
        goal = -1;
        pairKnown = false;
        if (pen == null) return;
        int n = Math.max(2, Integer.toString(t.lines()).length());
        if (numbers && Math.ceil(digits.measureText("0") * n) + k.dp(20) != gutter) anew();
        // What shows stays, if the change was above it.
        if (line > c.firstLine + c.linesRemoved) line += more;
        line = Math.max(0, Math.min(line, t.lines() - 1));
        row = Math.min(row, box(line).rows() - 1);
        keepIn();
        reveal(doc.caret(), false);
        moved();
    }

    @Override
    public void moved() {
        if (!stays) goal = -1;
        pairKnown = false;
        wake();
        if (!byKeyboard && openFrom >= 0) {
            openFrom = openTo = -1;
            keyboards().restartInput(this);
        }
        tellKeyboard();
        host.moved();
        invalidate();
    }

    /** The goal for moving up and down stays. */
    private boolean stays;

    // Drawing.

    @Override
    protected void onDraw(Canvas c) {
        if (doc == null || pen == null) return;
        Rope t = doc.text();
        int w = getWidth(), h = getHeight(), from = doc.from(), to = doc.to(), caret = doc.caret(), caretLine = t.lineAt(caret);
        int caretRow = box(caretLine).row(caret - t.lineStart(caretLine));
        float left = gutter - side, text = gutter - k.dp(3);
        boolean many = doc.selected(), found = hits != null && hitsOf == t && hits.count() > 0;
        int[] both = editable || isFocused() ? pair() : null;
        int l = line, r = row, last = -1;
        int hit = found ? Math.max(0, hits.after(t.lineStart(l) + box(l).start(r)) - 1) : 0;
        c.save();
        c.clipRect(text, 0, w, h);
        float y = -shift;
        while (y < h) {
            LineBox b = box(l);
            int start = t.lineStart(l), a = b.start(r), z = b.end(r);
            if (l == caretLine && !many) {
                fill.setColor(k.look.card);
                c.drawRect(text, y, w, y + pen.high, fill);
            }
            if (found) {
                while (hit < hits.count() && hits.to(hit) < start + a) hit++;
                for (int i = hit; i < hits.count() && hits.from(i) < start + z; i++) {
                    int f = Math.max(a, hits.from(i) - start), e = Math.min(z, hits.to(i) - start);
                    if (f < e) hit(c, b, r, f, e, left, y);
                }
            }
            if (many && from <= start + z && to > start + a) {
                fill.setColor(k.mark());
                int f = Math.max(a, from - start), e = Math.min(z, to - start);
                if (f < e) b.mark(c, r, f, e, left, y, fill);
                // The break at the end of the line is selected too.
                if (r == b.rows() - 1 && to > start + z) {
                    float x = left + b.x(z, r);
                    c.drawRect(x, y, x + pen.wide * 0.6f, y + pen.high, fill);
                }
            }
            if (both != null) for (int p : both) if (p >= start + a && p < start + z) bracket(c, b, r, p - start, left, y);
            b.draw(c, r, left, y);
            if (openFrom >= 0 && openFrom < start + z && openTo > start + a) {
                float x1 = left + b.x(Math.max(a, openFrom - start), r), x2 = left + b.x(Math.min(z, openTo - start), r);
                fill.setColor(k.look.text);
                c.drawRect(Math.min(x1, x2), y + pen.high - k.dp(2), Math.max(x1, x2), y + pen.high - k.dp(1), fill);
            }
            if (l == caretLine && r == caretRow && (caretOn || !typingNow)) {
                float x = left + b.x(caret - start, r);
                fill.setColor(k.accent);
                c.drawRect(x - k.dp(1), y + 1, x + k.dp(1), y + pen.high - 1, fill);
            }
            long p = step(l, r, 1);
            if (steps == 0) break;
            l = (int) (p >> 32);
            r = (int) p;
            y += pen.high;
        }
        c.restore();
        if (numbers) numbers(c, caretLine);
        if (handles && editable) handles(c);
        thumb(c);
    }

    private void numbers(Canvas c, int caretLine) {
        int l = line, r = row, lines = doc.text().lines();
        float right = gutter - k.dp(10);
        for (float y = -shift; y < getHeight() && l < lines; l++) {
            if (r == 0) {
                String s = Integer.toString(l + 1);
                digits.setColor(l == caretLine ? k.look.text : k.look.dim);
                c.drawText(s, right - digits.measureText(s), y + pen.base, digits);
            }
            y += (box(l).rows() - r) * pen.high;
            r = 0;
        }
        fill.setColor(k.look.line);
        c.drawRect(gutter - k.dp(5), 0, gutter - k.dp(4), getHeight(), fill);
    }

    private void hit(Canvas c, LineBox b, int r, int from, int to, float left, float y) {
        fill.setColor(k.accent == k.look.a ? k.look.markB : k.look.markA);
        b.mark(c, r, from, to, left, y, fill);
        float x1 = left + b.x(from, r), x2 = left + b.x(to, r);
        fill.setColor(k.accent == k.look.a ? k.look.b : k.look.a);
        c.drawRect(Math.min(x1, x2), y + pen.high - k.dp(2), Math.max(x1, x2), y + pen.high - 1, fill);
    }

    private int[] pair() {
        if (!pairKnown) {
            pairKnown = true;
            pair = doc.selected() ? null : Typing.pair(doc.text(), colors, doc.caret());
        }
        return pair;
    }

    private void bracket(Canvas c, LineBox b, int r, int at, float left, float y) {
        edge.setColor(k.look.edge);
        edge.setStrokeWidth(k.dp(1));
        float x = left + b.x(at, r);
        c.drawRect(x - 1, y + k.dp(1), x + pen.wide + 1, y + pen.high - k.dp(1), edge);
    }

    // The handles to move the caret and the ends of the selection with a finger.

    private float handleX(int at) {
        Rope t = doc.text();
        int l = t.lineAt(at);
        LineBox b = box(l);
        return gutter - side + b.x(at - t.lineStart(l), b.row(at - t.lineStart(l)));
    }

    /** The lower end of the row that a handle hangs on. */
    private float handleY(int at) {
        Rope t = doc.text();
        int l = t.lineAt(at);
        return y(l, box(l).row(at - t.lineStart(l))) + pen.high;
    }

    private void handles(Canvas c) {
        if (!doc.selected()) {
            handle(c, doc.caret(), 0);
            return;
        }
        handle(c, doc.from(), -1);
        handle(c, doc.to(), 1);
    }

    private void handle(Canvas c, int at, int way) {
        float y = handleY(at), x = handleX(at), r = k.dp(9);
        if (y < 0 || y > getHeight() || x < gutter - k.dp(6) || x > getWidth()) return;
        float mid = x + way * r * 0.8f, low = y + r;
        fill.setColor(k.look.ground);
        c.drawCircle(mid, low, r + k.dp(1.5), fill);
        fill.setColor(k.accent);
        c.drawCircle(mid, low, r, fill);
        c.drawRect(x - k.dp(1), y - pen.high + 1, x + k.dp(1), low, fill);
    }

    private boolean on(float px, float py, int at, int way) {
        float r = k.dp(9), x = handleX(at) + way * r * 0.8f, y = handleY(at) + r;
        return Math.abs(px - x) < k.dp(22) && py > y - k.dp(16) && py < y + k.dp(26);
    }

    private int grab(float px, float py) {
        if (handles && editable) {
            if (!doc.selected() && on(px, py, doc.caret(), 0)) return CARET;
            if (doc.selected() && on(px, py, doc.to(), 1)) return TO;
            if (doc.selected() && on(px, py, doc.from(), -1)) return FROM;
        }
        return long_() && px > getWidth() - k.dp(26) && SystemClock.uptimeMillis() - scrolledAt < 2500 ? THUMB : NONE;
    }

    /** The text is longer than the view is high. */
    private boolean long_() {
        return lastLine > 0 || lastRow > 0;
    }

    // Where in the whole text this is.

    private float part() {
        int lines = doc.text().lines();
        float in = row / (float) box(line).rows();
        return lines == 1 ? in : Math.min(1, (line + in) / (lastLine == 0 ? 1 : lastLine + lastRow / (float) box(lastLine).rows()));
    }

    private void thumb(Canvas c) {
        long since = SystemClock.uptimeMillis() - scrolledAt;
        if (!long_() || since > 2500 && grabbed != THUMB) return;
        float h = k.dp(40), y = (getHeight() - h) * part(), r = getWidth() - k.dp(3), wide = k.dp(grabbed == THUMB ? 8 : 5);
        fill.setColor(k.look.ground);
        c.drawRoundRect(r - wide - k.dp(1), y - k.dp(1), r + k.dp(1), y + h + k.dp(1), wide, wide, fill);
        fill.setColor(grabbed == THUMB ? k.accent : k.look.dim);
        c.drawRoundRect(r - wide, y, r, y + h, wide / 2, wide / 2, fill);
        if (grabbed == THUMB) {
            String s = Integer.toString(line + 1);
            Paint p = Type.HEAD.paint(getContext(), k.look.on(k.accent));
            float w = p.measureText(s) + k.dp(20), x = r - wide - k.dp(18) - w, mid = y + h / 2;
            fill.setColor(k.accent);
            c.drawRoundRect(x, mid - k.dp(16), x + w, mid + k.dp(16), k.dp(10), k.dp(10), fill);
            c.drawText(s, x + k.dp(10), mid - (p.ascent() + p.descent()) / 2, p);
        }
        removeCallbacks(fade);
        postDelayed(fade, 2600);
    }

    // Touch.

    private final class Finger extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            if (e.getX() < gutter - k.dp(4) && numbers) {
                doc.moveTo(place(gutter, e.getY()));
                typing.selectLines();
                handles = true;
                host.picked();
                return true;
            }
            int at = place(e.getX(), e.getY());
            if (doc.selected() && at >= doc.from() && at < doc.to()) {
                host.picked();
                return true;
            }
            doc.moveTo(at);
            handles = true;
            wake();
            host.type(false);
            return true;
        }

        @Override
        public boolean onDoubleTap(MotionEvent e) {
            word(e);
            host.picked();
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            if (fingers.isInProgress() || e.getPointerCount() > 1) return;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            picked = word(e);
            grabbed = WORDS;
            grabX = 0;
            grabY = 0;
            fromX = e.getX();
            fromY = e.getY();
            left = false;
        }

        private int[] word(MotionEvent e) {
            int[] w = typing.word(place(e.getX(), e.getY()));
            doc.select(w[0], w[1]);
            handles = true;
            invalidate();
            return w;
        }

        @Override
        public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
            if (grabbed != NONE || fingers.isInProgress()) return true;
            roll(dy);
            slide(dx);
            return true;
        }

        @Override
        public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
            if (grabbed != NONE || fingers.isInProgress()) return true;
            lastFly = 0;
            flying.fling(0, 0, 0, Math.round(-vy), 0, 0, Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
            postInvalidateOnAnimation();
            return true;
        }
    }

    @Override
    public void computeScroll() {
        if (!flying.computeScrollOffset()) return;
        float y = flying.getCurrY();
        if (!roll(y - lastFly) && y != lastFly) flying.forceFinished(true);
        lastFly = y;
        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (doc == null || pen == null) return true;
        int what = e.getActionMasked();
        touchX = e.getX();
        touchY = e.getY();
        if (what == MotionEvent.ACTION_DOWN) {
            down = true;
            flying.forceFinished(true);
            if (!isFocused()) requestFocus();
            grabbed = grab(touchX, touchY);
            if (grabbed == THUMB) {
                scrolledAt = SystemClock.uptimeMillis();
                invalidate();
            } else if (grabbed != NONE) {
                int at = grabbed == CARET ? doc.caret() : grabbed == FROM ? doc.from() : doc.to();
                // The finger stays below the line that it works on.
                grabX = touchX - handleX(at);
                grabY = touchY - handleY(at) + pen.high / 2f;
            }
        }
        if (grabbed == NONE) {
            fingers.onTouchEvent(e);
            finger.onTouchEvent(e);
        }
        if (grabbed != NONE && what == MotionEvent.ACTION_MOVE) {
            if (grabbed == THUMB) {
                float part = Math.max(0, Math.min(1, (touchY - k.dp(20)) / (getHeight() - k.dp(40))));
                jump(part);
            } else if (grabbed != WORDS || leaves()) {
                drag();
                removeCallbacks(pull);
                post(pull);
            }
        }
        if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
            down = false;
            removeCallbacks(pull);
            if (glass != null) glass.dismiss();
            glass = null;
            if (grabbed == FROM || grabbed == TO || grabbed == WORDS) {
                // The gesture detector has to know that this one is over.
                MotionEvent over = MotionEvent.obtain(e);
                over.setAction(MotionEvent.ACTION_CANCEL);
                finger.onTouchEvent(over);
                over.recycle();
                if (what == MotionEvent.ACTION_UP) host.picked();
            }
            grabbed = NONE;
            invalidate();
        }
        return true;
    }

    private void jump(float part) {
        int lines = doc.text().lines();
        scrolledAt = SystemClock.uptimeMillis();
        float to = part * (lastLine + lastRow / (float) box(lastLine).rows());
        line = Math.min(lines - 1, (int) to);
        row = (int) ((to - line) * box(line).rows());
        shift = 0;
        keepIn();
        host.moved();
        invalidate();
    }

    /** After a long press, small movements of the finger mean nothing. */
    private boolean leaves() {
        if (!left) left = Math.hypot(touchX - fromX, touchY - fromY) > ViewConfiguration.get(getContext()).getScaledTouchSlop();
        return left;
    }

    private void drag() {
        float x = touchX - grabX, y = Math.max(0, Math.min(getHeight() - 1, touchY - grabY));
        int at = place(x, y);
        switch (grabbed) {
            case CARET:
                doc.moveTo(at);
                break;
            case FROM:
                if (at >= doc.to()) grabbed = TO;
                doc.select(doc.to(), at);
                break;
            case TO:
                if (at < doc.from()) grabbed = FROM;
                doc.select(doc.from(), at);
                break;
            case WORDS:
                int[] w = typing.word(at);
                if (at < picked[0]) doc.select(picked[1], Math.min(picked[0], w[0]));
                else doc.select(picked[0], at > picked[1] ? w[1] : picked[1]);
                break;
            default:
                return;
        }
        handles = true;
        if (glass == null) glass = new Magnifier.Builder(this).build();
        float gy = Math.max(0, Math.min(getHeight(), handleY(at) - pen.high / 2f));
        glass.show(Math.max(0, Math.min(getWidth(), x)), gy);
    }

    /** Scrolls on while a handle is held at the edge. */
    private void pull() {
        if (!down || grabbed == NONE || grabbed == THUMB) return;
        float y = touchY - grabY, rim = pen.high;
        float by = y < rim ? y - rim : y > getHeight() - rim ? y - getHeight() + rim : 0;
        if (by == 0) return;
        if (roll(Math.max(-pen.high, Math.min(pen.high, by / 2)))) drag();
        postOnAnimation(pull);
    }

    // The controller.

    @Override
    public boolean comesFirst() {
        return true;
    }

    /** Whether the ring goes around it when it has the focus. */
    void ring(boolean on) {
        ringed = on;
    }

    @Override
    public boolean ring(Rect out) {
        if (ringed) return false;
        out.set(-1000, -1000, -900, -900);
        return true;
    }

    @Override
    public String hint() {
        return editable ? "Type" : null;
    }

    @Override
    public boolean scroll(float dx, float dy) {
        boolean a = roll(dy), b = slide(dx);
        return a || b || long_();
    }

    @Override
    public boolean press(Press p) {
        if (doc == null || pen == null) return false;
        if (p.key == Press.Key.A) {
            if (p.again) return true;
            if (p.second) {
                int[] w = typing.word(doc.caret());
                if (doc.from() == w[0] && doc.to() == w[1]) typing.selectLines();
                else doc.select(w[0], w[1]);
            } else if (editable) {
                host.type(true);
            }
            return true;
        }
        if (!p.key.isWay()) return false;
        handles = false;
        return go(p.key, p.second, false) || p.again;
    }

    /** Moves the caret. select: the other end of the selection stays. False if it was at the end already. */
    boolean go(Press.Key way, boolean select, boolean far) {
        int at = doc.caret(), to;
        boolean back = way == Press.Key.LEFT || way == Press.Key.UP;
        switch (way) {
            case LEFT:
            case RIGHT:
                if (doc.selected() && !select && !far) to = back ? doc.from() : doc.to();
                else if (far) to = back ? typing.wordLeft(at) : typing.wordRight(at);
                else to = back ? typing.left(at) : typing.right(at);
                break;
            case UP:
            case DOWN:
                if (doc.selected() && !select) at = back ? doc.from() : doc.to();
                return rows(at, back ? -1 : 1, select);
            default:
                return false;
        }
        if (to == at && (select || !doc.selected())) return false;
        put(to, select);
        return true;
    }

    private boolean rows(int at, int by, boolean select) {
        Rope t = doc.text();
        int l = t.lineAt(at);
        LineBox b = box(l);
        int r = b.row(at - t.lineStart(l));
        float x = goal >= 0 ? goal : b.x(at - t.lineStart(l), r);
        long p = step(l, r, by);
        int to;
        if (steps == 0) {
            // On the last row, down goes to its end, and up on the first one to its start.
            to = by < 0 ? 0 : t.length();
            if (to == doc.caret() && (select || !doc.selected())) return false;
        } else {
            int l2 = (int) (p >> 32);
            to = TextDoc.snap(t, t.lineStart(l2) + box(l2).at((int) p, x));
        }
        stays = true;
        put(to, select);
        stays = false;
        goal = x;
        return true;
    }

    private void put(int to, boolean select) {
        doc.select(select ? doc.anchor() : to, to);
        reveal(to, false);
    }

    void page(boolean back, boolean select) {
        int n = Math.max(1, rows() - 1);
        roll((back ? -n : n) * pen.high);
        rows(doc.caret(), back ? -n : n, select);
    }

    // A keyboard with keys.

    /** True if the key did something here. */
    boolean key(KeyEvent e) {
        if (doc == null || pen == null) return false;
        boolean isDown = e.getAction() == KeyEvent.ACTION_DOWN;
        int code = e.getKeyCode();
        boolean ctrl = e.isCtrlPressed() && !e.isAltPressed(), alt = e.isAltPressed() && !e.isCtrlPressed(), shiftKey = e.isShiftPressed();
        if (e.getAction() == KeyEvent.ACTION_MULTIPLE || KeyEvent.isModifierKey(code)) return false;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (!isDown) return true;
                handles = false;
                boolean upright = code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN;
                if (alt && upright && editable) typing.moveLines(code == KeyEvent.KEYCODE_DPAD_DOWN);
                else if (ctrl && upright) roll((code == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1) * pen.high);
                else go(way(code), shiftKey, ctrl);
                return true;
            case KeyEvent.KEYCODE_MOVE_HOME:
                if (isDown) put(ctrl ? 0 : typing.home(doc.caret()), shiftKey);
                return true;
            case KeyEvent.KEYCODE_MOVE_END:
                if (isDown) put(ctrl ? doc.text().length() : doc.text().lineEnd(doc.text().lineAt(doc.caret())), shiftKey);
                return true;
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (isDown) page(code == KeyEvent.KEYCODE_PAGE_UP, shiftKey);
                return true;
            default:
                break;
        }
        if (ctrl || code == KeyEvent.KEYCODE_ESCAPE || code >= KeyEvent.KEYCODE_F1 && code <= KeyEvent.KEYCODE_F12) {
            return isDown ? host.command(code, shiftKey) : ctrl;
        }
        if (!editable) return false;
        switch (code) {
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (isDown) typing.newLine();
                return true;
            case KeyEvent.KEYCODE_TAB:
                if (isDown && shiftKey) typing.untab();
                else if (isDown) typing.tab();
                return true;
            case KeyEvent.KEYCODE_DEL:
                if (isDown) typing.backspace(alt);
                return true;
            case KeyEvent.KEYCODE_FORWARD_DEL:
                if (isDown) typing.delete(alt);
                return true;
            default:
                break;
        }
        int c = e.getUnicodeChar();
        if (c == 0) return false;
        if (!isDown) return true;
        if ((c & KeyCharacterMap.COMBINING_ACCENT) != 0) {
            accent = c & KeyCharacterMap.COMBINING_ACCENT_MASK;
            return true;
        }
        if (accent != 0) {
            int both = KeyCharacterMap.getDeadChar(accent, c);
            if (both == 0) typing.type(new String(Character.toChars(accent)));
            else c = both;
            accent = 0;
        }
        typing.type(new String(Character.toChars(c)));
        return true;
    }

    private static Press.Key way(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: return Press.Key.LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return Press.Key.RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP: return Press.Key.UP;
            default: return Press.Key.DOWN;
        }
    }

    // A keyboard app.

    private InputMethodManager keyboards() {
        return getContext().getSystemService(InputMethodManager.class);
    }

    void showKeyboard() {
        requestFocus();
        post(() -> keyboards().showSoftInput(this, 0));
    }

    void hideKeyboard() {
        keyboards().hideSoftInputFromWindow(getWindowToken(), 0);
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return editable;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo out) {
        if (!editable || doc == null) return null;
        boolean prose = colors.syntax() == Syntax.NONE || colors.syntax() instanceof Markdown;
        out.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | (prose ? InputType.TYPE_TEXT_FLAG_CAP_SENTENCES : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        out.imeOptions = EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_ENTER_ACTION | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN
                | (secret ? EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING : 0);
        out.initialSelStart = doc.from();
        out.initialSelEnd = doc.to();
        int a = Math.max(0, doc.from() - 1000), z = Math.min(doc.text().length(), doc.to() + 1000);
        if (z - a < 20_000) out.setInitialSurroundingSubText(doc.text().text(a, z), a);
        Typist t = new Typist(this);
        out.initialCapsMode = t.getCursorCapsMode(out.inputType);
        batch = 0;
        openFrom = openTo = -1;
        return t;
    }

    void tellKeyboard() {
        if (batch == 0 && isFocused()) keyboards().updateSelection(this, doc.from(), doc.to(), openFrom, openTo);
    }

    TextDoc doc() {
        return doc;
    }

    Typing typing() {
        return typing;
    }

    boolean command(int key, boolean shift) {
        return host.command(key, shift);
    }

    // The caret blinks while somebody types.

    void typingNow(boolean on) {
        typingNow = on;
        wake();
    }

    private void wake() {
        caretOn = true;
        removeCallbacks(blink);
        if (typingNow && isAttachedToWindow()) postDelayed(blink, BLINK);
        invalidate();
    }

    private void blink() {
        caretOn = !caretOn;
        invalidate();
        if (typingNow && isAttachedToWindow()) postDelayed(blink, BLINK);
    }

    /** While a field on the other display is typed in, a keyboard's keys still come to this window if it was touched last. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (Field.typing()) for (Stage s : Stages.all()) if (s.getWindowToken() != getWindowToken() && s.findFocus() instanceof EditText) return s.dispatchKeyEvent(e);
        return super.dispatchKeyEvent(e);
    }

    @Override
    protected void onAttachedToWindow() {
        // Otherwise Android shows its keyboard as soon as this window comes to the front for the first time.
        for (Context c = getContext(); c instanceof ContextWrapper; c = ((ContextWrapper) c).getBaseContext()) {
            if (c instanceof Activity) ((Activity) c).getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        super.onAttachedToWindow();
        wake();
    }

    @Override
    public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on) host.back();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        flying.forceFinished(true);
        removeCallbacks(blink);
        removeCallbacks(pull);
        removeCallbacks(fade);
        if (glass != null) glass.dismiss();
        if (doc != null) doc.unwatch(this);
    }

    /** Where the selection or the caret stands on the view, for what the user can do with it. False if it is out of sight. */
    boolean place(Rect out) {
        if (pen == null) return false;
        float a = handleY(doc.from()) - pen.high, b = handleY(doc.to());
        if (b <= 0 || a >= getHeight()) return false;
        float x1 = handleX(doc.from()), x2 = handleX(doc.to());
        boolean several = b - a > pen.high * 1.5f;
        out.set(Math.round(several ? gutter : Math.min(x1, x2)), Math.round(a), Math.round(several ? getWidth() : Math.max(x1, x2)), Math.round(b));
        return true;
    }
}
