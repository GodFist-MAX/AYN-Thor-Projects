package dev.crossbeat.music;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.SystemClock;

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
            SystemClock.now += Art.AGAIN;
        }
        eq(1, asked.get());
    }

    void oneThatDidNotLoadIsTriedAgainAfterAWhile() throws Exception {
        Track t = song("https://example.com/1.jpg");
        row(t);
        eq(drawn, shown);
        answer = real;
        SystemClock.now += Art.AGAIN - 1;
        row(t);
        eq(drawn, shown);
        eq(1, asked.get());
        SystemClock.now++;
        // The row shows the drawn one until then.
        eq(drawn, art.small(t, later -> {}));
        row(t);
        eq(real, shown);
        eq(2, asked.get());
    }

    void orAtOnceAfterAPairing() throws Exception {
        Track t = song("https://example.com/1.jpg");
        row(t);
        answer = real;
        art.retry();
        row(t);
        eq(real, shown);
    }

    void aSongWithoutAPictureKeepsItsDrawnOne() throws Exception {
        row(song(null));
        art.retry();
        SystemClock.now += Art.AGAIN;
        row(song(null));
        eq(drawn, shown);
        eq(0, asked.get());
    }
}
