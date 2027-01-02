package dev.thorfiles.scan.screens;

import dev.thorfiles.ui.Icon;

/** A part of what takes up room, as the chart, its legend and the list show it. */
final class Part {
    /** Stays the same while the numbers grow. */
    final Object id;
    final String name, note;
    final Icon icon;
    /** 0 for room that is free. The chart leaves it empty. */
    final int color;
    final long bytes;
    /** Shows what is in it. Null if nobody can look into it. */
    final Runnable open;

    Part(Object id, String name, String note, Icon icon, int color, long bytes, Runnable open) {
        this.id = id;
        this.name = name;
        this.note = note;
        this.icon = icon;
        this.color = color;
        this.bytes = bytes;
        this.open = open;
    }
}
