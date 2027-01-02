package dev.thorfiles.app;

import android.view.ViewGroup;

/**
 * A lock in front of the whole app. While it is closed, both displays show only the gate, a file from another app waits
 * behind it, and questions wait too. Call {@link Deck#gate} when it opens or closes, and when it is turned on or off.
 */
public interface Gate {
    boolean closed();

    /** Whether the user has turned it on, so that it will close again. Android's list of recent apps then shows no picture of the app. */
    default boolean isOn() {
        return closed();
    }

    /** Second is null if the app is on one display. Like {@link Screen#attach}, it can come again. */
    void attach(ViewGroup main, ViewGroup second);

    void detach();
}
