package dev.thorfiles.app;

import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Icon;
import dev.thorfiles.ui.Menu;

import java.util.function.Consumer;

/** One entry in the list of places: a volume, a server, a vault, the trash. */
public final class Place {
    public final String id, name;
    public final Icon icon;
    private String note, spot;
    private double used = -1;
    private Runnable run;
    private Consumer<Menu> menu;
    private boolean warning;

    /** The id stays the same for ever. */
    public Place(String id, String name, Icon icon) {
        this.id = id;
        this.name = name;
        this.icon = icon;
    }

    /** The second line, such as "SFTP, nas.local" or "12 GB free". */
    public Place note(String s) {
        note = s;
        return this;
    }

    /** The second line says that something is wrong. */
    public Place warning(String s) {
        warning = true;
        return note(s);
    }

    /** Opens this folder in the pane. The source is made when the user opens it, and not before. */
    public Place at(String source, String folder) {
        spot = Spot.save(source, folder);
        return this;
    }

    /** The same with what {@link Spot#save} wrote. */
    public Place at(String saved) {
        spot = saved;
        return this;
    }

    /** Does something else, such as opening a screen. */
    public Place run(Runnable r) {
        run = r;
        return this;
    }

    /** How full it is, from 0 to 1. */
    public Place used(double part) {
        used = part;
        return this;
    }

    /** Adds to its menu: edit, disconnect, remove. */
    public Place menu(Consumer<Menu> m) {
        menu = m;
        return this;
    }

    public String note() {
        return note;
    }

    public boolean isWarning() {
        return warning;
    }

    /** As {@link Spot#save} wrote it, or null if {@link #run()} is what it does. */
    public String saved() {
        return spot;
    }

    public Runnable run() {
        return run;
    }

    public double used() {
        return used;
    }

    public boolean hasMenu() {
        return menu != null;
    }

    public void fill(Menu m) {
        if (menu != null) menu.accept(m);
    }
}
