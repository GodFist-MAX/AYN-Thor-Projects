package dev.thorfiles.scan.screens;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;

import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Texts;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * How the parts make up a whole: a ring with the numbers in its middle, or a flat bar where there is no room for one. New
 * numbers glide in, because they come all the time while something is counted.
 */
final class Ring extends Drawn {
    private static final float TURN = 360, TOP = -90;
    /** In degrees: between two parts, and less than this isn't drawn. */
    private static final float GAP = 1.4f, LEAST = 0.5f;
    private static final float GLIDE = 140, CLOSE = 0.0004f;

    private final boolean flat;
    private final Consumer<Part> touched;
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Words name, big, small;
    private final Map<Object, Float> shown = new HashMap<>();
    private List<Part> parts = Collections.emptyList();
    private double whole;
    private String all = "", of = "";
    private Object lit;
    private long last;

    /** "touched" gets the part under a finger, or null next to them. */
    Ring(Kit k, boolean flat, Consumer<Part> touched) {
        super(k, flat ? 8 : 24);
        this.flat = flat;
        this.touched = touched;
        arc.setStyle(Paint.Style.STROKE);
        name = new Words(Type.LABEL.paint(k.context, 0), 2, true);
        big = new Words(Type.HUGE.paint(k.context, 0), 1, false);
        small = new Words(Type.NOTE.paint(k.context, 0), 2, false);
    }

    boolean isFlat() {
        return flat;
    }

    /** What the full circle stands for, and the words in the middle as long as no part is lit. */
    void set(List<Part> now, double whole, String all, String of) {
        parts = now;
        double sum = 0;
        for (Part p : now) sum += p.bytes;
        this.whole = Math.max(1, Math.max(whole, sum));
        this.all = all;
        this.of = of;
        shown.keySet().removeIf(id -> part(id) == null);
        StringBuilder says = new StringBuilder(all + " " + of);
        for (Part p : now) says.append(", ").append(p.name).append(' ').append(Texts.size(p.bytes));
        setContentDescription(says);
        words();
    }

    /** One part stands out, and the middle tells about it. Null for none. */
    void light(Object id) {
        if (Objects.equals(id, lit)) return;
        lit = id;
        words();
    }

    private Part part(Object id) {
        for (Part p : parts) if (p.id.equals(id)) return p;
        return null;
    }

    private void words() {
        Part p = lit == null ? null : part(lit);
        name.set(p == null ? "" : p.name);
        big.set(p == null ? all : Texts.size(p.bytes));
        small.set(p == null ? of : percent(p.bytes / whole));
        invalidate();
    }

    static String percent(double part) {
        double p = part * 100;
        return p > 0 && p < 0.1 ? "less than 0.1 %" : p < 10 ? Math.round(p * 10) / 10.0 + " %" : Math.round(p) + " %";
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = resolveSize(k.dp(260), w);
        setMeasuredDimension(width, resolveSize(flat ? k.dp(28) : width, h));
    }

    /** Brings what shows closer to what is. */
    private void glide() {
        long now = SystemClock.uptimeMillis();
        float step = last == 0 ? 1 : 1 - (float) Math.exp((last - now) / GLIDE);
        last = now;
        boolean goes = false;
        for (Part p : parts) {
            float goal = (float) (p.bytes / whole), is = shown.getOrDefault(p.id, 0f), next = is + (goal - is) * step;
            boolean there = Math.abs(goal - next) < CLOSE;
            shown.put(p.id, there ? goal : next);
            goes |= !there;
        }
        if (goes) postInvalidateOnAnimation();
        else last = now - 16;
    }

    @Override
    protected void onDraw(Canvas c) {
        glide();
        if (flat) drawBar(c);
        else drawRing(c);
    }

    private float size() {
        return Math.min(Math.min(getWidth(), getHeight()), k.dp(380));
    }

    private float thick() {
        return Math.min(k.dp(44), size() * 0.14f);
    }

    private void drawRing(Canvas c) {
        float thick = thick(), more = thick * 0.16f, r = (size() - thick) / 2 - more, x = getWidth() / 2f, y = getHeight() / 2f;
        oval.set(x - r, y - r, x + r, y + r);
        arc.setStrokeWidth(thick);
        arc.setColor(look.press);
        c.drawCircle(x, y, r, arc);
        float at = 0;
        for (Part p : parts) {
            float turn = shown.get(p.id) * TURN;
            if (p.color != 0 && turn > LEAST) {
                boolean on = p.id.equals(lit);
                float gap = turn > 3 * GAP ? GAP : 0;
                arc.setColor(p.color);
                arc.setStrokeWidth(on ? thick + 2 * more : thick);
                c.drawArc(oval, TOP + at + gap / 2, turn - gap, false, arc);
            }
            at += turn;
        }
        int room = (int) (2 * (r - thick / 2 - k.dp(14)));
        name.fit((int) (room * 0.8f));
        big.fit(room);
        small.fit((int) (room * 0.8f));
        float top = y - (name.height() + big.height() + small.height()) / 2, left = x - room / 2f;
        name.draw(c, left, top, room, true, look.text);
        big.draw(c, left, top + name.height(), room, true, look.text);
        small.draw(c, left, top + name.height() + big.height(), room, true, look.dim);
    }

    private void drawBar(Canvas c) {
        float w = getWidth(), h = getHeight(), in = h * 0.16f, r = k.dp(4), gap = k.dp(1.5), x = 0;
        box(c, 0, in, w, h - in, r, look.press);
        for (Part p : parts) {
            float wide = shown.get(p.id) * w;
            if (p.color != 0 && wide > k.dp(1)) {
                float top = p.id.equals(lit) ? 0 : in;
                box(c, x, top, x + Math.max(k.dp(1), wide - gap), h - top, Math.min(r, wide / 2), p.color);
            }
            x += wide;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int what = e.getActionMasked();
        if (what == MotionEvent.ACTION_DOWN || what == MotionEvent.ACTION_MOVE) touched.accept(at(e.getX(), e.getY()));
        return what == MotionEvent.ACTION_DOWN || what == MotionEvent.ACTION_MOVE || what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL;
    }

    private Part at(float x, float y) {
        double part = x / getWidth();
        if (!flat) {
            float dx = x - getWidth() / 2f, dy = y - getHeight() / 2f, far = (float) Math.hypot(dx, dy), out = size() / 2;
            if (far > out + k.dp(8) || far < out - thick() - k.dp(16)) return null;
            part = ((Math.toDegrees(Math.atan2(dy, dx)) - TOP) / TURN + 1) % 1;
        }
        for (Part p : parts) {
            part -= p.bytes / whole;
            if (part < 0) return p;
        }
        return null;
    }
}
