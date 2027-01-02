package dev.thorfiles.app;

import android.view.ViewGroup;

/**
 * A lock in front of the whole app. While it is closed, both displays show only the gate, a file from another app waits
 * behind it, and questions wait too. Call {@link Deck#gate} when it opens or closes.
 */
public interface Gate {
    boolean closed();

    /** Second is null if the app is on one display. Like {@link Screen#attach}, it can come again. */
    void attach(ViewGroup main, ViewGroup second);

    void detach();
}
