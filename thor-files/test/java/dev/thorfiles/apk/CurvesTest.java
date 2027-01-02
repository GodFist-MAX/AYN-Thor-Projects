package dev.thorfiles.apk;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.SourceException;

import java.util.Locale;
import java.util.Random;

/** The lines of icons, which are written as text. */
public final class CurvesTest {
    /** What is drawn, as text again, with whole places only. */
    private static String draw(String s) throws SourceException {
        StringBuilder b = new StringBuilder();
        Curves.read(s, new Curves.Pen() {
            private void add(char c, float... at) {
                b.append(c);
                for (float f : at) b.append(String.format(Locale.ROOT, " %.1f", f));
                b.append('\n');
            }

            @Override
            public void move(float x, float y) {
                add('M', x, y);
            }

            @Override
            public void line(float x, float y) {
                add('L', x, y);
            }

            @Override
            public void quad(float ax, float ay, float x, float y) {
                add('Q', ax, ay, x, y);
            }

            @Override
            public void cubic(float ax, float ay, float bx, float by, float x, float y) {
                add('C', ax, ay, bx, by, x, y);
            }

            @Override
            public void close() {
                b.append("Z\n");
            }
        });
        return b.toString();
    }

    @Test
    public void linesAndCurves() throws SourceException {
        Check.same("M 30.0 74.0\nL 78.0 74.0\nL 78.0 80.0\nC 78.0 82.2 76.2 84.0 74.0 84.0\nZ\n", draw("M30,74h48v6a4,4 0 0 1 -4,4z"));
        Check.same("M 1.0 -2.5\nL 5.0 -3.0\nL 6.0 -2.0\n", draw("M1-2.5.5e1-3 6-2"));
        Check.same("M 1.0 1.0\nL 2.0 2.0\nZ\nM 2.0 3.0\nL 3.0 3.0\n", draw("m1 1 1 1zm1 2h1"));
        Check.same("M 0.0 0.0\nC 1.0 1.0 2.0 2.0 3.0 3.0\nC 4.0 4.0 5.0 5.0 6.0 6.0\nQ 7.0 7.0 8.0 8.0\nQ 9.0 9.0 9.0 9.0\n", draw("M0 0C1 1 2 2 3 3S5 5 6 6Q7 7 8 8T9 9"));
        // The flags of an arc need nothing between them.
        Check.same(draw("M0 0A5 5 0 0 1 10 0"), draw("M0 0A5 5 0 0110 0"));
        Check.same("M 0.0 0.0\nL 3.0 4.0\n", draw("M0 0A0 5 0 0 1 3 4"));
        Check.same("", draw(" , "));
    }

    @Test(seconds = 10)
    public void damaged() {
        for (String s : new String[] {"M0,0z#", "M0,0z5", "M0,0Z,-1", "5", "M", "M1", "M0 0L", "M0 0L1,", "M0 0X1 1", "M0 0A1 1 0 2 0 1 1", "M0 0L1e99 0", "M0 0L-- 1", "M0 0é", "M0 0#"}) {
            Check.fails(SourceException.Kind.DAMAGED, () -> draw(s));
        }
    }

    @Test(seconds = 20)
    public void anythingEnds() {
        Random r = new Random(5);
        String signs = "MmLlHhVvCcSsQqTtAaZz0123456789.-+eE ,#é";
        int good = 0;
        for (int i = 0; i < 50_000; i++) {
            StringBuilder b = new StringBuilder("M1 1");
            for (int n = r.nextInt(30); n > 0; n--) b.append(signs.charAt(r.nextInt(signs.length())));
            try {
                draw(b.toString());
                good++;
            } catch (SourceException e) {
                Check.same(SourceException.Kind.DAMAGED, e.kind);
            }
        }
        Check.that(good > 1000, good + " were fine");
    }
}
