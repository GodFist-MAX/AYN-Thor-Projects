package dev.thorfiles.view;

import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.icu.text.BreakIterator;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.Magnifier;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A document as one long page. Words in it can be picked, and links can be followed. */
public final class DocView extends RollView {
    public interface Host {
        /** "#name" leads to a place in the document, "file:…" to a file in the same place, everything else outside. */
        void link(String to);

        /** A touch that met neither a link nor a picture. */
        void tapped();

        void picture(String name);

        /** Another place shows. */
        void moved();

        /** Two fingers want letters of this size. */
        void size(float sp, boolean done);

        /** Something is selected and can be copied; at says where. Null: nothing is any more. */
        void picked(Rect at);

        /** The user wants to do something with what is marked. */
        void choose();

        /** The next chapter, or the one before. False if there are none. */
        boolean chapter(int way);
    }

    /** A place between two letters. */
    static final class At implements Comparable<At> {
        final int row, piece, in;

        At(int row, int piece, int in) {
            this.row = row;
            this.piece = piece;
            this.in = in;
        }

        @Override
        public int compareTo(At o) {
            return row != o.row ? Integer.compare(row, o.row) : piece != o.piece ? Integer.compare(piece, o.piece) : Integer.compare(in, o.in);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof At && compareTo((At) o) == 0;
        }

        @Override
        public int hashCode() {
            return Objects.hash(row, piece, in);
        }
    }

    private static final int NONE = -1, FROM = 1, TO = 2, WORDS = 3;
    static final float SMALLEST = 9, LARGEST = 44;

    private final Host host;
    private final Path path = new Path();
    private final Runnable pull = this::pull;
    private final Map<Integer, Typeset.Row> rows = new LinkedHashMap<Integer, Typeset.Row>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Typeset.Row> e) {
            return size() > 160;
        }
    };
    private Doc doc;
    private DocPictures pictures;
    private Typeset type;
    private Paper paper;
    private Typeset.Letters letters = Typeset.Letters.PLAIN;
    private float sp = 17, leading = 1.3f, left, rim, side;
    /** The lines only get as long as they are easy to read. */
    private boolean narrow = true;
    /** Where to begin, until the view has a size. */
    private int wantedRow;
    private float wantedPart;
    private final Map<Doc.Block, List<DocFind.Hit>> hits = new IdentityHashMap<>();
    private DocFind.Hit now;
    private At from, to;
    private int grabbed = NONE;
    private float grabX, grabY, touchX, touchY, downX, downY;
    private boolean down, away;
    /** The word that the long touch met. */
    private At[] first;
    private Magnifier glass;
    /** With the controller, whole rows are marked: the one where it began, and the one where it is now. */
    private int markFrom = NONE, mark = NONE;
    private boolean ringed = true;

    public DocView(Kit k, Host host) {
        super(k);
        this.host = host;
        paper = new Paper(Paper.Kind.APP, k.look);
    }

    /** Shows a document from a place in it on. */
    void place(Doc d, DocPictures p, int row, float part) {
        doc = d;
        pictures = p;
        hits.clear();
        now = null;
        clear();
        anew(row, part);
    }

    /** Call it after {@link #place(int, float)}. */
    void shown() {
        moved();
    }

    void look(Paper.Kind kind, Typeset.Letters letters, float sp, float leading, boolean narrow) {
        float part = type == null ? wantedPart : part();
        int row = type == null ? wantedRow : top();
        paper = new Paper(kind, k.look);
        this.letters = letters;
        this.sp = Math.max(SMALLEST, Math.min(LARGEST, sp));
        this.leading = leading;
        this.narrow = narrow;
        setBackgroundColor(paper.ground);
        anew(row, part);
    }

    private void anew(int row, float part) {
        rows.clear();
        type = null;
        wantedRow = row;
        wantedPart = part;
        if (doc == null || getWidth() == 0) return;
        float em = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, getResources().getDisplayMetrics());
        rim = Math.min(getWidth() * 0.06f, Math.max(k.dp(14), em));
        float full = getWidth() - 2 * rim, column = narrow ? Math.min(full, em * 40) : full;
        left = (getWidth() - column) / 2;
        type = new Typeset(doc, pictures, paper, letters, em, leading, k.dp(1f), column, full, getResources().getDisplayMetrics().heightPixels * 0.8f);
        place(row, part);
        anew(part);
    }

    /** A picture came. Rows that had to guess its size are set again. */
    void came(String name) {
        float part = type == null ? 0 : part();
        boolean any = rows.values().removeIf(r -> r.shows.contains(name));
        if (any && type != null) anew(part);
        invalidate();
    }

    void ring(boolean on) {
        ringed = on;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (w != ow) {
            float part = type == null ? wantedPart : part();
            int row = type == null ? wantedRow : top();
            type = null;
            super.onSizeChanged(w, h, ow, oh);
            anew(row, part);
        } else {
            super.onSizeChanged(w, h, ow, oh);
        }
    }

    private Typeset.Row box(int row) {
        Typeset.Row r = rows.get(row);
        if (r == null) {
            r = type.row(row);
            rows.put(row, r);
            for (int i = 0; i < doc.blocks.get(row).spans.length; i += 5) {
                if ((doc.blocks.get(row).spans[i + 2] & Doc.PICTURE) != 0) r.shows.add(doc.links.get(doc.blocks.get(row).spans[i + 4]));
            }
        }
        return r;
    }

    @Override
    protected int count() {
        return type == null ? 0 : doc.blocks.size();
    }

    @Override
    protected float height(int row) {
        return box(row).height;
    }

    /** Where the left edge of a row is on the view. */
    private float x(Typeset.Row r) {
        float full = getWidth() - 2 * rim;
        return r.wide == 0 ? left : r.wide <= full ? (getWidth() - r.wide) / 2 : rim - Math.min(side, r.wide - full);
    }

    @Override
    protected void draw(Canvas c, int row, float y, float height) {
        Typeset.Row r = box(row);
        c.save();
        c.translate(x(r), y);
        type.under(c, r);
        for (int i = 0; i < r.pieces.size(); i++) marks(c, row, i, r.pieces.get(i));
        type.over(c, r);
        c.restore();
    }

    private void marks(Canvas c, int row, int piece, Typeset.Piece p) {
        int n = p.text.getText().length();
        if (from != null && from.row <= row && to.row >= row) {
            int a = from.compareTo(new At(row, piece, 0)) <= 0 ? 0 : from.row == row && from.piece == piece ? from.in : n;
            int z = to.compareTo(new At(row, piece, n)) >= 0 ? n : to.row == row && to.piece == piece ? to.in : 0;
            if (a < z) mark(c, p, a, z, paper.picked);
        }
        List<DocFind.Hit> found = hits.get(p.block);
        if (found != null) for (DocFind.Hit h : found) found(c, p, h.from, Math.min(h.to, n), h == now);
    }

    private void found(Canvas c, Typeset.Piece p, int a, int z, boolean now) {
        mark(c, p, a, z, now ? paper.now : paper.found);
        fill.setColor(paper.under);
        RectF at = new RectF();
        for (int line = p.text.getLineForOffset(a); line < p.text.getLineCount() && p.text.getLineStart(line) < z; line++) {
            part(p, line, a, z, at);
            c.drawRect(at.left, at.bottom - k.dp(now ? 2.5f : 1), at.right, at.bottom, fill);
        }
    }

    /** Where the letters from a to z are in this line. */
    private static void part(Typeset.Piece p, int line, int a, int z, RectF out) {
        int end = p.text.getLineVisibleEnd(line), from = Math.max(a, p.text.getLineStart(line)), to = Math.min(z, end);
        float one = p.text.getPrimaryHorizontal(from), two = to == end && to < p.text.getText().length() ? p.text.getLineRight(line) : p.text.getPrimaryHorizontal(to);
        out.set(p.x + Math.min(one, two), p.y + p.text.getLineTop(line), p.x + Math.max(one, two), p.y + p.text.getLineBottom(line));
    }

    private void mark(Canvas c, Typeset.Piece p, int a, int z, int color) {
        p.text.getSelectionPath(a, z, path);
        path.offset(p.x, p.y);
        fill.setColor(color);
        c.drawPath(path, fill);
    }

    @Override
    protected void over(Canvas c) {
        if (from == null || marking()) return;
        handle(c, from, -1);
        handle(c, to, 1);
    }

    @Override
    protected void moved() {
        if (type == null) return;
        Set<String> near = new HashSet<>();
        int end = Math.min(count(), at(getHeight()) + 8);
        for (int i = Math.max(0, top() - 4); i < end; i++) near.addAll(box(i).shows);
        pictures.want(near);
        host.moved();
    }

    @Override
    protected boolean slide(float dx) {
        float most = 0;
        for (int i = top(); i < count() && y(i) < getHeight(); i++) most = Math.max(most, box(i).wide - (getWidth() - 2 * rim));
        if (most <= 0) return false;
        float to = Math.max(0, Math.min(most, side + dx));
        if (to == side) return false;
        side = to;
        invalidate();
        return true;
    }

    @Override
    protected void sized(float by, boolean done) {
        host.size(Math.max(SMALLEST, Math.min(LARGEST, sp * by)), done);
    }

    // What was found.

    void hits(List<DocFind.Hit> all, DocFind.Hit shown) {
        hits.clear();
        for (DocFind.Hit h : all) hits.computeIfAbsent(h.block, b -> new ArrayList<>()).add(h);
        now = shown;
        invalidate();
    }

    /** Shows one of them. */
    void reveal(DocFind.Hit h) {
        now = h;
        invalidate();
        if (type == null) {
            wantedRow = h.row;
            wantedPart = 0;
            return;
        }
        Typeset.Piece p = box(h.row).pieces.get(h.piece);
        int line = p.text.getLineForOffset(h.from);
        into(h.row, p.y + p.text.getLineTop(line), p.y + p.text.getLineBottom(line));
        Typeset.Row r = box(h.row);
        if (r.wide > getWidth() - 2 * rim) {
            float x = x(r) + p.x + p.text.getPrimaryHorizontal(h.from);
            if (x < rim || x > getWidth() - 4 * rim) slide(x - getWidth() / 3f);
        }
    }

    /** Brings a part of a row into sight, unless it is there already. */
    private void into(int row, float top, float bottom) {
        float y = row >= top() && row - top() < 500 ? y(row) : Float.NEGATIVE_INFINITY;
        if (y + top >= k.dp(8) && y + bottom <= getHeight() - k.dp(8)) return;
        go(row);
        roll(top - getHeight() * 0.3f);
    }

    // Selecting.

    boolean selected() {
        return from != null;
    }

    void clear() {
        if (from == null && mark == NONE) return;
        Rect before = new Rect();
        boolean had = ring(before);
        from = to = null;
        markFrom = mark = NONE;
        if (had) Stage.ringMoved(this, before);
        invalidate();
        host.picked(null);
    }

    void selectAll() {
        if (doc == null || doc.blocks.isEmpty()) return;
        int last = doc.blocks.size() - 1;
        int[] n = {0, 0};
        Doc.texts(doc.blocks.get(last), b -> {
            n[0]++;
            n[1] = b.text.length();
        });
        from = new At(0, 0, 0);
        to = new At(last, Math.max(0, n[0] - 1), n[1]);
        markFrom = mark = NONE;
        invalidate();
        host.picked(where());
    }

    /** What is selected, as it would be typed. */
    String text() {
        if (from == null) return "";
        return DocFind.text(doc, from.row, from.piece, from.in, to.row, to.piece, to.in);
    }

    /** The place in the text that is nearest to a point of the view; null if there is no text. */
    private At place(float px, float py) {
        int n = count(), row = Math.min(n - 1, at(Math.max(0, Math.min(getHeight(), py))));
        if (n == 0) return null;
        // Rows without a text lie between others.
        for (int by = 0; by < 50; by++) {
            for (int i : new int[] {row + by, row - by}) {
                if (i < 0 || i >= n) continue;
                Typeset.Row r = box(i);
                if (r.pieces.isEmpty()) continue;
                return place(i, r, px - x(r), py - y(i));
            }
        }
        return null;
    }

    private static At place(int row, Typeset.Row r, float x, float y) {
        int best = 0;
        double near = Double.MAX_VALUE;
        for (int i = 0; i < r.pieces.size(); i++) {
            Typeset.Piece p = r.pieces.get(i);
            float dy = y < p.y ? p.y - y : Math.max(0, y - p.y - p.text.getHeight()), dx = x < p.x ? p.x - x : Math.max(0, x - p.x - p.text.getWidth());
            double d = Math.hypot(dx, 3 * dy);
            if (d < near) {
                near = d;
                best = i;
            }
        }
        Typeset.Piece p = r.pieces.get(best);
        int line = p.text.getLineForVertical((int) (y - p.y));
        return new At(row, best, p.text.getOffsetForHorizontal(line, x - p.x));
    }

    private At[] word(At at) {
        String s = box(at.row).pieces.get(at.piece).block.text;
        BreakIterator b = BreakIterator.getWordInstance();
        b.setText(s);
        int a = at.in >= s.length() ? Math.max(0, s.length() - 1) : at.in;
        int z = s.isEmpty() ? 0 : b.following(a), y = s.isEmpty() ? 0 : b.previous();
        return new At[] {new At(at.row, at.piece, Math.max(0, y)), new At(at.row, at.piece, z < 0 ? s.length() : z)};
    }

    private void select(At a, At b) {
        boolean turn = a.compareTo(b) > 0;
        from = turn ? b : a;
        to = turn ? a : b;
        invalidate();
    }

    /** The selection as far as it shows. */
    private Rect where() {
        Rect r = new Rect(0, 0, getWidth(), getHeight());
        float[] a = spot(from), b = spot(to);
        r.top = (int) Math.max(0, a[1] - a[2]);
        r.bottom = (int) Math.min(getHeight(), b[1]);
        if (from.row == to.row && a[1] == b[1]) {
            r.left = (int) a[0];
            r.right = (int) b[0];
        }
        return r;
    }

    /** Where a place is on the view: x, the lower end of its line, and the height of the line. */
    private float[] spot(At at) {
        if (at.row < top() - 300) return new float[] {0, -getHeight(), 0};
        if (at.row > top() + 300) return new float[] {0, 2 * getHeight(), 0};
        Typeset.Row r = box(at.row);
        if (at.piece >= r.pieces.size()) return new float[] {x(r), y(at.row) + r.height, r.height};
        Typeset.Piece p = r.pieces.get(at.piece);
        int line = p.text.getLineForOffset(at.in);
        return new float[] {x(r) + p.x + p.text.getPrimaryHorizontal(at.in), y(at.row) + p.y + p.text.getLineBottom(line), p.text.getLineBottom(line) - p.text.getLineTop(line)};
    }

    private void handle(Canvas c, At at, int way) {
        float[] s = spot(at);
        float x = s[0], y = s[1], r = k.dp(9);
        if (y < 0 || y > getHeight()) return;
        float mid = x + way * r * 0.8f, low = y + r;
        fill.setColor(paper.ground);
        c.drawCircle(mid, low, r + k.dp(1.5f), fill);
        fill.setColor(paper.link);
        c.drawCircle(mid, low, r, fill);
        c.drawRect(x - k.dp(1), y - s[2], x + k.dp(1), low, fill);
    }

    private boolean on(At at, int way) {
        float[] s = spot(at);
        float r = k.dp(9), x = s[0] + way * r * 0.8f, y = s[1] + r;
        return Math.abs(touchX - x) < k.dp(22) && touchY > y - k.dp(16) && touchY < y + k.dp(26);
    }

    @Override
    protected boolean held(int row, float x, float y) {
        At at = place(x, y + y(row));
        if (at == null) return false;
        markFrom = mark = NONE;
        first = word(at);
        select(first[0], first[1]);
        grabbed = WORDS;
        grabX = grabY = 0;
        downX = touchX;
        downY = touchY;
        away = false;
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        touchX = e.getX();
        touchY = e.getY();
        if (what == MotionEvent.ACTION_DOWN) {
            down = true;
            grabbed = from == null || marking() ? NONE : on(to, 1) ? TO : on(from, -1) ? FROM : NONE;
            if (grabbed != NONE) {
                // The finger stays below the line that it works on.
                float[] s = spot(grabbed == FROM ? from : to);
                grabX = touchX - s[0];
                grabY = touchY - s[1] + s[2] / 2;
                return true;
            }
        }
        if (grabbed == NONE) return super.onTouchEvent(e);
        if (what == MotionEvent.ACTION_MOVE) {
            if (!away) away = grabbed != WORDS || Math.hypot(touchX - downX, touchY - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop();
            if (away) {
                drag();
                removeCallbacks(pull);
                post(pull);
            }
        } else if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL) {
            down = false;
            removeCallbacks(pull);
            if (glass != null) glass.dismiss();
            glass = null;
            if (grabbed == WORDS) {
                MotionEvent over = MotionEvent.obtain(e);
                over.setAction(MotionEvent.ACTION_CANCEL);
                super.onTouchEvent(over);
                over.recycle();
            }
            grabbed = NONE;
            if (from != null) host.picked(where());
        }
        return true;
    }

    private void drag() {
        At at = place(touchX - grabX, touchY - grabY);
        if (at == null) return;
        if (grabbed == WORDS) {
            At[] w = word(at);
            if (at.compareTo(first[0]) < 0) select(w[0], first[1]);
            else select(first[0], at.compareTo(first[1]) > 0 ? w[1] : first[1]);
        } else {
            At other = grabbed == FROM ? to : from;
            if (at.equals(other)) return;
            if (at.compareTo(other) > 0 == (grabbed == FROM)) grabbed = grabbed == FROM ? TO : FROM;
            select(other, at);
        }
        if (glass == null) glass = new Magnifier.Builder(this).build();
        float[] s = spot(at);
        glass.show(Math.max(0, Math.min(getWidth(), touchX - grabX)), Math.max(0, Math.min(getHeight(), s[1] - s[2] / 2)));
    }

    /** Rolls on while a handle is held at the edge. */
    private void pull() {
        if (!down || grabbed == NONE) return;
        float y = touchY - grabY, edge = k.dp(40), by = y < edge ? y - edge : y > getHeight() - edge ? y - getHeight() + edge : 0;
        if (by == 0) return;
        if (roll(Math.max(-edge, Math.min(edge, by / 2)))) drag();
        postOnAnimation(pull);
    }

    @Override
    protected void tapped(int row, float x, float y) {
        if (from != null) {
            At at = place(x, y + y(row));
            if (!marking() && at != null && at.compareTo(from) >= 0 && at.compareTo(to) <= 0) host.picked(where());
            else clear();
            return;
        }
        if (row >= count()) {
            host.tapped();
            return;
        }
        Typeset.Row r = box(row);
        float px = x - x(r);
        String link = link(r, px, y);
        if (link != null) {
            host.link(link);
            return;
        }
        for (Typeset.Picture p : r.pictures) {
            if (!p.at.contains(px, y)) continue;
            host.picture(p.name);
            return;
        }
        host.tapped();
    }

    /** The link that is nearest to a finger, if one is near enough. */
    private String link(Typeset.Row r, float x, float y) {
        String found = null;
        double near = k.dp(16);
        RectF at = new RectF();
        for (Typeset.Piece p : r.pieces) {
            if (y < p.y - near || y > p.y + p.text.getHeight() + near) continue;
            int[] s = p.block.spans;
            for (int i = 0; i < s.length; i += 5) {
                if (s[i + 4] < 0 || (s[i + 2] & Doc.PICTURE) != 0) continue;
                for (int line = p.text.getLineForOffset(s[i]); line < p.text.getLineCount() && p.text.getLineStart(line) < s[i + 1]; line++) {
                    part(p, line, s[i], s[i + 1], at);
                    double d = Math.hypot(x < at.left ? at.left - x : Math.max(0, x - at.right), y < at.top ? at.top - y : Math.max(0, y - at.bottom));
                    if (d >= near) continue;
                    near = d;
                    found = doc.links.get(s[i + 4]);
                }
            }
        }
        return found;
    }

    // The controller.

    boolean marking() {
        return mark != NONE;
    }

    /** The links in what is marked, each of them once, and the words that lead there. */
    Map<String, String> links() {
        Map<String, String> all = new LinkedHashMap<>();
        if (mark == NONE) return all;
        for (int i = Math.min(mark, markFrom); i <= Math.max(mark, markFrom); i++) {
            Doc.texts(doc.blocks.get(i), b -> {
                for (int s = 0; s < b.spans.length; s += 5) {
                    if (b.spans[s + 4] >= 0 && (b.spans[s + 2] & Doc.PICTURE) == 0) all.merge(doc.links.get(b.spans[s + 4]), b.text.substring(b.spans[s], b.spans[s + 1]), String::concat);
                }
            });
        }
        return all;
    }

    /** The picture that is marked, or null. */
    String picture() {
        if (mark == NONE || mark != markFrom) return null;
        Typeset.Row r = box(mark);
        return r.pictures.isEmpty() ? null : r.pictures.get(0).name;
    }

    private boolean takes(int row) {
        Doc.Kind kind = doc.blocks.get(row).kind;
        return kind != Doc.Kind.PAGE && kind != Doc.Kind.RULE;
    }

    /** Marks the first row that shows as a whole. */
    private void begin() {
        int n = count();
        for (int i = top(); i < n && y(i) < getHeight(); i++) {
            if (!takes(i) || y(i) + box(i).above < 0) continue;
            markFrom = i;
            mark(i, false);
            return;
        }
        for (int i = top(); i < n; i++) {
            if (!takes(i)) continue;
            markFrom = i;
            mark(i, false);
            return;
        }
    }

    private void mark(int row, boolean more) {
        Rect before = new Rect();
        boolean had = mark != NONE && ring(before);
        mark = row;
        if (!more) markFrom = row;
        int a = Math.min(mark, markFrom), b = Math.max(mark, markFrom);
        int[] n = {0, 0};
        Doc.texts(doc.blocks.get(b), x -> {
            n[0]++;
            n[1] = x.text.length();
        });
        from = new At(a, 0, 0);
        to = new At(b, Math.max(0, n[0] - 1), n[1]);
        Typeset.Row r = box(row);
        into(row, r.above, Math.min(r.low, r.above + getHeight() * 0.6f));
        invalidate();
        Stage.ringMoved(this, had ? before : null);
        host.picked(null);
    }

    private boolean step(int way, boolean more) {
        // A row that is higher than the screen is read before the next one comes.
        Typeset.Row r = box(mark);
        float y = y(mark);
        if (way > 0 && y + r.low > getHeight() + 1 && roll(Math.min(getHeight() * 0.3f, y + r.low - getHeight()))) return true;
        if (way < 0 && y + r.above < -1 && roll(Math.max(-getHeight() * 0.3f, y + r.above))) return true;
        for (int i = mark + way; i >= 0 && i < count(); i += way) {
            if (!takes(i)) continue;
            mark(i, more);
            return true;
        }
        return true;
    }

    @Override
    public boolean ring(Rect out) {
        if (mark != NONE && type != null) {
            int a = Math.min(mark, markFrom), b = Math.max(mark, markFrom);
            Typeset.Row r = box(a), z = box(b);
            float wide = Math.max(r.wide == 0 ? type.width : r.wide, type.width), x = Math.min(x(r), x(z));
            out.set((int) Math.max(k.dp(2), x - k.dp(8)), (int) Math.max(k.dp(2), y(a) + r.above - k.dp(5)), (int) Math.min(getWidth() - k.dp(2), x + wide + k.dp(8)), (int) Math.min(getHeight() - k.dp(2), y(b) + z.low + k.dp(5)));
            return true;
        }
        if (ringed) return false;
        out.set(-1000, -1000, -900, -900);
        return true;
    }

    @Override
    public String hint() {
        return doc == null ? null : marking() ? "Choose" : "Mark";
    }

    @Override
    public boolean press(Press p) {
        if (type == null) return false;
        switch (p.key) {
            case A:
                if (p.again) return true;
                if (marking()) {
                    host.choose();
                } else {
                    clear();
                    begin();
                }
                return true;
            case UP:
            case DOWN:
                if (!marking()) return p.second && host.chapter(p.key == Press.Key.UP ? -1 : 1) || super.press(p);
                return step(p.key == Press.Key.UP ? -1 : 1, p.second);
            case LEFT:
            case RIGHT:
                float way = p.key == Press.Key.LEFT ? -1 : 1;
                if (slide(way * getWidth() * 0.15f)) return true;
                if (!marking()) page((int) way);
                return true;
            default:
                return false;
        }
    }

    /** Turns to the next page, or back. What was cut off at the edge is whole then. */
    void page(int way) {
        if (type == null) return;
        arrive();
        float h = getHeight(), rim = k.dp(10), edge = way > 0 ? h : 0, cut = edge;
        for (int i = top(); i < count(); i++) {
            float y = y(i);
            if (y >= h || way < 0 && y >= 0) break;
            Typeset.Row r = box(i);
            for (Typeset.Piece p : r.pieces) {
                float up = y + p.y, low = up + p.text.getHeight();
                if (up >= edge || low <= edge) continue;
                int line = p.text.getLineForVertical((int) (edge - up));
                cut = way > 0 ? Math.min(cut, up + p.text.getLineTop(line)) : Math.max(cut, up + p.text.getLineBottom(line));
            }
            for (Typeset.Picture p : r.pictures) {
                if (y + p.at.top >= edge || y + p.at.bottom <= edge) continue;
                cut = way > 0 ? Math.min(cut, y + p.at.top) : Math.max(cut, y + p.at.bottom);
            }
        }
        // Something that is nearly as high as the page would keep it from going on.
        if (Math.abs(cut - edge) > h * 0.6f) cut = edge;
        glide(way > 0 ? cut - rim : cut - h + rim);
    }
}
