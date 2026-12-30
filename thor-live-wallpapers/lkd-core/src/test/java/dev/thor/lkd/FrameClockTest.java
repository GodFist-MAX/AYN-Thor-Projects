package dev.thor.lkd;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FrameClockTest {
    @Test
    public void stillsStayOnFrameZero() {
        FrameClock clock = new FrameClock();
        clock.reset(0);
        assertEquals(0, clock.frameIndex(5_000_000_000L, 1, FrameClock.periodNs(16)));
        clock.noteStillDrawn();
        assertTrue(clock.stillSettled());
        clock.contentChanged();
        assertFalse(clock.stillSettled());
    }

    @Test
    public void pauseFreezesTheFrame() {
        FrameClock clock = new FrameClock();
        long period = 100_000_000L;
        clock.reset(0);
        assertEquals(2, clock.frameIndex(250_000_000L, 10, period));
        clock.pause(250_000_000L);
        assertEquals(2, clock.frameIndex(900_000_000L, 10, period));
        clock.resume(1_000_000_000L);
        assertEquals(2, clock.frameIndex(1_000_000_000L, 10, period));
        assertEquals(3, clock.frameIndex(1_100_000_000L, 10, period));
    }

    @Test
    public void delayIsOneCallbackAway() {
        FrameClock clock = new FrameClock();
        long period = FrameClock.periodNs(16);
        clock.reset(0);
        long delay = clock.delayUntilNextMs(0, period);
        assertTrue(delay >= 1);
        assertTrue(delay <= Math.max(1, period / 1_000_000L));
        long later = clock.delayUntilNextMs(period / 3, period);
        assertTrue(later >= 1);
        assertTrue(later <= Math.max(1, period / 1_000_000L));
    }

    @Test
    public void fpsCapStaysInRange() {
        assertEquals(1_000_000_000L, FrameClock.periodNs(1));
        assertEquals(1_000_000_000L / 16, FrameClock.periodNs(16));
        assertEquals(1_000_000_000L / 60, FrameClock.periodNs(60));
        assertEquals(1_000_000_000L / 60, FrameClock.periodNs(120));
    }
}
