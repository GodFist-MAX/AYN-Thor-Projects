package dev.thorfiles.view;

import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import dev.thorfiles.ui.Chips;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Kit;

import java.util.ArrayList;
import java.util.Collections;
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
    private Chips chips;
    private String now;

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
        chips = k.chips(false, on -> turn(on.iterator().next()));
        for (Tab t : tabs) chips.add(t.id, t.label, t.icon, t.id.equals(now));
        if (tabs.size() > 1) head.addView(k.pad(chips, 12, 6), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        fill();
    }

    private Tab find(String id) {
        for (Tab t : all) if (t.id.equals(id)) return t;
        return null;
    }

    private void turn(String id) {
        now = id;
        fill();
        turned.accept(id);
    }

    /** Shows this one, if it is there. */
    public void turnTo(String id) {
        if (shows(id) || find(id) == null) return;
        chips.set(Collections.singleton(id));
        turn(id);
    }

    /** The next one, and from the last one to the first. */
    public void turn() {
        if (all.size() < 2) return;
        Tab t = all.get((all.indexOf(find(now)) + 1) % all.size());
        chips.set(Collections.singleton(t.id));
        turn(t.id);
    }

    /** Builds the one that shows anew. */
    public void fill() {
        Tab t = find(now);
        if (t == null) body.removeAllViews();
        else Kit.fill(body, t.make.apply(k));
    }

    /** The one that shows, or null if there is none. */
    public String now() {
        return now;
    }

    public boolean shows(String id) {
        return id.equals(now);
    }
}
