package dev.thorfiles.app;

import dev.thorfiles.ui.HintList;
import dev.thorfiles.ui.Hints;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Pad;
import dev.thorfiles.ui.Press;

import java.util.ArrayList;
import java.util.List;

/** What the controller's buttons and a keyboard do in the panes, and the settings for them. */
final class ButtonsPage implements SettingsPage {
    private static final String HINTS = "hints", AB = "swap-ab", XY = "swap-xy";

    private static Prefs prefs() {
        return Prefs.of("look");
    }

    static void start() {
        Pad.swap(prefs().is(AB, false), prefs().is(XY, false));
    }

    static boolean hintsOn() {
        return prefs().is(HINTS, true);
    }

    @Override
    public String id() {
        return "buttons";
    }

    @Override
    public String name() {
        return "Buttons";
    }

    @Override
    public String note() {
        return "What they do, swap A and B, keyboard";
    }

    @Override
    public Icon icon() {
        return Icons.GAME;
    }

    @Override
    public void build(Form f) {
        Prefs p = prefs();
        f.toggle(p, HINTS, true, "Show what the buttons do", "The line at the bottom of the screen.", Buttons::hints);
        f.toggle(p, AB, false, "Swap A and B", null, b -> start());
        f.toggle(p, XY, false, "Swap X and Y", null, b -> start());

        List<Hints.Hint> plain = Hints.of(
                "Left stick", "Move, also to the other screen",
                "Right stick", "Scroll",
                "A", "Open",
                "B", "Take marks away, one folder up",
                "X", "Mark, hold for more",
                "Y", "Menu",
                "L1", "The tab before",
                "R1", "The next tab",
                "R2", "The other pane",
                "L3", "Path and tool bar",
                "Start", "Places, tools, settings");
        List<Hints.Hint> second = Hints.of(
                Press.second(Press.Key.UP), "Start of the list",
                Press.second(Press.Key.DOWN), "End of the list",
                Press.second(Press.Key.LEFT), "Back",
                Press.second(Press.Key.RIGHT), "Forward",
                Press.second(Press.Key.L1), "Close the tab",
                Press.second(Press.Key.R1), "New tab",
                Press.second(Press.Key.R2), "Swap the panes",
                Press.second(Press.Key.START), "Settings",
                Press.second(Press.Key.SELECT), "One screen or both");
        List<Hints.Hint> keys = Hints.of(
                "Enter", "Open",
                "Escape", "Take marks away, one folder up",
                "Space", "Mark",
                "Menu", "Menu",
                "Tab", "The other pane",
                "Letters", "Go to a name",
                "Ctrl + T", "New tab",
                "Ctrl + W", "Close the tab");
        for (Action a : Registry.get().actions()) {
            if (a.button() != null) (a.button().second ? second : plain).add(new Hints.Hint(a.button(), a.name));
            if (a.keyText() != null) keys.add(new Hints.Hint(a.keyText(), a.name));
        }
        list(f, "In the panes", plain);
        f.head("With L2").text("Hold L2, or tap it once for the next button.");
        list(f, null, second);
        list(f, "On a keyboard", keys);
    }

    private static void list(Form f, String title, List<Hints.Hint> all) {
        if (title != null) f.head(title);
        f.view(f.k.pad(f.k.column(new HintList(f.k, new ArrayList<>(all))), 14, 4));
    }
}
