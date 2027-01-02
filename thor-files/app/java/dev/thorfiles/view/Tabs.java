package dev.thorfiles.view;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Stage;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** Several lists in one place, with a button for each of them above. */
public final class Tabs {
    public static final class Tab {
        final String id, label;
        final Icon icon;
        final Function<Kit, View> make;

        public Tab(String id, String label, Icon icon, Function<Kit, View> make) {
            this.id = id;
            this.label = label;
            this.icon = icon;
            this.make = make;
        }
    }

    final LinearLayout view;
    private final Kit k;
    private final FrameLayout head, body;
    private final Consumer<String> turned;
    private List<Tab> all = new ArrayList<>();
    private Heads heads;
    private String now;
    /** The one whose view is in the body. */
    private String filled;

    /** turned: the user picked another one. It is built before that. */
    Tabs(Kit k, Consumer<String> turned) {
        this.k = k;
        this.turned = turned;
        head = new FrameLayout(k.context);
        body = new FrameLayout(k.context);
        view = k.column(head, k.growDown(body));
    }

    /** wanted: the one to show if it is there. Otherwise it stays with the one that shows now, or takes the first one. */
    public void set(List<Tab> tabs, String wanted) {
        all = tabs;
        if (find(wanted) != null) now = wanted;
        else if (find(now) == null) now = tabs.isEmpty() ? null : tabs.get(0).id;
        head.removeAllViews();
        heads = new Heads();
        if (tabs.size() > 1) head.addView(k.pad(heads, 12, 6), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fill();
    }

    private Tab find(String id) {
        for (Tab t : all) if (t.id.equals(id)) return t;
        return null;
    }

    private void turn(String id) {
        now = id;
        heads.show();
        fill();
        turned.accept(id);
    }

    /** Shows this one, if it is there. */
    public void turnTo(String id) {
        if (shows(id) || find(id) == null) return;
        turn(id);
    }

    /** The next one, and from the last one to the first. */
    public void turn() {
        if (all.size() < 2) return;
        turn(all.get((all.indexOf(find(now)) + 1) % all.size()).id);
    }

    /** Brings the focus to the one that shows. */
    void focus() {
        Stage s = Stage.of(body);
        View v = Stage.firstIn(body);
        if (s != null && v != null) s.focus(v);
    }

    /** Builds the one that shows anew. It stays where it was scrolled to, and the focus stays on the same line. */
    public void fill() {
        Tab t = find(now);
        View old = body.getChildAt(0);
        boolean same = old != null && t != null && t.id.equals(filled);
        filled = now;
        if (t == null) {
            body.removeAllViews();
            return;
        }
        Stage stage = Stage.of(body);
        int[] focus = same && stage != null ? stage.focusIn(body) : null;
        View v = t.make.apply(k);
        Kit.fill(body, v);
        if (focus != null) stage.focusAt(body, focus, false);
        if (!same || !(v instanceof ScrollView) || old.getScrollY() == 0) return;
        int at = old.getScrollY();
        v.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View changed, int l, int top, int r, int b, int wasL, int wasT, int wasR, int wasB) {
                v.removeOnLayoutChangeListener(this);
                v.scrollTo(0, at);
            }
        });
    }

    /** The one that shows, or null if there is none. */
    public String now() {
        return now;
    }

    public boolean shows(String id) {
        return id.equals(now);
    }

    /**
     * The buttons for the lists. They always stay in one line, because a second one would take its height from the list.
     * Where not all names have room, only the button of the list that shows has its name on it.
     */
    private final class Heads extends ViewGroup {
        private final int gap = k.dp(8), least = k.dp(44), usual = k.dp(54);
        private final Btn[] buttons = new Btn[all.size()];
        /** How wide each one is with its name. */
        private final int[] wide = new int[buttons.length];
        private final boolean[] named = new boolean[buttons.length];

        Heads() {
            super(k.context);
            for (int i = 0; i < buttons.length; i++) {
                Tab t = all.get(i);
                buttons[i] = k.button(t.icon, t.label, () -> turn(t.id));
                buttons[i].measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
                wide[i] = buttons[i].getMeasuredWidth();
                named[i] = true;
                addView(buttons[i]);
            }
            show();
        }

        /** Another list shows. */
        void show() {
            for (int i = 0; i < buttons.length; i++) buttons[i].on(shows(all.get(i).id));
            requestLayout();
        }

        private void name(int i, boolean shows) {
            if (named[i] == shows) return;
            named[i] = shows;
            String label = (String) buttons[i].getContentDescription();
            buttons[i].label(shows ? label : "");
            // The line with the buttons and a screen reader still say it.
            buttons[i].setContentDescription(label);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int n = buttons.length, room = MeasureSpec.getSize(w) - getPaddingLeft() - getPaddingRight() - (n - 1) * gap, names = 0, on = 0, high = 0;
            for (int i = 0; i < n; i++) {
                names += wide[i];
                if (buttons[i].isOn()) on = wide[i];
            }
            boolean every = names <= room, one = !every && on + (n - 1) * least <= room;
            int icon = Math.max(least, Math.min(usual, one ? (room - on) / Math.max(1, n - 1) : room / Math.max(1, n)));
            for (int i = 0; i < n; i++) {
                name(i, every || one && buttons[i].isOn());
                buttons[i].measure(MeasureSpec.makeMeasureSpec(named[i] ? wide[i] : icon, MeasureSpec.EXACTLY), MeasureSpec.UNSPECIFIED);
                high = Math.max(high, buttons[i].getMeasuredHeight());
            }
            setMeasuredDimension(MeasureSpec.getSize(w), high + getPaddingTop() + getPaddingBottom());
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int x = getPaddingLeft(), high = b - t - getPaddingTop() - getPaddingBottom();
            for (Btn one : buttons) {
                int top = getPaddingTop() + (high - one.getMeasuredHeight()) / 2;
                one.layout(x, top, x + one.getMeasuredWidth(), top + one.getMeasuredHeight());
                x += one.getMeasuredWidth() + gap;
            }
        }
    }
}
