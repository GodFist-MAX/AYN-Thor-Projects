package dev.thorfiles.app;

import dev.thorfiles.ui.Icon;

/**
 * A line that stays visible while something runs, such as a copy or sharing over Wi-Fi. It stands where the two displays
 * meet, on both of them, and a tap on it opens what belongs to it. From any thread.
 */
public final class Sign {
    final Icon icon;
    final Runnable tap;
    volatile String text = "";
    /** From 0 to 1, or less for no bar. */
    volatile double part = -1;
    volatile boolean warning, shown;
    volatile Runnable stop;

    /** Both can be null. */
    public Sign(Icon icon, Runnable tap) {
        this.icon = icon;
        this.tap = tap;
    }

    /** One short line, such as "Copying 12 of 40 files". Without names if they come from a private source. */
    public Sign text(String s) {
        text = s;
        return changed();
    }

    /** From 0 to 1, or -1 for no bar. */
    public Sign part(double p) {
        part = p;
        return changed();
    }

    /** It needs the user, such as "1 question". */
    public Sign warning(boolean b) {
        warning = b;
        return changed();
    }

    /** With a button that stops it. Runs on the main thread. */
    public Sign onStop(Runnable r) {
        stop = r;
        return changed();
    }

    public Sign show() {
        shown = true;
        Signs.add(this);
        return this;
    }

    public void hide() {
        shown = false;
        Signs.remove(this);
    }

    private Sign changed() {
        if (shown) Signs.changed();
        return this;
    }
}
