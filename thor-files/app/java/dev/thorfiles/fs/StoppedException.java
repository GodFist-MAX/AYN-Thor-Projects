package dev.thorfiles.fs;

import java.io.IOException;

/** The user or the app ended the call through its {@link Stop}. Not an error to show. */
public class StoppedException extends IOException {
    public StoppedException() {
        super("Stopped");
    }
}
