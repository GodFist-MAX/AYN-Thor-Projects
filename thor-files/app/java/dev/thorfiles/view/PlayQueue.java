package dev.thorfiles.view;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** What plays and what comes next, in order or shuffled. Belongs to one thread. */
public final class PlayQueue<T> {
    public enum Repeat { OFF, ALL, ONE }

    private final List<T> items = new ArrayList<>();
    /** The places in items in the order in which they play. */
    private final List<Integer> order = new ArrayList<>();
    private int at = -1;
    private boolean shuffle;
    private Repeat repeat = Repeat.OFF;
    private final Random random;

    public PlayQueue() {
        this(new Random());
    }

    PlayQueue(Random random) {
        this.random = random;
    }

    public void set(List<? extends T> all, int start) {
        items.clear();
        items.addAll(all);
        at = items.isEmpty() ? -1 : Math.max(0, Math.min(start, items.size() - 1));
        arrange();
    }

    /** Order of the user, not the shuffled one. */
    public List<T> items() {
        return Collections.unmodifiableList(items);
    }

    public int size() {
        return items.size();
    }

    /** The place of the current one in {@link #items}; -1 if the queue is empty. */
    public int index() {
        return at;
    }

    public T current() {
        return at < 0 ? null : items.get(at);
    }

    public boolean shuffle() {
        return shuffle;
    }

    public Repeat repeat() {
        return repeat;
    }

    public void setRepeat(Repeat r) {
        repeat = r;
    }

    public void setShuffle(boolean on) {
        if (on == shuffle) return;
        shuffle = on;
        arrange();
    }

    private void arrange() {
        order.clear();
        for (int i = 0; i < items.size(); i++) order.add(i);
        if (!shuffle || items.size() < 2) return;
        Collections.shuffle(order, random);
        // What plays now is the first, so that everything else is still to come.
        order.remove((Integer) at);
        order.add(0, at);
    }

    public void jump(int index) {
        if (index >= 0 && index < items.size()) at = index;
    }

    /**
     * Goes to the next one and gives it. ended: the current one came to its end by itself, so that one that is repeated
     * starts again. Null when nothing is left; then the current one stays.
     */
    public T next(boolean ended) {
        if (at < 0) return null;
        if (ended && repeat == Repeat.ONE) return current();
        int p = order.indexOf(at) + 1;
        if (p == order.size()) {
            if (repeat == Repeat.OFF) return null;
            if (shuffle && items.size() > 1) {
                int last = at;
                Collections.shuffle(order, random);
                if (order.get(0) == last) Collections.swap(order, 0, 1 + random.nextInt(order.size() - 1));
            }
            p = 0;
        }
        at = order.get(p);
        return current();
    }

    public boolean hasNext() {
        return at >= 0 && (repeat != Repeat.OFF || order.indexOf(at) + 1 < order.size());
    }

    /** Goes back by one; null at the first. */
    public T previous() {
        if (at < 0) return null;
        int p = order.indexOf(at) - 1;
        if (p < 0) {
            if (repeat == Repeat.OFF) return null;
            p = order.size() - 1;
        }
        at = order.get(p);
        return current();
    }

    /** What plays after the current one, at most so many, as places in {@link #items}. */
    public List<Integer> coming(int most) {
        List<Integer> out = new ArrayList<>();
        if (at < 0) return out;
        for (int p = order.indexOf(at) + 1; p < order.size() && out.size() < most; p++) out.add(order.get(p));
        return out;
    }

    /** At the end, or right behind the current one. */
    public void add(T item, boolean next) {
        int i = next && at >= 0 ? at + 1 : items.size();
        items.add(i, item);
        for (int k = 0; k < order.size(); k++) if (order.get(k) >= i) order.set(k, order.get(k) + 1);
        int p = at < 0 ? 0 : next ? order.indexOf(at) + 1 : shuffle ? order.indexOf(at) + 1 + random.nextInt(order.size() - order.indexOf(at)) : order.size();
        order.add(p, i);
        if (at < 0) at = 0;
    }

    /** Takes one out. Gives true if it was the current one; then the next one is current, if there is any. */
    public boolean remove(int index) {
        if (index < 0 || index >= items.size()) return false;
        boolean current = index == at;
        int p = order.indexOf(index);
        items.remove(index);
        order.remove(p);
        for (int k = 0; k < order.size(); k++) if (order.get(k) > index) order.set(k, order.get(k) - 1);
        if (current) at = order.isEmpty() ? -1 : order.get(Math.min(p, order.size() - 1));
        else if (index < at) at--;
        return current;
    }

    public void move(int from, int to) {
        if (from < 0 || to < 0 || from >= items.size() || to >= items.size() || from == to) return;
        items.add(to, items.remove(from));
        if (shuffle) {
            for (int k = 0; k < order.size(); k++) order.set(k, moved(order.get(k), from, to));
            at = moved(at, from, to);
        } else {
            at = moved(at, from, to);
            arrange();
        }
    }

    private static int moved(int i, int from, int to) {
        if (i == from) return to;
        if (from < i && i <= to) return i - 1;
        return to <= i && i < from ? i + 1 : i;
    }
}
