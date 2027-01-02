package dev.thorfiles.view;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;

import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** The pages of a PDF file below each other, as wide as the display or one by one. */
final class PdfView extends PanView {
    enum Fit {
        /** As wide as the display. */
        WIDTH,
        /** A whole page at a time. */
        PAGE,
        /** Two pages next to each other, like in an open book. */
        TWO
    }

    /** The colors of the paper. */
    enum Tint { WHITE, WARM, DARK }

    /** A page drawn larger than this at once takes too long and too much memory. Then only the part that shows is drawn sharply. */
    private static final double MOST_BASE = 6_000_000;

    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final IntConsumer turned;
    private final Runnable rested;
    private PdfPages pages;
    private float[] sizes = {};
    /** Where each page lies while the zoom is 1. */
    private RectF[] places = {};
    private float allWide, allHigh;
    private Fit fit = Fit.WIDTH;
    private Tint tint = Tint.WHITE;
    private final Map<Integer, PdfPages.Piece> sharp = new HashMap<>();
    private int told = -1, wishPage = -1;
    private float wishPart;

    /** turned: another page is in the middle now. rested: it has come to a stop. */
    PdfView(Kit k, IntConsumer turned, Runnable rested) {
        super(k);
        this.turned = turned;
        this.rested = rested;
        setContentDescription("The page");
        setBackgroundColor(k.look.ground);
    }

    void set(PdfPages p, float[] sizes) {
        pages = p;
        this.sizes = sizes;
        sharp.clear();
        arrange();
    }

    /** Some more sizes are known. What shows stays where it is. */
    void sizes(float[] all) {
        sizes = all;
        arrange();
    }

    void fit(Fit f) {
        fit = f;
        zoom = 1;
        arrange();
    }

    void tint(Tint t) {
        tint = t;
        switch (t) {
            case WHITE:
                picture.setColorFilter(null);
                break;
            case WARM:
                picture.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[] {0.97f, 0, 0, 0, 0, 0, 0.92f, 0, 0, 0, 0, 0, 0.79f, 0, 0, 0, 0, 0, 1, 0})));
                break;
            case DARK:
                // Light and dark change places, and the colors stay what they were.
                picture.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[] {
                        0.493f, -1.228f, -0.124f, 0, 230, -0.366f, -0.369f, -0.124f, 0, 230, -0.366f, -1.228f, 0.735f, 0, 230, 0, 0, 0, 1, 0})));
                break;
            default:
                throw new IllegalStateException();
        }
        setBackgroundColor(t == Tint.WHITE ? k.look.ground : t == Tint.WARM ? 0xFFE4D5AE : 0xFF000000);
        invalidate();
    }

    private int paper() {
        return tint == Tint.WHITE ? 0xFFFFFFFF : tint == Tint.WARM ? 0xFFF7EBC9 : 0xFF0B0B0B;
    }

    private int count() {
        return sizes.length / 2;
    }

    private void arrange() {
        int n = count(), vw = getWidth(), vh = getHeight();
        if (n == 0 || vw == 0 || vh == 0) return;
        int page = wishPage >= 0 ? wishPage : first();
        float part = wishPage >= 0 ? wishPart : part(page);
        float m = k.dp(8), yy = 0;
        RectF[] now = new RectF[n];
        if (fit == Fit.WIDTH) {
            float w = vw - 2 * m;
            for (int i = 0; i < n; i++) {
                float h = w * high(i) / wide(i);
                now[i] = new RectF(m, yy + m, m + w, yy + m + h);
                yy += h + m;
            }
            yy += m;
        } else {
            for (int i = 0; i < n; ) {
                // The cover of a book stands alone.
                int two = fit == Fit.TWO && i > 0 && i + 1 < n ? 2 : 1;
                float w = wide(i) + (two == 2 ? wide(i + 1) : 0), h = two == 2 ? Math.max(high(i), high(i + 1)) : high(i);
                float s = Math.min((vw - m * (two + 1)) / w, (vh - 2 * m) / h), xx = (vw - w * s - (two - 1) * m) / 2;
                for (int j = i; j < i + two; j++) {
                    float pw = wide(j) * s, ph = high(j) * s, t = yy + (vh - ph) / 2;
                    now[j] = new RectF(xx, t, xx + pw, t + ph);
                    xx += pw + m;
                }
                yy += vh;
                i += two;
            }
        }
        places = now;
        allWide = vw;
        allHigh = yy;
        wishPage = -1;
        y = now[page].top * zoom + now[page].height() * zoom * part - (part == 0 ? topOf(page) : 0);
        hold();
        news();
    }

    private float wide(int i) {
        float w = sizes[2 * i];
        return w > 0 ? w : sizes[0] > 0 ? sizes[0] : 595;
    }

    private float high(int i) {
        float h = sizes[2 * i + 1];
        return h > 0 ? h : sizes[1] > 0 ? sizes[1] : 842;
    }

    /** The room above a page when it is turned to. */
    private float topOf(int page) {
        return fit == Fit.WIDTH ? k.dp(8) : Math.max(0, (getHeight() - places(page).height() * zoom) / 2);
    }

    private RectF places(int page) {
        return places[page];
    }

    @Override
    float wide() {
        return allWide * zoom;
    }

    @Override
    float high() {
        return allHigh * zoom;
    }

    /** The first page of which something shows. */
    private int first() {
        int a = 0, b = places.length - 1;
        while (a < b) {
            int m = (a + b) / 2;
            if (places[m].bottom * zoom > y + 1) b = m;
            else a = m + 1;
        }
        return Math.max(0, a);
    }

    private float part(int page) {
        if (page >= places.length) return 0;
        RectF p = places[page];
        return Math.max(0, Math.min(1, (y / zoom - p.top) / p.height()));
    }

    /** The page in the middle of the view. */
    int page() {
        float mid = y + getHeight() / 2f;
        int p = first();
        while (p + 1 < places.length && places[p + 1].top * zoom <= mid) p++;
        // Of two next to each other, the left one.
        while (p > 0 && places[p - 1].bottom > places[p].top + 1) p--;
        return p;
    }

    /** The place in the whole file, in thousandths of a page. */
    long place() {
        if (places.length == 0) return 0;
        int p = first();
        return p * 1000L + Math.min(999, Math.round(part(p) * 1000));
    }

    void place(long at) {
        stop();
        int p = (int) Math.max(0, Math.min(count() - 1, at / 1000));
        wishPage = p;
        wishPart = at % 1000 / 1000f;
        arrange();
    }

    /** Turns to a page. */
    void go(int page, boolean slowly) {
        if (places.length == 0) return;
        page = Math.max(0, Math.min(places.length - 1, page));
        float to = places[page].top * zoom - topOf(page);
        if (slowly) {
            glideTo(x, to);
        } else {
            stop();
            moveTo(x, to);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        arrange();
    }

    @Override
    void moved() {
        ask(false);
        int p = page();
        if (p != told) {
            told = p;
            turned.accept(p);
        }
    }

    @Override
    void settled() {
        ask(true);
        rested.run();
    }

    private PdfPages.Piece base(int i) {
        float w = places[i].width(), h = places[i].height();
        double s = Math.min(1, Math.sqrt(MOST_BASE / (w * h)));
        return new PdfPages.Piece(i, Math.max(1, (int) Math.round(w * s)), Math.max(1, (int) Math.round(h * s)));
    }

    /** Asks for what shows, and for the pages around it. still: nothing moves, so the sharp parts are worth their time. */
    private void ask(boolean still) {
        if (pages == null || places.length == 0) return;
        List<PdfPages.Piece> all = new ArrayList<>();
        int a = first(), b = a;
        while (b + 1 < places.length && places[b + 1].top * zoom < y + getHeight()) b++;
        for (int i = a; i <= b; i++) all.add(base(i));
        if (still) {
            sharp.keySet().retainAll(range(a, b));
            for (int i = a; i <= b; i++) {
                PdfPages.Piece p = piece(i);
                if (p == null) continue;
                all.add(p);
                if (!p.equals(sharp.get(i)) && pages.get(p) != null) sharp.put(i, p);
            }
        }
        if (b + 1 < places.length) all.add(base(b + 1));
        if (a > 0) all.add(base(a - 1));
        pages.want(all);
    }

    private static List<Integer> range(int a, int b) {
        List<Integer> all = new ArrayList<>();
        for (int i = a; i <= b; i++) all.add(i);
        return all;
    }

    /** The part of a page that shows, in full sharpness. Null if the page as a whole is sharp already. */
    private PdfPages.Piece piece(int i) {
        RectF p = places[i];
        int w = Math.round(p.width() * zoom), h = Math.round(p.height() * zoom);
        PdfPages.Piece whole = base(i);
        if (w <= whole.width * 1.02f) return null;
        float l = p.left * zoom - x + left(), t = p.top * zoom - y + top();
        int fromX = (int) Math.max(0, Math.floor(-l)), fromY = (int) Math.max(0, Math.floor(-t));
        int toX = (int) Math.min(w, Math.ceil(getWidth() - l)), toY = (int) Math.min(h, Math.ceil(getHeight() - t));
        if (toX <= fromX || toY <= fromY) return null;
        return new PdfPages.Piece(i, w, h, fromX, fromY, toX - fromX, toY - fromY);
    }

    /** A page was drawn. */
    void drawn() {
        for (int i = first(); i < places.length && places[i].top * zoom < y + getHeight(); i++) {
            PdfPages.Piece p = piece(i);
            if (p != null && pages.get(p) != null) sharp.put(i, p);
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        for (int i = first(); i < places.length; i++) {
            RectF p = places[i];
            float l = p.left * zoom - x + left(), t = p.top * zoom - y + top(), w = p.width() * zoom, h = p.height() * zoom;
            if (t > getHeight()) break;
            fill.setColor(paper());
            c.drawRect(l, t, l + w, t + h, fill);
            PdfPages.Piece whole = base(i);
            Bitmap b = pages.get(whole);
            if (b != null) {
                box.set(l, t, l + w, t + h);
                c.drawBitmap(b, null, box, picture);
            } else {
                String s = pages.failed(whole) ? "Page " + (i + 1) + " is damaged" : "Page " + (i + 1);
                Paint ink = Type.BODY.paint(getContext(), tint == Tint.DARK ? 0xFFE0E0E0 : 0xFF404040);
                c.drawText(s, l + (w - ink.measureText(s)) / 2, Math.min(t + h / 2, Math.max(t + k.dp(40), getHeight() / 2f)), ink);
            }
            PdfPages.Piece s = sharp.get(i);
            Bitmap d = s == null ? null : pages.get(s);
            if (d == null) continue;
            float f = w / s.width;
            box.set(l + s.left * f, t + s.top * f, l + (s.left + s.w) * f, t + (s.top + s.h) * f);
            c.drawBitmap(d, null, box, picture);
        }
        bars(c);
    }

    // The controller.

    @Override
    public String hint() {
        return zoom > 1.05f ? "Normal size" : "Larger";
    }

    @Override
    public boolean press(Press p) {
        if (p.second) return false;
        switch (p.key) {
            case A:
                if (!p.again) doubleTap(getWidth() / 2f, getHeight() / 2f);
                return true;
            case LEFT:
            case RIGHT:
                if (mostX() > 1) return step(p.key);
                int to = page() + (p.key == Press.Key.LEFT ? -1 : fit == Fit.TWO && page() > 0 ? 2 : 1);
                if (to < 0 || to >= places.length) return false;
                go(to, true);
                return true;
            case UP:
            case DOWN:
                if (fit == Fit.WIDTH || zoom > 1.05f) return step(p.key);
                int next = page() + (p.key == Press.Key.UP ? -1 : fit == Fit.TWO && page() > 0 ? 2 : 1);
                if (next < 0 || next >= places.length) return false;
                go(next, true);
                return true;
            default:
                return false;
        }
    }
}
