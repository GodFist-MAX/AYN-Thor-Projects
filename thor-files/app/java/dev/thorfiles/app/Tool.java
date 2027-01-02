package dev.thorfiles.app;

import dev.thorfiles.ui.Icon;

import java.util.function.Function;

/** A screen of its own that belongs to no file, such as "Storage analysis" or "Apps". */
public final class Tool {
    public final String id, name, note;
    public final Icon icon;
    private final Function<String, Screen> open;

    /** The function gets what {@link Screen#save} gave before Android ended the app, or null. */
    public Tool(String id, String name, String note, Icon icon, Function<String, Screen> open) {
        this.id = id;
        this.name = name;
        this.note = note;
        this.icon = icon;
        this.open = open;
    }

    Screen open(String state) {
        return open.apply(state);
    }
}
