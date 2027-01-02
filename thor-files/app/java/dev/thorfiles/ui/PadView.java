package dev.thorfiles.ui;

import android.graphics.Rect;

/**
 * A view that does more with the controller than being pressed, such as a list or a slider. Every other view that can be
 * clicked gets the focus and the A button without this.
 */
public interface PadView {
    /** True if the press is used up. Otherwise the view around it gets it, and then the stage moves the focus. */
    boolean press(Press p);

    /** Whether it can have the focus itself. A view around others, which only wants their presses, says no. */
    default boolean takesFocus() {
        return true;
    }

    /** Whether it comes before everything else when nothing has the focus yet, such as a list among buttons. */
    default boolean comesFirst() {
        return false;
    }

    /** From now on the ring shows on it. This is the time to scroll there, because touches may have left its place out of sight. */
    default void ringShows() {
    }

    /**
     * It gets the focus. {@link Press.Key#UP} means that the user moved up to get here; null that nobody moved. Nothing may
     * scroll here: if a finger has just come down, it would hit something else than the user saw there.
     */
    default void enter(Press.Key way, Rect from) {
    }

    default void leave() {
    }

    /** Where the ring goes, in the view's own coordinates. False for the whole view. */
    default boolean ring(Rect out) {
        return false;
    }

    /** What the A button does here, for the line with the buttons. Null for nothing special. */
    default String hint() {
        return null;
    }

    /** The right stick, in pixels. True if it moved something. */
    default boolean scroll(float dx, float dy) {
        return false;
    }
}
