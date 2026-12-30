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

    /** A group that decides itself which of its items a move into it lands on, like the open tab. */
    interface Zone {
        Item navZone(int dir);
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
        Rect f = rect(from);
        Item best = null;
        long score = Long.MAX_VALUE;
        for (Item i : items(root)) {
            if (i == from) continue;
            long s = distance(f, rect(i), dir);
            if (s < score) {
                score = s;
                best = i;
            }
        }
        if (best == null) return null;
        for (ViewParent p = ((View) best).getParent(); p != null && p != root; p = p.getParent()) {
            if (!(p instanceof Zone) || within((View) from, (ViewGroup) p)) continue;
            Item chosen = ((Zone) p).navZone(dir);
            if (chosen != null && usable((View) chosen, root)) best = chosen;
        }
        return best;
    }

    /** How far b is from a in this direction, or MAX_VALUE when it isn't on that side. Plain arithmetic, tested. */
    static long distance(int al, int at, int ar, int ab, int bl, int bt, int br, int bb, int dir) {
        long along, gap, off;
        switch (dir) {
            case UP: case DOWN: {
                boolean up = dir == UP;
                if (up ? bt >= at || (long) bt + bb >= (long) at + ab : bb <= ab || (long) bt + bb <= (long) at + ab) return Long.MAX_VALUE;
                along = Math.max(0, up ? at - bb : bt - ab);
                gap = Math.max(0, Math.max(bl - ar, al - br));
                off = Math.abs((bl + br) - (al + ar)) / 2;
                break;
            }
            default: {
                boolean left = dir == LEFT;
                if (left ? bl >= al || (long) bl + br >= (long) al + ar : br <= ar || (long) bl + br <= (long) al + ar) return Long.MAX_VALUE;
                along = Math.max(0, left ? al - br : bl - ar);
                gap = Math.max(0, Math.max(bt - ab, at - bb));
                off = Math.abs((bt + bb) - (at + ab)) / 2;
            }
        }
        // Something beside the highlighted item counts as far away, however close it is.
        return along * 10 + gap * 40 + off;
    }

    private static long distance(Rect a, Rect b, int dir) {
        return distance(a.left, a.top, a.right, a.bottom, b.left, b.top, b.right, b.bottom, dir);
    }

    private Rect rect(Item i) {
        Rect r = new Rect();
        i.navRect(r);
        scopes.peek().root.offsetDescendantRectToMyCoords((View) i, r);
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
