package dev.thorfiles.view;

import android.util.Log;

import dev.thorfiles.app.Deck;
import dev.thorfiles.edit.Encoding;
import dev.thorfiles.edit.Guesser;
import dev.thorfiles.fs.Events;
import dev.thorfiles.fs.Sources;
import dev.thorfiles.fs.Spot;
import dev.thorfiles.ui.Work;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** What the viewers share: the places where films, songs and books go on. */
public final class Keep {
    public static final Encoding.Guess GUESS = new Guesser();

    private static final Object READING = new Object();
    private static final Executor ORDER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "places");
        t.setDaemon(true);
        return t;
    });
    private static volatile Places places;
    private static boolean asked;

    private Keep() {
    }

    /** Once when the process starts. Reads nothing yet. */
    static void start() {
        Events.listen(new Events.Listener() {
            @Override
            public void locked(String source) {
                if (places != null) places.locked(source);
            }

            @Override
            public void forget(String source, String path) {
                inOrder(() -> {
                    places().forget(source, path);
                    write();
                });
            }

            @Override
            public void moved(String source, String from, String toSource, String to) {
                boolean hidden = isPrivate(toSource);
                inOrder(() -> {
                    places().moved(source, from, toSource, to, hidden);
                    write();
                });
            }
        });
    }

    /** In the background, one after the other: what happened to a file first has to be worked out first. */
    public static void inOrder(Runnable r) {
        ORDER.execute(r);
    }

    /** Whether nothing of this source may be written down. If that can't be said, nothing is. */
    static boolean isPrivate(String source) {
        try {
            return new Spot(Sources.get(source), "/").isPrivate();
        } catch (IOException e) {
            return true;
        }
    }

    /** Blocks the first time. */
    public static Places places() {
        if (places != null) return places;
        synchronized (READING) {
            if (places == null) places = new Places(new File(Deck.context().getFilesDir(), "places"));
            return places;
        }
    }

    /** For the main thread: null until they were read, and then the list should be shown again. */
    static Places placesNow(Runnable later) {
        if (places == null && !asked) {
            asked = true;
            Work.run(stop -> places(), p -> later.run(), e -> { });
        }
        return places;
    }

    /** Writes the places to the storage in the background. */
    public static void write() {
        Work.run(() -> {
            try {
                places().write();
            } catch (IOException e) {
                // The storage is full. It tries again with the next change.
                Log.w("FileDeck", "Places weren't kept: " + e.getMessage());
            }
        });
    }
}
