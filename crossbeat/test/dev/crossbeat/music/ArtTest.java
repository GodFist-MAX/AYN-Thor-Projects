package dev.crossbeat.music;

import android.graphics.Bitmap;
import android.os.Handler;

import dev.crossbeat.core.Track;

import java.util.concurrent.atomic.AtomicInteger;

/** Covers that don't load, such as those from the web while the network wakes up. */
final class ArtTest extends Test {
    private final Bitmap drawn = new Bitmap(), real = new Bitmap();
    private final AtomicInteger asked = new AtomicInteger();
    /** What the web answers with. */
    private volatile Bitmap answer;
    private final App app = new App();
    private final Art art = new Art(app) {
        @Override
        Bitmap remote(String address, int size) {
            asked.incrementAndGet();
            return answer;
        }

        @Override
        Bitmap draw(String seed, int size) {
            return drawn;
        }
    };
    /** What a row shows. */
    private Bitmap shown;

    private static Track song(String cover) {
        return new Track("1", "Paper Boats", "The Samples", "", 180_000, null, cover, Track.YOUTUBE, null, null);
    }

    /** A list draws the song's row. */
    private void row(Track t) throws Exception {
        shown = art.small(t, later -> shown = later);
        drain(app.pictures, 3);
        drain(app.downloads, 4);
        Handler.pass(0);
    }

    void aPictureStaysInMemory() throws Exception {
        answer = real;
        for (int i = 0; i < 3; i++) {
            row(song("https://example.com/1.jpg"));
            eq(real, shown);
            art.retry();
        }
        eq(1, asked.get());
    }

    void oneThatDidNotLoadIsAskedForAgain() throws Exception {
        Track t = song("https://example.com/1.jpg");
        for (int i = 0; i < 3; i++) {
            row(t);
            eq(drawn, shown);
        }
        // Not each time a row is drawn.
        eq(1, asked.get());
        art.retry();
        row(t);
        eq(drawn, shown);
        eq(2, asked.get());
        answer = real;
        art.retry();
        // The row shows the drawn one until then.
        eq(drawn, art.small(t, later -> {}));
        row(t);
        eq(real, shown);
        art.retry();
        row(t);
        eq(3, asked.get());
    }

    void aSongWithoutAPictureKeepsItsDrawnOne() throws Exception {
        for (int i = 0; i < 2; i++) {
            row(song(null));
            eq(drawn, shown);
            art.retry();
        }
        eq(0, asked.get());
    }
}
