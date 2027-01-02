package dev.thorfiles.ui;

import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Small buttons of which one or several are on, for filters. */
public final class Chips extends FrameLayout {
    private final Kit k;
    private final boolean several;
    private final Consumer<Set<String>> changed;
    private final Flow flow;
    private final List<String> ids = new ArrayList<>();
    private final Set<String> on = new LinkedHashSet<>();

    Chips(Kit k, boolean several, Consumer<Set<String>> changed) {
        super(k.context);
        this.k = k;
        this.several = several;
        this.changed = changed;
        flow = new Flow(k.context, k.dp(8), false);
        addView(flow, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    public Chips add(String id, String label, Icon icon, boolean isOn) {
        ids.add(id);
        if (isOn) on.add(id);
        Btn b = k.button(icon, label, () -> press(id));
        b.on(isOn);
        flow.addView(b);
        return this;
    }

    private void press(String id) {
        if (several) {
            if (!on.remove(id)) on.add(id);
        } else {
            on.clear();
            on.add(id);
        }
        show();
        changed.accept(on());
    }

    private void show() {
        for (int i = 0; i < ids.size(); i++) ((Btn) flow.getChildAt(i)).on(on.contains(ids.get(i)));
    }

    public void set(Set<String> ids) {
        on.clear();
        on.addAll(ids);
        show();
    }

    public Set<String> on() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(on));
    }
}
