package dev.thorfiles.nav;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.text.TextPaint;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Drawn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.PadView;
import dev.thorfiles.ui.Press;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;
import dev.thorfiles.ui.Words;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Where a pane is, part by part. A tap on a part goes there. A tap on the arrow behind it shows the folders in it, and so
 * does a long press. What doesn't fit stands behind the three dots at the start.
 */
final class Crumbs extends Drawn implements PadView {
    interface Taps {
        void go(Spot folder);

        /** Shows the folders in this one, below this place of the view. Next is the one of them that the path goes through. */
        void inside(Spot folder, String next, float x);

        /** Shows the folders above, which have no room here. */
        void above(List<Spot> folders, float x);

        /** The last part: the folder that is open. */
        void here();
    }

    private static final class Part {
        final String name;
        final Spot spot;
        List<Spot> hidden;
        String next;
        float left, right, arrowEnd;

        Part(String name, Spot spot) {
            this.name = name;
            this.spot = spot;
        }
    }

    private final Taps taps;
    private final TextPaint paint;
    private final Words last;
    private final List<Part> all = new ArrayList<>(), shown = new ArrayList<>();
    private int fitted = -1, chosen = -1;
    private boolean active;
    private Part down;
    private boolean onArrow;
    private final Runnable hold = this::held;

    Crumbs(Kit k, Taps taps) {
        super(k, 9);
        this.taps = taps;
        paint = Type.LABEL.paint(k.context, 0);
        last = new Words(Type.LABEL.paint(k.context, 0), 1, true);
    }

    /** Null while the places show. */
    void set(Spot folder) {
        all.clear();
        for (Spot s = folder; s != null; s = Closed.up(s)) all.add(new Part(s.name(), s));
        Collections.reverse(all);
        for (int i = 0; i + 1 < all.size(); i++) all.get(i).next = all.get(i + 1).spot.path;
        if (all.isEmpty()) all.add(new Part("Places", null));
        StringBuilder words = new StringBuilder();
        for (Part p : all) words.append(words.length() == 0 ? "" : ", ").append(p.name);
        setContentDescription(words);
        fitted = -1;
        chosen = -1;
        invalidate();
    }

    /** Whether the pane is the one in use. */
    void active(boolean b) {
        if (active == b) return;
        active = b;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(k.dp(44), h));
    }

    private void fit() {
        int width = getWidth();
        if (fitted == width || width == 0) return;
        fitted = width;
        shown.clear();
        float side = k.dp(7), arrow = k.dp(20), dots = paint.measureText("…") + 2 * side + arrow, used = 0;
        // From the end, because that is where the user is.
        int first = all.size();
        while (first > 0) {
            float need = paint.measureText(all.get(first - 1).name) + 2 * side + (first < all.size() ? arrow : 0);
            if (first < all.size() && used + need + (first > 1 ? dots : 0) > width) break;
            used += need;
            first--;
        }
        float x = 0;
        if (first > 0) {
            Part p = new Part("…", null);
            p.hidden = new ArrayList<>();
            for (Part h : all.subList(0, first)) p.hidden.add(h.spot);
            p.right = dots - arrow;
            p.arrowEnd = x = dots;
            shown.add(p);
        }
        for (int i = first; i < all.size(); i++) {
            Part p = all.get(i);
            boolean end = i == all.size() - 1;
            p.left = x;
            p.right = Math.min(width, x + paint.measureText(p.name) + 2 * side);
            p.arrowEnd = x = end ? p.right : p.right + arrow;
            if (end) {
                last.set(p.name);
                last.fit((int) Math.ceil(p.right - p.left - 2 * side) + 1);
            }
            shown.add(p);
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        fit();
        float mid = getHeight() / 2f, side = k.dp(7), y = mid - (paint.ascent() + paint.descent()) / 2, size = k.dp(15);
        for (Part p : shown) {
            boolean end = p == shown.get(shown.size() - 1);
            if (p == down) {
                float l = onArrow ? p.right : p.left, r = onArrow ? p.arrowEnd : p.right;
                box(c, l, k.dp(5), r, getHeight() - k.dp(5), radius(), look.press);
            }
            if (end) {
                last.draw(c, p.left + side, mid - last.height() / 2, active ? k.accent : look.text);
                continue;
            }
            paint.setColor(look.dim);
            c.drawText(p.name, p.left + side, y, paint);
            Icons.CHEVRON_RIGHT.draw(c, (p.right + p.arrowEnd - size) / 2, mid - size / 2, size, look.dim);
        }
    }

    /** The folder at this place, other than the one that is open, and its rectangle. Null if there is none. */
    Spot spotAt(float x, Rect box) {
        fit();
        for (Part p : shown) {
            if (x < p.left || x >= p.arrowEnd || p.spot == null || p == all.get(all.size() - 1)) continue;
            box.set(Math.round(p.left), k.dp(4), Math.round(p.right), getHeight() - k.dp(4));
            return p.spot;
        }
        return null;
    }

    private void tap(Part p) {
        if (p.hidden != null) taps.above(p.hidden, p.left);
        else if (p == all.get(all.size() - 1)) taps.here();
        else taps.go(p.spot);
    }

    private void inside(Part p) {
        if (p.hidden != null) taps.above(p.hidden, p.left);
        else if (p.spot == null || p == all.get(all.size() - 1)) taps.here();
        else taps.inside(p.spot, p.next, p.left);
    }

    private void held() {
        Part p = down;
        down = null;
        invalidate();
        if (p == null) return;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        inside(p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        fit();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                for (Part p : shown) {
                    // The arrow is small, so the end of the name belongs to it too.
                    if (e.getX() < p.left || e.getX() >= p.arrowEnd) continue;
                    down = p;
                    onArrow = p.arrowEnd > p.right && e.getX() > p.right - k.dp(4);
                }
                if (down != null) postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                invalidate();
                return down != null;
            case MotionEvent.ACTION_MOVE:
                if (down != null && (e.getX() < down.left - k.dp(8) || e.getX() > down.arrowEnd + k.dp(8) || e.getY() < -k.dp(16) || e.getY() > getHeight() + k.dp(16))) end();
                return true;
            case MotionEvent.ACTION_UP:
                Part p = down;
                boolean arrow = onArrow;
                end();
                if (p != null && arrow) inside(p);
                else if (p != null) tap(p);
                return true;
            default:
                end();
                return true;
        }
    }

    private void end() {
        removeCallbacks(hold);
        down = null;
        invalidate();
    }

    // The controller.

    private Part chosen() {
        fit();
        if (shown.isEmpty()) return null;
        if (chosen < 0 || chosen >= shown.size()) chosen = shown.size() - 1;
        return shown.get(chosen);
    }

    @Override
    public void enter(Press.Key way, Rect from) {
        fit();
        // Back from a menu, it stays at the part that the menu was for.
        if (way != null) chosen = way == Press.Key.RIGHT ? 0 : shown.size() - 1;
    }

    void toEnd() {
        chosen = -1;
    }

    @Override
    public boolean ring(Rect out) {
        Part p = chosen();
        if (p == null) return false;
        out.set(Math.round(p.left), k.dp(3), Math.round(p.right), getHeight() - k.dp(3));
        return true;
    }

    @Override
    public String hint() {
        Part p = chosen();
        return p == null ? null : p.hidden != null ? "Folders above" : p.spot == null ? "To the places" : p == all.get(all.size() - 1) ? "Folder menu" : "Go there";
    }

    @Override
    public boolean press(Press p) {
        Part now = chosen();
        if (now == null) return false;
        if (p.is(Press.Key.LEFT) || p.is(Press.Key.RIGHT)) {
            int to = chosen + (p.key == Press.Key.LEFT ? -1 : 1);
            if (to < 0 || to >= shown.size()) return p.again;
            Rect before = new Rect();
            ring(before);
            chosen = to;
            Stage.ringMoved(this, before);
            return true;
        }
        if (p.again) return false;
        if (p.is(Press.Key.A)) tap(now);
        else if (p.is(Press.Key.Y)) inside(now);
        else return false;
        return true;
    }
}
