package dev.crossbeat.music;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * The controller's highlight. Buttons can reach the app through either display's window, and Android drops its own
 * focus after a touch and in windows without keys, so the views keep this one instead. Moving picks the nearest
 * item on that side of the highlighted one.
 */
final class Nav {
    static final int UP = 0, DOWN = 1, LEFT = 2, RIGHT = 3;

    /** A view that can have the highlight. */
    interface Item {
        void navFocus(boolean on);

        /** A, or a tap. */
        void navClick();

        /** A direction the item uses itself, like a row in a list or a step on a slider. */
        default boolean navMove(int dir, int repeat) {
            return false;
        }

        /** Y, or a long press. True when there was something to show. */
        default boolean navOptions() {
            return false;
        }

        /** Where the highlight is inside the view. */
        default void navRect(Rect out) {
            View v = (View) this;
            out.set(0, 0, v.getWidth(), v.getHeight());
        }

        /** The highlight comes from there, in this view's pixels, such as from the row next to a list. */
        default void navEnter(int dir, Rect from) {}
    }

    /** A group that has a say in where moves into it and out of it land. */
    interface Zone {
        /** Whether a move in this direction can come in from outside. */
        default boolean navOpen(int dir) {
            return true;
        }

        /** What a move to this item of the group lands on instead, like the open tab, or null to leave it at that. */
        default Item navIn(Item nearest, int dir) {
            return null;
        }

        /** What a move from this item of the group lands on, like the page under the tabs, or null for the nearest. */
        default Item navOut(Item from, int dir) {
            return null;
        }
    }

    private static final class Scope {
        final ViewGroup root;
        Item focus;

        Scope(ViewGroup root) {
            this.root = root;
        }
    }

    private final ArrayDeque<Scope> scopes = new ArrayDeque<>();
    /** Hidden while the user touches the screen. */
    private boolean shown = true;

    Nav(ViewGroup root) {
        scopes.push(new Scope(root));
    }

    /** Keeps the highlight inside a sheet until {@link #pop}. */
    void push(ViewGroup root, Item first) {
        Scope below = scopes.peek();
        if (below.focus != null) below.focus.navFocus(false);
        scopes.push(new Scope(root));
        if (first != null) focus(first);
    }

    void pop(ViewGroup root) {
        Scope top = scopes.peek();
        if (scopes.size() < 2 || top.root != root) {
            scopes.removeIf(s -> s.root == root && scopes.size() > 1);
            return;
        }
        if (top.focus != null) top.focus.navFocus(false);
        scopes.pop();
        Item back = current();
        if (back != null && shown) back.navFocus(true);
    }

    boolean modal() {
        return scopes.size() > 1;
    }

    /** The highlighted item, or the first one there is when that one is gone. */
    Item current() {
        Scope s = scopes.peek();
        if (s.focus != null && !usable((View) s.focus, s.root)) s.focus = null;
        return s.focus;
    }

    boolean shown() {
        return shown;
    }

    /** Nothing here can have the highlight. */
    boolean empty() {
        return items(scopes.peek().root).isEmpty();
    }

    void focus(Item item) {
        Scope s = scopes.peek();
        if (item == null || !within((View) item, s.root)) return;
        if (s.focus != item && s.focus != null) s.focus.navFocus(false);
        s.focus = item;
        if (shown) item.navFocus(true);
        reveal(item);
    }

    /** The user touched the screen: the highlight goes away until the next button. */
    void touched(Item item) {
        if (item != null && within((View) item, scopes.peek().root)) {
            Scope s = scopes.peek();
            if (s.focus != null && s.focus != item) s.focus.navFocus(false);
            s.focus = item;
        }
        hide();
    }

    void hide() {
        if (!shown) return;
        shown = false;
        Item f = scopes.peek().focus;
        if (f != null) f.navFocus(false);
    }

    /** Brings the highlight back. True when it was hidden or nothing had it, so the button did its work. */
    boolean reveal() {
        Item f = current();
        if (f != null && shown) return false;
        shown = true;
        if (f == null) f = first();
        if (f != null) focus(f);
        return true;
    }

    private Item first() {
        List<Item> all = items(scopes.peek().root);
        return all.isEmpty() ? null : all.get(0);
    }

    boolean move(int dir, int repeat) {
        if (reveal()) return true;
        Item f = current();
        if (f.navMove(dir, repeat)) {
            reveal(f);
            return true;
        }
        Item next = nearest(f, dir);
        // Text above the first item of a page, or under the last one, comes into view before the highlight moves on.
        if ((dir == UP || dir == DOWN) && (next == null || pane(next) != pane(f)) && pane(f) != null && pane(f).step(dir == DOWN)) return true;
        if (next == null) return false;
        Rect from = rect(f);
        focus(next);
        enter(next, dir, from);
        reveal(next);
        return true;
    }

    /** Moves to an item as if coming from that side, so a list picks the row next to where the highlight was. */
    private void enter(Item item, int dir, Rect from) {
        View v = (View) item;
        Rect origin = new Rect(0, 0, v.getWidth(), v.getHeight());
        scopes.peek().root.offsetDescendantRectToMyCoords(v, origin);
        Rect local = new Rect(from);
        local.offset(-origin.left, -origin.top);
        item.navEnter(dir, local);
    }

    void click() {
        if (!reveal()) current().navClick();
    }

    void options() {
        if (!reveal()) current().navOptions();
    }

    private Item nearest(Item from, int dir) {
        ViewGroup root = scopes.peek().root;
        for (ViewParent p = ((View) from).getParent(); p != null && p != root; p = p.getParent()) {
            Item out = p instanceof Zone ? ((Zone) p).navOut(from, dir) : null;
            if (out != null && usable((View) out, root)) return out;
        }
        return nearest(from, dir, root);
    }

    /** The item in this group that is nearest on that side, or null when there is none. */
    Item nearest(Item from, int dir, ViewGroup in) {
        ViewGroup root = scopes.peek().root;
        Pane page = pane(from);
        Rect inside = rect(from), outside = new Rect(inside), r = new Rect();
        if (page != null) hold(outside, page);
        Item best = null;
        long score = Long.MAX_VALUE;
        for (Item i : items(in)) {
            if (i == from || !open(i, from, dir, r)) continue;
            long s = distance(page != null && pane(i) == page ? inside : outside, r, dir);
            if (s < score) {
                score = s;
                best = i;
            }
        }
        if (best == null) return null;
        for (ViewParent p = ((View) best).getParent(); p != null && p != root; p = p.getParent()) {
            if (!(p instanceof Zone) || within((View) from, (ViewGroup) p)) continue;
            Item chosen = ((Zone) p).navIn(best, dir);
            if (chosen != null && usable((View) chosen, root)) best = chosen;
        }
        return best;
    }

    /** Where an item is, or false when a move from there can't get to it. What a page has out of view is only for its own items. */
    private boolean open(Item i, Item from, int dir, Rect out) {
        ViewGroup root = scopes.peek().root;
        place((View) i, root, out);
        Rect window = new Rect();
        for (ViewParent p = ((View) i).getParent(); p != null && p != root; p = p.getParent()) {
            if (within((View) from, (ViewGroup) p)) return true;
            if (p instanceof Zone && !((Zone) p).navOpen(dir)) return false;
            if (!(p instanceof Pane)) continue;
            place((View) p, root, window);
            if (!out.intersect(window)) return false;
        }
        return true;
    }

    /** A view's edges in the root. Android's conversion takes off the view's own scroll too, so it starts from there. */
    private static void place(View v, ViewGroup root, Rect out) {
        out.set(v.getScrollX(), v.getScrollY(), v.getScrollX() + v.getWidth(), v.getScrollY() + v.getHeight());
        root.offsetDescendantRectToMyCoords(v, out);
    }

    /** Moves a rectangle into a view that scrolls. While it still scrolls to the highlight, that is at its edge. */
    private void hold(Rect r, View v) {
        Rect box = new Rect();
        place(v, scopes.peek().root, box);
        int h = Math.min(r.height(), box.height()), top = Math.max(box.top, Math.min(r.top, box.bottom - h));
        r.set(r.left, top, r.right, top + h);
    }

    /** How far b is from a in this direction, or MAX_VALUE when it isn't on that side. Plain arithmetic, tested. */
    static long distance(int al, int at, int ar, int ab, int bl, int bt, int br, int bb, int dir) {
        long along, gap, off;
        switch (dir) {
            case UP: case DOWN: {
                boolean up = dir == UP;
                if (up ? bt >= at || (long) bt + bb >= (long) at + ab : bb <= ab || (long) bt + bb <= (long) at + ab) return Long.MAX_VALUE;
                along = up ? at - bb : bt - ab;
                gap = Math.max(0, Math.max(bl - ar, al - br));
                off = Math.abs((bl + br) - (al + ar)) / 2;
                break;
            }
            default: {
                boolean left = dir == LEFT;
                if (left ? bl >= al || (long) bl + br >= (long) al + ar : br <= ar || (long) bl + br <= (long) al + ar) return Long.MAX_VALUE;
                along = left ? al - br : bl - ar;
                gap = Math.max(0, Math.max(bt - ab, at - bb));
                off = Math.abs((bt + bb) - (at + ab)) / 2;
                // Left and right stay near the line. A corner of the screen isn't to the right of a row far below it.
                if (gap > Math.max(0, along) + 60) return Long.MAX_VALUE;
            }
        }
        // What overlaps it on this axis and not on the other one is on another side of it.
        if (along < 0 && gap > 0) return Long.MAX_VALUE;
        // Something off to the side counts as far away, however close it is.
        return Math.max(0, along) * 10 + gap * 40 + off;
    }

    private static long distance(Rect a, Rect b, int dir) {
        return distance(a.left, a.top, a.right, a.bottom, b.left, b.top, b.right, b.bottom, dir);
    }

    /** Where the highlight is on an item. */
    private Rect rect(Item i) {
        Rect r = new Rect();
        i.navRect(r);
        scopes.peek().root.offsetDescendantRectToMyCoords((View) i, r);
        hold(r, (View) i);
        return r;
    }

    private static List<Item> items(ViewGroup root) {
        List<Item> out = new ArrayList<>();
        collect(root, out);
        return out;
    }

    private static void collect(View v, List<Item> out) {
        if (v.getVisibility() != View.VISIBLE || v.getWidth() == 0 || v.getHeight() == 0) return;
        if (v instanceof Item) {
            if (v.isEnabled()) out.add((Item) v);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collect(g.getChildAt(i), out);
        }
    }

    private static boolean usable(View v, ViewGroup root) {
        if (!v.isEnabled() || !within(v, root)) return false;
        for (View x = v; x != root; x = (View) x.getParent()) if (x.getVisibility() != View.VISIBLE) return false;
        return true;
    }

    /** The page that scrolls with this item, or null. */
    private static Pane pane(Item i) {
        ViewParent p = ((View) i).getParent();
        while (p != null && !(p instanceof Pane)) p = p.getParent();
        return (Pane) p;
    }

    private static boolean within(View v, ViewGroup root) {
        for (ViewParent p = v.getParent(); p != null; p = p.getParent()) if (p == root) return true;
        return false;
    }

    /** Scrolls the page so the highlight is in view with some room around it. */
    private void reveal(Item item) {
        View v = (View) item;
        for (ViewParent p = v.getParent(); p != null && p != scopes.peek().root.getParent(); p = p.getParent()) {
            if (!(p instanceof Pane)) continue;
            Rect r = new Rect();
            item.navRect(r);
            Pane pane = (Pane) p;
            pane.offsetDescendantRectToMyCoords(v, r);
            pane.reveal(r);
        }
    }
}
