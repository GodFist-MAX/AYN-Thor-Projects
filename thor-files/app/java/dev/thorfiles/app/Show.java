package dev.thorfiles.app;

import android.os.PowerManager;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Stages;
import dev.thorfiles.ui.Work;

import java.util.ArrayList;
import java.util.List;

/**
 * What shows where. The screens lie above each other, the panes at the very bottom. Each one has a container on every
 * display that it uses. When a display comes or goes, all of them are put up again.
 */
final class Show {
    /** How long the first display waits for the second one, and how long it may be away before it counts as gone. */
    private static final long COMING = 1500, GOING = 350;

    static final class Entry {
        final Screen screen;
        /** Whoever can make the screen again, such as "open view.image" or "tool ops.trash". Null for nobody. */
        String maker;
        /** What is held while the screen is open. */
        FileSource held;
        /** The display that was in use when it opened. That is where it lies if it uses only one, and where the user comes back to. */
        private final boolean top;
        private FrameLayout first, second;
        private View focusFirst, focusSecond;
        private boolean full, keepOn, covered, attached;
        /** What the screen knows about which of its containers can be seen: 1 for the first, 2 for the second. -1 for nothing yet. */
        private int seen;
        private int[] wayFirst, waySecond;

        Entry(Screen screen, boolean top) {
            this.screen = screen;
            this.top = top;
        }

        private void put() {
            take();
            if (stages.isEmpty()) return;
            boolean both = stages.size() > 1 && screen.both();
            first = container(both || stages.get(0).top == top || stages.size() < 2 ? stages.get(0) : stages.get(1));
            second = both ? container(stages.get(1)) : null;
            attached = true;
            seen = -1;
            screen.attach(first, second);
        }

        private static FrameLayout container(Stage s) {
            FrameLayout f = new FrameLayout(s.getContext());
            s.body().addView(f, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return f;
        }

        private void take() {
            if (!attached) return;
            attached = false;
            screen.detach();
            remove(first);
            remove(second);
            first = second = null;
        }

        private static void remove(FrameLayout f) {
            if (f == null) return;
            f.removeAllViews();
            if (f.getParent() != null) ((ViewGroup) f.getParent()).removeView(f);
        }

        boolean on(Stage s) {
            return attached && (first.getParent() == s.body() || second != null && second.getParent() == s.body());
        }

        void again() {
            if (!attached) return;
            keepFocus();
            screen.detach();
            first.removeAllViews();
            if (second != null) second.removeAllViews();
            seen = -1;
            screen.attach(first, second);
            giveFocus();
            refresh();
        }

        /** The same views come again in a moment, and the focus has to be where it was. */
        void keepFocus() {
            wayFirst = way(first);
            waySecond = way(second);
        }

        private static int[] way(FrameLayout f) {
            Stage s = f == null ? null : Stage.of(f);
            return s == null ? null : s.focusIn(f);
        }

        void giveFocus() {
            // The panes know by themselves where the user is.
            if (this == STACK.get(0)) return;
            if (first != null) Stage.of(first).focusAt(first, wayFirst);
            if (second != null) Stage.of(second).focusAt(second, waySecond);
        }

        /** What had the focus on this display when it opened. Null if that is gone, or if something else lies over it. */
        private View before(Stage s) {
            View v = !stages.contains(s) ? null : s == stages.get(0) ? focusFirst : focusSecond;
            return v != null && v.isAttachedToWindow() && s.front() == null ? v : null;
        }

        void full(boolean on) {
            if (full == on) return;
            full = on;
            refresh();
        }

        void keepOn(boolean on) {
            if (keepOn == on) return;
            keepOn = on;
            refresh();
        }
    }

    private static final List<Entry> STACK = new ArrayList<>();
    private static final List<DeckActivity> STARTED = new ArrayList<>();
    private static final List<DeckActivity> THERE = new ArrayList<>();
    private static final Runnable LATER = Show::arrange;
    /** The displays that the screens are on now, the top one first. */
    private static List<Stage> stages = new ArrayList<>();
    private static boolean gateUp, gateOn, screenshots;

    private Show() {
    }

    // The activities.

    static void there(DeckActivity a) {
        THERE.add(a);
    }

    static void gone(DeckActivity a) {
        THERE.remove(a);
        stopped(a);
        if (stages.contains(a.stage())) arrange(displays());
    }

    static List<DeckActivity> activities() {
        return new ArrayList<>(THERE);
    }

    static boolean shows() {
        return !STARTED.isEmpty();
    }

    /** Coming: the other display will follow in a moment. */
    static void started(DeckActivity a, boolean coming) {
        boolean first = STARTED.isEmpty();
        if (!STARTED.contains(a)) STARTED.add(a);
        Stages.in(a.stage());
        gate();
        Work.never(LATER);
        if (coming || STARTED.size() < stages.size()) Work.later(COMING, LATER);
        else arrange();
        if (first) for (Life l : Registry.get().lives) l.front();
    }

    static void stopped(DeckActivity a) {
        if (!STARTED.remove(a)) return;
        Stages.out(a.stage());
        Work.never(LATER);
        // When the device goes to sleep, both stop shortly after each other. Nothing moves then.
        if (!STARTED.isEmpty()) Work.later(GOING, LATER);
        else for (Life l : Registry.get().lives) l.back();
    }

    /** The stage of an activity was made anew. */
    static void replaced(Stage old, DeckActivity a) {
        Stages.out(old);
        if (STARTED.contains(a)) Stages.in(a.stage());
        arrange(displays());
    }

    private static List<Stage> displays() {
        List<Stage> now = new ArrayList<>();
        for (DeckActivity a : STARTED) now.add(a.stage());
        now.sort((a, b) -> Boolean.compare(b.top, a.top));
        // Two on one display lie over each other, and only the newer one can be seen.
        if (now.size() > 1 && now.get(0).top == now.get(1).top) now = new ArrayList<>(now.subList(0, 1));
        return now;
    }

    private static void arrange() {
        List<Stage> now = displays();
        if (!now.isEmpty() && !now.get(0).getContext().getSystemService(PowerManager.class).isInteractive()) return;
        if (!now.isEmpty() && !now.equals(stages)) arrange(now);
    }

    private static void arrange(List<Stage> now) {
        for (Entry e : STACK) e.take();
        stages = now;
        for (Entry e : STACK) e.put();
        gate();
        refresh();
        if (!gateUp) Openings.waiting();
    }

    /** All views are built again, for other colors or another text size. */
    static void look() {
        for (Entry e : STACK) e.keepFocus();
        for (DeckActivity a : THERE) a.stage().look();
        arrange(stages);
        for (Entry e : STACK) e.giveFocus();
        if (gateUp) {
            dropGate();
            gate();
        }
    }

    static List<Stage> stages() {
        return stages;
    }

    // The screens.

    static Entry open(Screen s, String maker, FileSource held) {
        Entry e = new Entry(s, Stages.front() == null || Stages.front().top);
        e.maker = maker;
        e.held = held;
        for (Stage st : stages) {
            if (st == stages.get(0)) e.focusFirst = st.focus();
            else e.focusSecond = st.focus();
        }
        s.entry = e;
        STACK.add(e);
        e.put();
        refresh();
        if (STACK.size() > 1) {
            rise(e.first);
            rise(e.second);
        }
        return e;
    }

    private static void rise(View v) {
        if (v == null) return;
        v.setAlpha(0);
        v.setScaleX(0.97f);
        v.setScaleY(0.97f);
        v.animate().alpha(1).scaleX(1).scaleY(1).setDuration(150).start();
    }

    static void close(Screen s) {
        Entry e = s.entry;
        if (e == null) return;
        Stage back = isFront(e) ? Stages.of(e.top) : null;
        s.entry = null;
        STACK.remove(e);
        e.take();
        s.closed();
        if (e.held != null) Sources.release(e.held);
        refresh();
        // Back to where the user was. The display in use comes first, because the focus of the other one says nothing then.
        View there = back == null ? null : e.before(back);
        if (there != null) Stages.use(there);
        else Stages.use(back);
        for (Stage st : stages) {
            View v = st == back ? null : e.before(st);
            if (v != null) st.focus(v);
        }
    }

    /** All that lie above the panes. */
    static void closeAll() {
        for (int i = STACK.size() - 1; i > 0; i--) close(STACK.get(i).screen);
    }

    static List<Entry> stack() {
        return new ArrayList<>(STACK);
    }

    static boolean isFront(Entry e) {
        return !STACK.isEmpty() && STACK.get(STACK.size() - 1) == e;
    }

    /** The screen that can be seen on this display, or null. */
    static Screen on(Stage s) {
        for (int i = STACK.size() - 1; i >= 0; i--) {
            if (STACK.get(i).on(s)) return STACK.get(i).screen;
        }
        return null;
    }

    /** What its screen wants to have the focus at first. */
    static View first(Stage s) {
        for (int i = STACK.size() - 1; i >= 0; i--) {
            Entry e = STACK.get(i);
            if (e.on(s)) return e.screen.first(e.first.getParent() != s.body());
        }
        return null;
    }

    /** The folder or file that the user is at, or null. */
    static Spot where() {
        Screen s = Stages.front() == null ? null : on(Stages.front());
        if (s == null) return null;
        return s == Deck.home() ? Deck.front().spot() : s.spot();
    }

    /** Nothing of this source stays, and nothing of what is inside one of its files. */
    static void locked(String source) {
        Stages.closeIn(source);
        for (Entry e : stack()) {
            Spot s = e.screen.spot();
            if (s != null && s.isIn(source)) close(e.screen);
        }
    }

    /** Looks again at who can be seen, and what that means for the displays. */
    static void refresh() {
        boolean secret = gateUp, awake = false;
        for (Entry e : STACK) {
            boolean first = false, second = false;
            for (Stage s : stages) {
                if (!e.on(s)) continue;
                boolean mine = on(s) == e.screen, one = e.first.getParent() == s.body();
                (one ? e.first : e.second).setVisibility(mine ? View.VISIBLE : View.INVISIBLE);
                if (one) first = mine;
                else second = mine;
            }
            boolean seen = first || second;
            int now = (first ? 1 : 0) | (second ? 2 : 0);
            if (e.attached && e.seen != now) {
                e.seen = now;
                e.screen.seen(first, second);
            }
            if (e.covered == seen && !stages.isEmpty()) {
                e.covered = !seen;
                e.screen.covered(e.covered);
            }
            if (!seen) continue;
            secret |= e.screen.isPrivate();
            awake |= e.keepOn;
        }
        for (Stage s : stages) {
            boolean full = false;
            for (Entry e : STACK) full |= e.full && e.attached && e.first.getParent() == s.body() && on(s) == e.screen;
            s.fullScreen(full);
            s.head().setVisibility(full ? View.GONE : View.VISIBLE);
            s.foot().setVisibility(full ? View.GONE : View.VISIBLE);
        }
        for (DeckActivity a : THERE) window(a, secret && !screenshots, awake);
        Signs.refresh();
        Buttons.refresh();
    }

    private static void window(DeckActivity a, boolean secret, boolean awake) {
        Window w = a.getWindow();
        int want = (secret ? WindowManager.LayoutParams.FLAG_SECURE : 0) | (awake ? WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON : 0);
        int mask = WindowManager.LayoutParams.FLAG_SECURE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if ((w.getAttributes().flags & mask) != want) w.setFlags(want, mask);
        a.inRecents(!secret && !gateOn);
    }

    /** The user wants to be able to take pictures also of private things. */
    static void screenshots(boolean allowed) {
        screenshots = allowed;
        refresh();
    }

    // The lock of the app.

    static boolean gateUp() {
        return gateUp;
    }

    /** Asks the gate whether it is closed, and puts it up or takes it away. */
    static void gate() {
        Gate g = Registry.get().gate;
        boolean up = g != null && g.closed(), on = g != null && g.isOn(), turned = on != gateOn;
        gateOn = on;
        if (up == gateUp && (!up || covers())) {
            if (turned) refresh();
            return;
        }
        if (gateUp) dropGate();
        gateUp = up;
        Stages.locked(up);
        if (up) {
            List<Stage> all = displays();
            if (!all.isEmpty()) {
                for (Stage s : all) s.covered(true);
                g.attach(all.get(0).cover(), all.size() > 1 ? all.get(1).cover() : null);
            }
        }
        refresh();
        if (!up) Openings.waiting();
    }

    private static boolean covers() {
        for (Stage s : displays()) {
            if (s.cover().getChildCount() == 0) return false;
        }
        return true;
    }

    private static void dropGate() {
        Registry.get().gate.detach();
        gateUp = false;
        for (DeckActivity a : THERE) {
            a.stage().cover().removeAllViews();
            a.stage().covered(false);
        }
    }
}
