package dev.thorfiles.vault;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

public class PatienceTest {
    @Test
    public void waitsLongerAndLonger() {
        Patience p = new Patience("");
        long now = 1_000_000;
        for (int i = 0; i < 4; i++) {
            p.tried(7, now);
            Check.same(0L, p.left(7, now), "try " + i);
        }
        for (long wait : new long[] {30_000, 60_000, 120_000, 240_000, 480_000, 900_000, 900_000}) {
            p.tried(7, now);
            Check.same(wait, p.left(7, now));
            Check.same(1L, p.left(7, now + wait - 1));
            now += wait;
            Check.same(0L, p.left(7, now));
        }
        for (int i = 0; i < 100; i++) p.tried(7, now);
        Check.same(900_000L, p.left(7, now));
    }

    @Test
    public void aRestartOfTheDeviceIsNoShortcut() {
        Patience p = new Patience("");
        for (int i = 0; i < 6; i++) p.tried(7, 500_000);
        Patience later = new Patience(p.save());
        Check.same(60_000L, later.left(7, 500_000));
        // The device has been on for 20 seconds, and for three hours.
        Check.same(40_000L, later.left(8, 20_000));
        Check.same(0L, later.left(8, 10_800_000));
    }
}
