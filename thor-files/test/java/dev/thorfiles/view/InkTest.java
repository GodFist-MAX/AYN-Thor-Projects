package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.Random;

public final class InkTest {
    @Test
    public void knownValues() {
        Check.same("21.00 1.00 4.54", String.format("%.2f %.2f %.2f", Ink.contrast(0xFF000000, 0xFFFFFFFF), Ink.contrast(0xFF123456, 0xFF123456), Ink.contrast(0xFF767676, 0xFFFFFFFF)).replace(',', '.'));
        Check.same(0xFF808080, Ink.over(0x80FFFFFF, 0xFF000000));
        Check.same(0xFF333333, Ink.over(0xCC000000, 0xFFFFFFFF));
    }

    @Test
    public void everyWishCanBeRead() {
        Random r = new Random(5);
        for (int i = 0; i < 200_000; i++) {
            int wanted = r.nextInt() | 0xFF000000, on = r.nextInt() | 0xFF000000, got = Ink.readable(wanted, Ink.LEAST, on);
            Check.that(Ink.contrast(got, on) >= Ink.LEAST, Integer.toHexString(wanted) + " on " + Integer.toHexString(on) + ": " + Integer.toHexString(got));
            if (Ink.contrast(wanted, on) >= Ink.LEAST) Check.same(wanted, got);
        }
    }
}
