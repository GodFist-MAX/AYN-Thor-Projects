package dev.thorfiles.view;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import dev.thorfiles.edit.Encoding;
import dev.thorfiles.edit.Guesser;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** What the viewers share: places to go on from, a few settings, and a thread for what blocks. */
final class Keep {
    /** For short work with files, one after the other. */
    static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "viewers");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final Encoding.Guess GUESS = new Guesser();

    private static Places places;
    private static SharedPreferences settings;

    private Keep() {
    }

    /** Blocks the first time. */
    static synchronized Places places(Context c) {
        if (places == null) places = new Places(new File(c.getFilesDir(), "places"));
        return places;
    }

    /** Writes the places to the storage in the background. */
    static void write(Context c) {
        WORK.execute(() -> {
            try {
                places(c).write();
            } catch (IOException e) {
                // The storage is full. It tries again with the next change.
                Log.w("FileDeck", "Places weren't kept: " + e.getMessage());
            }
        });
    }

    static synchronized SharedPreferences settings(Context c) {
        if (settings == null) settings = c.getSharedPreferences("viewers", Context.MODE_PRIVATE);
        return settings;
    }
}
