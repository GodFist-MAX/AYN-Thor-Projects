package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

public class UprightTest {
    private static float[] at(float[] m, float x, float y) {
        return new float[] {m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5]};
    }

    private static void same(float x, float y, float[] to) {
        Check.that(Math.abs(x - to[0]) < 1e-3 && Math.abs(y - to[1]) < 1e-3, x + "," + y + " and " + to[0] + "," + to[1]);
    }

    /** The first corner of the stored picture, as EXIF says where it belongs: 6 is "right top", 8 is "left bottom" and so on. */
    @Test
    public void theFirstCorner() {
        float w = 300, h = 200;
        same(0, 0, at(Upright.matrix(1, w, h), 0, 0));
        same(w, 0, at(Upright.matrix(2, w, h), 0, 0));
        same(w, h, at(Upright.matrix(3, w, h), 0, 0));
        same(0, h, at(Upright.matrix(4, w, h), 0, 0));
        same(0, 0, at(Upright.matrix(5, w, h), 0, 0));
        same(h, 0, at(Upright.matrix(6, w, h), 0, 0));
        same(h, w, at(Upright.matrix(7, w, h), 0, 0));
        same(0, w, at(Upright.matrix(8, w, h), 0, 0));
    }

    @Test
    public void turningIsOneMoreTurn() {
        float w = 300, h = 200;
        for (int lie = 1; lie <= 8; lie++) {
            Check.same(lie, Upright.turned(lie, 4));
            Check.same(Upright.turned(lie, 3), Upright.turned(lie, -1));
            float seenW = Upright.swaps(lie) ? h : w, seenH = Upright.swaps(lie) ? w : h;
            float[] first = Upright.matrix(lie, w, h), turn = Upright.matrix(6, seenW, seenH), both = Upright.matrix(Upright.turned(lie, 1), w, h);
            for (float x = 0; x <= w; x += 75) {
                for (float y = 0; y <= h; y += 50) {
                    float[] a = at(first, x, y), b = at(turn, a[0], a[1]);
                    same(b[0], b[1], at(both, x, y));
                }
            }
        }
    }

    @Test
    public void findsAPartAgain() {
        float w = 300, h = 200;
        for (int lie = 1; lie <= 8; lie++) {
            float[] m = Upright.matrix(lie, w, h), a = at(m, 30, 40), b = at(m, 130, 90);
            float[] seen = {Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.max(a[0], b[0]), Math.max(a[1], b[1])};
            float[] stored = Upright.stored(lie, w, h, seen);
            same(30, 40, new float[] {stored[0], stored[1]});
            same(130, 90, new float[] {stored[2], stored[3]});
        }
    }
}
