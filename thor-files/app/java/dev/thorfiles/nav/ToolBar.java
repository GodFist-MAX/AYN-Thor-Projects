package dev.thorfiles.nav;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.ui.Belt;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What can be done in the pane in use. The bar lies beside that pane or even on the other display, so it takes its color
 * and says which one it is. Each tool keeps its place, also while it can't be used, so that the hand finds it without
 * looking. The user chooses them.
 */
final class ToolBar extends LinearLayout {
    private static final String TOOLS = "tools";
    private static final List<String> NORMAL = Arrays.asList("ops.copy", "ops.move", "ops.trash", "ops.rename", "ops.new-folder", "ops.undo",
            "ops.search", "core.view", "core.swap", "core.screens", "core.settings");

    private final List<Command> tools = new ArrayList<>();
    private final List<Btn> buttons = new ArrayList<>();
    private final Kit k;
    private final Home home;
    /** Says for which pane the tools are, one for the first and one for the second. Empty while only one pane can be seen. */
    private final Btn[] panes;
    private final Btn menu;
    private final View edge;
    private final LinearLayout line;
    private final Belt belt;
    private boolean narrow;

    ToolBar(Kit k, Home home, boolean bothPanes) {
        super(k.context);
        this.k = k;
        this.home = home;
        setBackgroundColor(k.look.bar);
        edge = new View(k.context);
        edge.setLayoutParams(new LayoutParams(LayoutParams.MATCH_PARENT, k.dp(2)));
        panes = bothPanes ? new Btn[] {paneButton(false), paneButton(true)} : new Btn[0];
        for (Btn b : panes) addView(b);
        if (bothPanes) addView(rule());
        line = k.pad(k.line(), 4, 1);
        Map<String, Command> all = home.commands();
        for (String id : ids()) {
            Command c = all.get(id);
            if (c == null) continue;
            Btn b = k.toolButton(c.icon, c.brief.get(), c.run);
            b.setOnLongClickListener(v -> {
                Deck.settings("tools");
                return true;
            });
            tools.add(c);
            buttons.add(b);
            line.addView(b);
        }
        belt = k.belt(line, k.look.bar);
        addView(belt, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        addView(rule());
        menu = k.toolButton(Icons.MORE, "Menu", home::menuHere);
        addView(menu);
    }

    /** Where not all tools have room, each of them gives a little, so that as many as possible can be seen. */
    @Override
    protected void onMeasure(int w, int h) {
        int wide = line.getPaddingLeft() + line.getPaddingRight() + menu.width(false) + k.dp(2);
        for (Btn b : buttons) wide += b.width(false);
        for (Btn b : panes) if (b.getVisibility() == VISIBLE) wide += b.width(false) + k.dp(8);
        boolean now = wide > MeasureSpec.getSize(w);
        if (now != narrow) {
            narrow = now;
            menu.narrow(now);
            for (Btn b : buttons) b.narrow(now);
            for (Btn b : panes) b.narrow(now);
            line.forceLayout();
            belt.forceLayout();
        }
        super.onMeasure(w, h);
    }

    private Btn paneButton(boolean second) {
        boolean both = Deck.onBoth();
        String name = both ? second ? "Lower" : "Upper" : second ? "Right" : "Left";
        Icon icon = both ? second ? Icons.DECK_BOTTOM : Icons.DECK_TOP : second ? Icons.PANE_RIGHT : Icons.PANE_LEFT;
        Btn b = k.pane(second).toolButton(icon, name, home::otherPane).on(true);
        LayoutParams p = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        p.setMargins(k.dp(4), k.dp(1), k.dp(4), k.dp(1));
        b.setLayoutParams(p);
        b.setContentDescription("Other pane");
        b.setStateDescription("The tools are for the " + name.toLowerCase(Locale.ROOT) + " pane");
        return b;
    }

    private View rule() {
        View line = new View(k.context);
        line.setBackgroundColor(k.look.line);
        LayoutParams p = new LayoutParams(k.dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
        p.setMargins(0, k.dp(9), 0, k.dp(9));
        line.setLayoutParams(p);
        return line;
    }

    /** A line in the color of the pane, for the upper edge of everything that stands beside the tools. */
    View edge() {
        return edge;
    }

    static Prefs prefs() {
        return Prefs.of("panes");
    }

    /** The tools in the order of the user. */
    static List<String> ids() {
        String s = prefs().text(TOOLS, null);
        return s == null ? NORMAL : s.isEmpty() ? new ArrayList<>() : Arrays.asList(s.split(" "));
    }

    /** Null for the ones that the app comes with. */
    static void ids(List<String> ids) {
        if (ids == null) prefs().remove(TOOLS);
        else prefs().put(TOOLS, String.join(" ", ids));
    }

    /** For the controller. */
    View first() {
        for (Btn b : buttons) if (b.isEnabled()) return b;
        return getChildAt(getChildCount() - 1);
    }

    void update() {
        boolean second = !home.forTools().first;
        for (int i = 0; i < panes.length; i++) panes[i].setVisibility(i == 1 == second ? VISIBLE : GONE);
        int color = k.pane(second).accent;
        menu.iconInk(color);
        for (Btn b : buttons) b.iconInk(color);
        edge.setBackgroundColor(color);
        for (int i = 0; i < tools.size(); i++) {
            boolean can = tools.get(i).can.getAsBoolean();
            if (buttons.get(i).isEnabled() != can) buttons.get(i).enabled(can);
            String now = tools.get(i).brief.get();
            if (!now.contentEquals(buttons.get(i).getContentDescription())) buttons.get(i).label(now);
        }
    }
}
