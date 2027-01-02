package dev.thorfiles.nav;

import dev.thorfiles.app.Action;
import dev.thorfiles.app.Pick;
import dev.thorfiles.ui.Icon;

import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** What a button in the tool bar stands for: an {@link Action}, or something that only the panes themselves can do. */
final class Command {
    /** The tool bar keeps it, so it stays the same for ever. */
    final String id, name;
    final Supplier<String> brief;
    final Icon icon;
    final BooleanSupplier can;
    final Runnable run;

    Command(String id, String name, Supplier<String> brief, Icon icon, BooleanSupplier can, Runnable run) {
        this.id = id;
        this.name = name;
        this.brief = brief;
        this.icon = icon;
        this.can = can;
        this.run = run;
    }

    static Command of(Action a, Home home) {
        Supplier<Pick> pick = () -> a.items ? home.forTools().pick() : home.forTools().pickFolder();
        return new Command(a.id, a.name, a::brief, a.icon, () -> {
            Pick p = pick.get();
            return p != null && a.fits(p);
        }, () -> {
            Pick p = pick.get();
            if (p != null && a.fits(p)) a.start(p);
        });
    }
}
