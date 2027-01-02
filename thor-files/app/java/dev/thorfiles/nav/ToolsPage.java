package dev.thorfiles.nav;

import android.view.View;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Form;
import dev.thorfiles.app.SettingsPage;
import dev.thorfiles.ui.Flow;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;
import dev.thorfiles.ui.Menu;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Lets the user choose what stands in the tool bar, and in which order. */
public final class ToolsPage implements SettingsPage {
    /** The tool that was moved last. It gets the focus again once the page is built anew. */
    private String moved;

    @Override
    public String id() {
        return "tools";
    }

    @Override
    public String name() {
        return "Tool bar";
    }

    @Override
    public String note() {
        return "Which buttons, in which order";
    }

    @Override
    public Icon icon() {
        return Icons.TOOLS;
    }

    @Override
    public void build(Form f) {
        Map<String, Command> all = ((PaneModel) Deck.front()).home.commands();
        List<String> ids = new ArrayList<>(ToolBar.ids());
        // What this build doesn't have keeps its place, and comes back with the part that brings it.
        List<String> here = new ArrayList<>(ids);
        here.retainAll(all.keySet());
        f.text("A tap on a tool moves it or takes it out.");
        f.view(chosen(f, all, ids, here));
        f.head("More tools");
        for (Command c : all.values()) {
            if (ids.contains(c.id)) continue;
            f.view(f.k.link(c.icon, c.name, null, () -> {
                ids.add(c.id);
                use(f, ids, c.id);
            }).endIcon(Icons.PLUS));
        }
        f.view(f.k.pad(f.k.flow(f.k.button(Icons.UNDO, "Back to the usual tools", () -> use(f, null, null))), 14, 12));
    }

    private View chosen(Form f, Map<String, Command> all, List<String> ids, List<String> here) {
        Kit k = f.k;
        Flow l = k.flow();
        View focus = null;
        for (String id : here) {
            Command c = all.get(id);
            View b = k.toolButton(c.icon, c.brief.get(), () -> menu(f, c, ids, here));
            l.addView(b);
            if (id.equals(moved)) focus = b;
        }
        LinearLayout card = k.card(here.isEmpty() ? k.text(Type.BODY, "Only the menu is left.") : l);
        View again = focus;
        if (again != null) card.post(() -> {
            Stage s = Stage.of(again);
            if (s != null) s.focus(again);
        });
        moved = null;
        return card;
    }

    private void menu(Form f, Command c, List<String> ids, List<String> here) {
        int i = here.indexOf(c.id);
        Menu m = new Menu(c.name).icon(c.icon, 0);
        if (i > 0) m.add(Icons.BACK, "To the left", () -> swap(f, ids, c.id, here.get(i - 1)));
        if (i + 1 < here.size()) m.add(Icons.FORWARD, "To the right", () -> swap(f, ids, c.id, here.get(i + 1)));
        if (i > 1) m.add(Icons.UP, "To the start", () -> {
            ids.remove(c.id);
            ids.add(0, c.id);
            use(f, ids, c.id);
        });
        m.add(Icons.CLOSE, "Take it out", () -> {
            ids.remove(c.id);
            use(f, ids, here.size() < 2 ? null : here.get(i == 0 ? 1 : i - 1));
        });
        m.show();
    }

    private void swap(Form f, List<String> ids, String a, String b) {
        int i = ids.indexOf(a), j = ids.indexOf(b);
        ids.set(i, b);
        ids.set(j, a);
        use(f, ids, a);
    }

    private void use(Form f, List<String> ids, String then) {
        ToolBar.ids(ids);
        moved = then;
        Deck.panesAgain();
        f.again();
    }
}
