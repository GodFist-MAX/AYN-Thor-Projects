package dev.thorfiles.nav;

import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Pick;
import dev.thorfiles.app.Registry;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;

import java.util.LinkedHashMap;
import java.util.Map;

/** What can be done in the pane in use, at the lower edge of the lower display. */
final class ToolBar extends HorizontalScrollView {
    private final Home home;
    private final Map<Action, Btn> buttons = new LinkedHashMap<>();

    ToolBar(Kit k, Home home) {
        super(k.context);
        this.home = home;
        setBackgroundColor(k.look.bar);
        setHorizontalScrollBarEnabled(false);
        setFocusable(false);
        LinearLayout l = k.line();
        k.pad(l, 6, 2);
        l.addView(k.toolButton(Icons.HOME, "Places", () -> ((PaneModel) home.front()).places()));
        for (Action a : Registry.get().actions()) {
            Btn b = k.toolButton(a.icon, a.brief(), () -> start(a));
            buttons.put(a, b);
            l.addView(b);
        }
        l.addView(k.toolButton(Icons.SETTINGS, "Settings", () -> Deck.settings(null)));
        addView(l);
    }

    private Pick pick(Action a) {
        PaneModel p = (PaneModel) home.front();
        return a.items ? p.pick() : p.pickFolder();
    }

    private void start(Action a) {
        Pick p = pick(a);
        if (p != null && a.fits(p)) a.start(p);
    }

    void update() {
        for (Map.Entry<Action, Btn> e : buttons.entrySet()) {
            Pick p = pick(e.getKey());
            e.getValue().setVisibility(p != null && e.getKey().fits(p) ? View.VISIBLE : View.GONE);
        }
    }
}
