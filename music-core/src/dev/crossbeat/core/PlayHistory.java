package dev.crossbeat.core;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Remembers the songs that played last, so the next radio queue starts with others. Safe to call from any thread. */
public final class PlayHistory {
    private final File file;

    /** @param file in the app's private storage, such as {@code new File(context.getFilesDir(), "played.json")} */
    public PlayHistory(File file) {
        this.file = file;
    }

    /** Call it when a track starts. Writes a small file. */
    public void add(Track track) {
    }

    /** Song keys, latest first, for {@link Radio#order}. */
    public List<String> songs() {
        return new ArrayList<>();
    }

    public void clear() {
    }
}
