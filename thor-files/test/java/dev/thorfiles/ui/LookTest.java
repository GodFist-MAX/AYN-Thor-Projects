package dev.thorfiles.ui;

import dev.thorfiles.Check;
import dev.thorfiles.Test;
import dev.thorfiles.fs.Kind;

import java.util.Random;

public class LookTest {
    private static void readable(String what, int ink, int surface, double ratio) {
        double c = Colors.contrast(ink, surface);
        Check.that(c >= ratio, String.format("%s: #%06X on #%06X has only %.2f", what, ink & 0xFFFFFF, surface & 0xFFFFFF, c));
    }

    private static void check(Look l) {
        String n = l.skin.id + (l.night ? " night" : " day");
        int[] inks = {l.text, l.dim, l.a, l.b, l.good, l.warn, l.bad};
        for (int s : l.surfaces()) {
            for (int i = 0; i < inks.length; i++) readable(n + ", ink " + i, inks[i], s, l.ratio);
            for (int i = 0; i < 10; i++) readable(n + ", chart " + i, l.chart(i), s, l.ratio);
            for (Kind k : Kind.values()) readable(n + ", " + k, l.kind(k), s, l.ratio);
            readable(n + ", edge", l.edge, s, Colors.SHAPE);
            readable(n + ", ring", l.ring, s, Colors.TEXT);
            Check.same(255, s >>> 24, "a surface is solid");
        }
        for (int fill : new int[] {l.a, l.b, l.bad, l.good, l.warn, l.chart(3), l.chart(6)}) {
            readable(n + ", on a fill", l.on(fill), fill, l.ratio);
            readable(n + ", on a pressed fill", l.on(fill), l.pressed(fill), l.ratio);
        }
        for (int c : new int[] {l.a, l.b, l.bad, l.warn, l.dim, l.kind(Kind.IMAGE), l.kind(Kind.ARCHIVE), l.chart(4)}) {
            readable(n + ", on a tint", l.onTint(c), l.tint(c), l.ratio);
            readable(n + ", text on a tint", l.text, l.tint(c), l.ratio);
        }
        for (int picture : new int[] {0xFFFFFFFF, 0xFF000000, 0xFF808080, 0xFFFFFF00, 0xFF00FFFF, 0xFFFF0000, 0xFF2060FF}) {
            int behind = Colors.over(l.plate, picture);
            for (int ink : new int[] {l.onPlate, l.aOnPlate, l.bOnPlate}) readable(n + ", on a picture", ink, behind, l.ratio);
        }
        Check.that(Colors.difference(l.a, l.b) > 0.08, n + ": the panes' colors differ: " + Colors.difference(l.a, l.b));
        Check.that(Colors.contrast(l.text, l.ground) >= Colors.contrast(l.dim, l.ground), n + ": second lines don't outshine the first");
    }

    @Test
    public void everySkinCanBeRead() {
        for (Skin s : Skin.ALL) check(new Look(s));
    }

    @Test
    public void skinsLookAsTheyWereDesigned() {
        for (Skin s : Skin.ALL) {
            Look l = new Look(s);
            Check.that(Colors.difference(l.ground, s.ground) < 0.01, s.id + ": ground");
            Check.that(Colors.difference(l.text, s.text) < 0.02, s.id + ": text");
            Check.that(Colors.difference(l.a, s.a) < 0.06, s.id + ": pane A " + Colors.difference(l.a, s.a));
            Check.that(Colors.difference(l.b, s.b) < 0.06, s.id + ": pane B " + Colors.difference(l.b, s.b));
            Check.that(Colors.difference(l.dim, s.dim) < 0.06, s.id + ": dim " + Colors.difference(l.dim, s.dim));
        }
    }

    /** Android's colors as its own palettes make them, from every wallpaper: all hues, from gray to very strong. */
    @Test
    public void everyMaterialPaletteCanBeRead() {
        for (int hue = 0; hue < 360; hue += 3) {
            for (double strength : new double[] {0, 0.02, 0.05, 0.1, 0.16, 0.3}) {
                for (int turn : new int[] {0, 60, 180}) {
                    for (int night = 0; night < 2; night++) check(new Look(palette(night == 1, hue, strength, turn)));
                }
            }
        }
    }

    private static Skin palette(boolean night, int hue, double strength, int turn) {
        double gray = Math.min(strength, 0.02);
        int third = hue + turn;
        return Skin.material(night, Colors.tone(0.97, gray, hue), Colors.tone(0.94, gray, hue), Colors.tone(0.31, gray, hue),
                Colors.tone(0.22, gray, hue), Colors.tone(0.84, gray, hue), Colors.tone(0.42, gray, hue),
                Colors.tone(0.86, strength, hue), Colors.tone(0.51, strength, hue),
                Colors.tone(0.86, strength, third), Colors.tone(0.51, strength, third));
    }

    /** Colors that no palette would have: the look has to hold even then. */
    @Test
    public void nonsenseCanBeRead() {
        Random r = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            check(new Look(Skin.material(i % 2 == 0, r.nextInt(), r.nextInt(), r.nextInt(), r.nextInt(), r.nextInt(), r.nextInt(),
                    r.nextInt(), r.nextInt(), r.nextInt(), r.nextInt())));
        }
    }

    @Test
    public void readableOnEveryBackground() {
        Random r = new Random(3);
        for (int i = 0; i < 100_000; i++) {
            int wanted = r.nextInt() | 0xFF000000, behind = r.nextInt() | 0xFF000000;
            int got = Colors.readable(wanted, behind, Colors.TEXT);
            readable("any color", got, behind, Colors.TEXT);
            if (Colors.contrast(wanted, behind) >= Colors.TEXT) Check.same(wanted, got, "a color that is fine stays");
        }
        Check.same(0xFF767676, Colors.readable(0xFF767676, 0xFFFFFFFF, Colors.TEXT), "the known gray on white");
        Check.that(Math.abs(Colors.contrast(0xFF000000, 0xFFFFFFFF) - 21) < 1e-9, "black on white");
        Check.that(Math.abs(Colors.contrast(0xFF777777, 0xFFFFFFFF) - 4.478) < 0.001, "a value from WCAG's own examples");
    }

    @Test
    public void mixing() {
        Check.same(0xFF112233, Colors.mix(0xFF112233, 0xFFAABBCC, 0));
        Check.same(0xFFAABBCC, Colors.mix(0xFF112233, 0xFFAABBCC, 1));
        Check.same(0xFF808080, Colors.over(0x80FFFFFF, 0xFF000000));
        Check.same(0x80112233, Colors.alpha(0xFF112233, 0.5));
        Random r = new Random(5);
        for (int i = 0; i < 2000; i++) {
            int c = r.nextInt() | 0xFF000000;
            Check.same(c, Colors.withLightness(c, Colors.lightness(c)), "there and back");
        }
    }
}
