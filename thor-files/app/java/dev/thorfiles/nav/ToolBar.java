package dev.thorfiles.nav;

import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import dev.thorfiles.app.Deck;
import dev.thorfiles.app.Prefs;
import dev.thorfiles.ui.Btn;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Kit;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * What can be done in the pane in use. Each tool keeps its place, also while it can't be used, so that the hand finds it
 * without looking. The user chooses them.
 */
final class ToolBar extends LinearLayout {
    private static final String TOOLS = "tools";
    private static final List<String> NORMAL = Arrays.asList("core.places", "ops.copy", "ops.move", "ops.trash", "ops.rename", "ops.new-folder", "ops.undo",
            "ops.search", "core.view", "core.swap", "core.screens", "core.settings");

    private final List<Command> tools = new ArrayList<>();
    private final List<Btn> buttons = new ArrayList<>();
    private final HorizontalScrollView scroll;

    ToolBar(Kit k, Home home) {
        super(k.context);
        setBackgroundColor(k.look.bar);
        LinearLayout l = k.line();
        k.pad(l, 4, 1);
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
            l.addView(b);
        }
        scroll = new HorizontalScrollView(k.context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setEdgeEffectColor(k.accent);
        scroll.addView(l);
        addView(scroll, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        View line = new View(k.context);
        line.setBackgroundColor(k.look.line);
        LayoutParams p = new LayoutParams(k.dp(1), ViewGroup.LayoutParams.MATCH_PARENT);
        p.setMargins(0, k.dp(9), 0, k.dp(9));
        addView(line, p);
        addView(k.toolButton(Icons.MORE, "Menu", home::menuHere));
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
        for (int i = 0; i < tools.size(); i++) {
            boolean can = tools.get(i).can.getAsBoolean();
            if (buttons.get(i).isEnabled() != can) buttons.get(i).enabled(can);
            String now = tools.get(i).brief.get();
            if (!now.contentEquals(buttons.get(i).getContentDescription())) buttons.get(i).label(now);
        }
    }
}
