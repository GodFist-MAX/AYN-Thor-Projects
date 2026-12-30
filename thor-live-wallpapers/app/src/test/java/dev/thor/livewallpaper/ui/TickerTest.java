package dev.thor.livewallpaper.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.time.Duration;

/** Nothing here may run faster than the picture needs, or at all while there is nothing to see. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TickerTest {
    private final ShadowLooper main = shadowOf(Looper.getMainLooper());
    private boolean moving = true;
    private int ticks;
    private long last;
    private final Ticker ticker = new Ticker(new Ticker.Scene() {
        @Override
        public boolean moves() {
            return moving;
        }

        @Override
        public void onTick(long elapsedNs) {
            assertTrue("time goes on", elapsedNs > last);
            last = elapsedNs;
            ticks++;
        }
    });

    @Test
    public void itWakesTwelveTimesASecondAtMost() {
        ticker.resume();
        main.idleFor(Duration.ofSeconds(10));
        assertTrue("" + ticks, ticks >= 115 && ticks <= 120);
    }

    /** Every button press wakes it. That must not add ticks. */
    @Test
    public void wakingItOftenDoesNotSpeedItUp() {
        ticker.resume();
        for (int i = 0; i < 1000; i++) {
            ticker.wake();
            main.idleFor(Duration.ofMillis(10));
        }
        assertTrue("" + ticks, ticks <= 120);
    }

    @Test
    public void nothingIsQueuedWhilePaused() {
        ticker.resume();
        main.idleFor(Duration.ofSeconds(1));
        ticker.pause();
        assertTrue(ticker.asleep());
        assertEquals(Duration.ZERO, main.getNextScheduledTaskTime());
        int before = ticks;
        ticker.wake();
        main.idleFor(Duration.ofMinutes(1));
        assertEquals(before, ticks);
    }

    @Test
    public void nothingIsQueuedWhileNothingMoves() {
        moving = false;
        ticker.resume();
        assertTrue(ticker.asleep());
        moving = true;
        ticker.wake();
        assertFalse(ticker.asleep());
        main.idleFor(Duration.ofSeconds(1));
        assertTrue(ticks > 0);
        moving = false;
        main.idleFor(Duration.ofSeconds(1));
        assertTrue(ticker.asleep());
        assertEquals(Duration.ZERO, main.getNextScheduledTaskTime());
    }

    @Test
    public void theClipsWaitWhilePaused() {
        ticker.resume();
        main.idleFor(Duration.ofSeconds(1));
        ticker.pause();
        long stopped = ticker.elapsedNs();
        main.idleFor(Duration.ofMinutes(1));
        assertEquals(stopped, ticker.elapsedNs());
        ticker.resume();
        main.idleFor(Duration.ofSeconds(1));
        assertEquals(2.0, ticker.elapsedNs() / 1e9, 0.1);
    }
}
