package dev.thorfiles.fs;

/** A line that a pane shows above the files of a folder, such as "Part 3 is missing: photos.z03". */
public final class Note {
    /** For a bar whose end isn't known. */
    public static final double UNKNOWN = -1;
    private static final double NO_BAR = -2;

    public final String text;
    /** From 0 to 1, {@link #UNKNOWN}, or less for no bar at all. */
    public final double part;
    /** The button's label, or null for none. {@link #run} runs on the main thread. */
    public final String button;
    public final Runnable run;
    /** Whether something is wrong. */
    public final boolean warning;

    private Note(String text, double part, String button, Runnable run, boolean warning) {
        this.text = text;
        this.part = part;
        this.button = button;
        this.run = run;
        this.warning = warning;
    }

    public static Note of(String text) {
        return new Note(text, NO_BAR, null, null, false);
    }

    public static Note warning(String text) {
        return new Note(text, NO_BAR, null, null, true);
    }

    /** With a bar, from 0 to 1 or {@link #UNKNOWN}. */
    public Note at(double part) {
        return new Note(text, part, button, run, warning);
    }

    public Note button(String label, Runnable run) {
        return new Note(text, part, label, run, warning);
    }

    public boolean hasBar() {
        return part > NO_BAR;
    }
}
