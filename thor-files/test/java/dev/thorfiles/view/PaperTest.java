package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.edit.CodeColors;
import dev.thorfiles.edit.Tokens;
import dev.thorfiles.ui.Colors;
import dev.thorfiles.ui.Look;
import dev.thorfiles.ui.Skin;

import java.util.Random;

/** Every paper in every look can be read, whatever colors a document asks for. */
public class PaperTest {
    private static void check(Look l, int... wanted) {
        for (Paper.Kind kind : Paper.Kind.values()) {
            Paper p = new Paper(kind, l);
            String n = l.skin.id + ", " + kind;
            CodeColors code = new CodeColors(l, p.night, p::ink);
            for (int s : p.surfaces()) {
                Check.same(255, s >>> 24, n + ": a surface is solid");
                readable(n + ", text", p.text, s, l.ratio);
                readable(n + ", dim", p.dim, s, l.ratio);
                readable(n + ", link", p.link, s, l.ratio);
                for (int i = 0; i < Tokens.KINDS; i++) readable(n + ", code " + i, code.ink(i), s, l.ratio);
                for (int c : wanted) readable(n + ", a color of the document", p.ink(c | 0xFF000000), s, l.ratio);
            }
            readable(n + ", bar", p.bar, p.ground, Colors.SHAPE);
            Check.that(Colors.difference(p.found, p.ground) > 0.03 && Colors.difference(p.now, p.found) > 0.03 && Colors.difference(p.picked, p.ground) > 0.02, n + ": marks can be seen");
        }
    }

    private static void readable(String what, int ink, int on, double ratio) {
        double c = Colors.contrast(ink, on);
        Check.that(c >= ratio, String.format("%s: #%06X on #%06X has only %.2f", what, ink & 0xFFFFFF, on & 0xFFFFFF, c));
    }

    @Test
    public void everySkin() {
        Random r = new Random(1);
        int[] colors = new int[300];
        for (int i = 0; i < colors.length; i++) colors[i] = r.nextInt();
        for (Skin s : Skin.ALL) check(new Look(s), colors);
    }

    @Test
    public void colorsFromEveryWallpaper() {
        Random r = new Random(2);
        for (int i = 0; i < 600; i++) {
            double strength = r.nextDouble() * 0.3, gray = Math.min(strength, 0.02), hue = r.nextInt(360), third = hue + 60;
            check(new Look(Skin.material(i % 2 == 0, Colors.tone(0.97, gray, hue), Colors.tone(0.94, gray, hue), Colors.tone(0.31, gray, hue), Colors.tone(0.22, gray, hue),
                    Colors.tone(0.84, gray, hue), Colors.tone(0.42, gray, hue), Colors.tone(0.86, strength, hue), Colors.tone(0.51, strength, hue), Colors.tone(0.86, strength, third),
                    Colors.tone(0.51, strength, third))), r.nextInt(), r.nextInt(), r.nextInt());
        }
    }
}
