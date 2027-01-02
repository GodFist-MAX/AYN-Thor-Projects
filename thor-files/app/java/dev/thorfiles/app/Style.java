package dev.thorfiles.app;

import android.content.Context;

import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Icons;
import dev.thorfiles.ui.Pad;
import dev.thorfiles.ui.Skin;
import dev.thorfiles.ui.Stage;
import dev.thorfiles.ui.Theme;

import java.util.LinkedHashMap;
import java.util.Map;

/** The settings for colors, text size and buttons, and what they do. */
final class Style implements SettingsPage {
    private static final String DAY = "day", NIGHT = "night", MODE = "mode", SCALE = "scale", HINTS = "hints", AB = "swap-ab", XY = "swap-xy",
            FROM = "from", TO = "to", BARS = "bars";
    private static final int EVENING = 20 * 60, MORNING = 7 * 60;

    private static Prefs prefs() {
        return Prefs.of("look");
    }

    static void start(Context c) {
        apply();
        Theme.update(c);
        Prefs p = prefs();
        Pad.swap(p.is(AB, false), p.is(XY, false));
    }

    private static void apply() {
        Prefs p = prefs();
        Theme.Mode mode = Theme.Mode.SYSTEM;
        for (Theme.Mode m : Theme.Mode.values()) if (m.name().equals(p.text(MODE, ""))) mode = m;
        Stage.bars(Stage.Bars.valueOf(p.text(BARS, Stage.Bars.TOP.name())));
        Theme.choose(mode, p.text(DAY, "paper"), p.text(NIGHT, "ink"), (int) p.number(FROM, EVENING), (int) p.number(TO, MORNING), p.number(SCALE, 100) / 100f);
    }

    private static void changed() {
        apply();
        Theme.update(Deck.activity() == null ? Deck.context() : Deck.activity());
    }

    static boolean hintsOn() {
        return prefs().is(HINTS, true);
    }

    @Override
    public String id() {
        return "look";
    }

    @Override
    public String name() {
        return "Look";
    }

    @Override
    public String note() {
        return "Colors, night mode, text size";
    }

    @Override
    public Icon icon() {
        return Icons.PALETTE;
    }

    private static Map<String, String> skins(boolean night) {
        Map<String, String> all = new LinkedHashMap<>();
        all.put(Skin.MATERIAL, "Android's colors");
        for (Skin s : Skin.ALL) if (s.night == night) all.put(s.id, s.name);
        return all;
    }

    @Override
    public void build(Form f) {
        Prefs p = prefs();
        f.choice(p, MODE, Theme.Mode.SYSTEM.name(), "Dark colors", null, Style::changed,
                Theme.Mode.SYSTEM.name(), "Like Android", Theme.Mode.NIGHT.name(), "Always", Theme.Mode.DAY.name(), "Never", Theme.Mode.CLOCK.name(), "At night");
        if (p.text(MODE, "").equals(Theme.Mode.CLOCK.name())) {
            f.clock(p, FROM, EVENING, "From", Style::changed);
            f.clock(p, TO, MORNING, "To", Style::changed);
        }
        f.choice(p, NIGHT, "ink", "Dark skin", null, Style::changed, skins(true));
        f.choice(p, DAY, "paper", "Light skin", null, Style::changed, skins(false));
        f.slide(p, SCALE, 100, 85, 160, 5, "Text size", v -> v + " %", Style::changed);
        f.choice(p, BARS, Stage.Bars.TOP.name(), "Android's bars", "A swipe from the edge shows hidden ones.", () -> {
            changed();
            Show.look();
        }, Stage.Bars.BOTH.name(), "Show both", Stage.Bars.TOP.name(), "Only the clock", Stage.Bars.NONE.name(), "Hide both");
        f.head("Buttons");
        f.toggle(p, HINTS, true, "Show what the buttons do", "The line at the bottom of the screen.", Buttons::hints);
        f.toggle(p, AB, false, "Swap A and B", null, b -> Pad.swap(b, p.is(XY, false)));
        f.toggle(p, XY, false, "Swap X and Y", null, b -> Pad.swap(p.is(AB, false), b));
    }
}
