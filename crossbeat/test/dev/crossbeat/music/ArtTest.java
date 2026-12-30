package dev.crossbeat.music;

import android.graphics.Bitmap;
import android.os.Handler;

import dev.crossbeat.core.Track;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** Covers that load slowly or not at all, such as those from the web while the network wakes up. */
final class ArtTest extends Test {
    private final Bitmap drawn = new Bitmap(), real = new Bitmap(), full = new Bitmap();
    private final AtomicInteger asked = new AtomicInteger();
    /** What the web answers with, and what its answer waits for. */
    private volatile Bitmap answer;
    private volatile CountDownLatch slow = new CountDownLatch(0);
    private final App app = new App();
    private final Art art = new Art(app) {
        @Override
        Bitmap remote(String address, int size) {
            asked.incrementAndGet();
            try {
                slow.await();
            } catch (InterruptedException e) {
                return null;
            }
            return answer;
        }

        @Override
        Bitmap draw(String seed, int size) {
            return drawn;
        }

        @Override
        Large of(Bitmap art, boolean standIn) {
            return new Large(art, null, null, standIn);
        }
    };
    /** What a row shows. */
    private Bitmap shown;
    /** What Now Playing showed so far. */
    private final List<Art.Large> covers = new ArrayList<>();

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

    // ---- the full cover

    /** Lets time pass while the web doesn't answer yet. */
    private void pass(long ms) throws Exception {
        Handler.pass(ms);
        drain(app.pictures, 3);
        Handler.pass(0);
    }

    /** The web answers with this. */
    private void answers(Bitmap b) throws Exception {
        answer = b;
        slow.countDown();
        drain(app.covers, 1);
        Handler.pass(0);
    }

    private void cover(int count, Bitmap art, boolean standIn) {
        eq(count, covers.size());
        eq(art, covers.get(count - 1).art);
        eq(standIn, covers.get(count - 1).standIn);
    }

    void aFullCoverThatIsQuickComesAlone() throws Exception {
        slow = new CountDownLatch(1);
        art.large(song("https://example.com/1.jpg"), covers::add);
        answers(full);
        pass(Art.SOON);
        cover(1, full, false);
    }

    void aSlowOneHasTheListsCoverFirst() throws Exception {
        answer = real;
        row(song("https://example.com/1.jpg"));
        slow = new CountDownLatch(1);
        art.large(song("https://example.com/1.jpg"), covers::add);
        pass(Art.SOON - 1);
        eq(0, covers.size());
        pass(1);
        cover(1, real, true);
        answers(full);
        cover(2, full, false);
    }

    void aSlowOneThatFailsKeepsTheListsCover() throws Exception {
        answer = real;
        row(song("https://example.com/1.jpg"));
        slow = new CountDownLatch(1);
        art.large(song("https://example.com/1.jpg"), covers::add);
        answers(null);
        cover(1, real, true);
        // The next call asks again.
        art.large(song("https://example.com/1.jpg"), covers::add);
        cover(2, real, true);
        answers(full);
        cover(3, full, false);
    }

    void withoutAnyCoverADrawnOneComesFirst() throws Exception {
        slow = new CountDownLatch(1);
        art.large(song("https://example.com/1.jpg"), covers::add);
        pass(Art.SOON);
        cover(1, drawn, true);
        answers(full);
        cover(2, full, false);
    }
}
