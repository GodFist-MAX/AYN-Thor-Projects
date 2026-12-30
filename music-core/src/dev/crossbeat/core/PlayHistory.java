package dev.crossbeat.core;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Remembers the songs that played last, so the next radio queue starts with others. Safe to call from any thread. */
public final class PlayHistory {
    static final int MAX = 200;

    private final File file;
    private List<String> songs;

    /** @param file in the app's private storage, such as {@code new File(context.getFilesDir(), "played.json")} */
    public PlayHistory(File file) {
        this.file = file;
    }

    /** Call it when a track starts. Writes a small file. */
    public synchronized void add(Track track) {
        String key = Song.key(track.title, track.artist);
        List<String> next = songs();
        next.remove(key);
        next.add(0, key);
        while (next.size() > MAX) next.remove(next.size() - 1);
        songs = next;
        try {
            Disk.write(file, new JSONArray(next).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // It's still remembered until the app closes.
        }
    }

    /** Song keys, latest first, for {@link Radio#order}. */
    public synchronized List<String> songs() {
        if (songs == null) {
            songs = new ArrayList<>();
            try {
                byte[] data = Disk.read(file, 1 << 20);
                if (data != null) songs = Json.texts(new JSONArray(new String(data, StandardCharsets.UTF_8)), MAX, 2 * Track.MAX_TEXT + 1);
            } catch (IOException | JSONException e) {
                // Then the radio starts without a history.
            }
        }
        return new ArrayList<>(songs);
    }

    public synchronized void clear() {
        songs = new ArrayList<>();
        file.delete();
    }
}
