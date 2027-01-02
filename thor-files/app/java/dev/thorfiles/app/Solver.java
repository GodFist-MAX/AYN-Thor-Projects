package dev.thorfiles.app;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.SourceException;

import java.util.function.Consumer;

/** Answers a source that needs the user first: {@code LOCKED} and {@code SIGN_IN}. */
public interface Solver {
    /**
     * Asks the user, with an {@link dev.thorfiles.ui.Ask} or a screen. Done gets true once the same call can run again,
     * and false if the user gave up. On the main thread.
     */
    void solve(FileSource source, SourceException why, Consumer<Boolean> done);
}
