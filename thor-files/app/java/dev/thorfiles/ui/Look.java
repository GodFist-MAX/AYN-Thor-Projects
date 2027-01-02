package dev.thorfiles.ui;

import dev.thorfiles.fs.Kind;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The colors of the whole app, made from a {@link Skin}. There are three sorts:
 *
 * <ul>
 * <li>surfaces, on which things lie: {@link #ground}, {@link #bar}, {@link #card}, {@link #field}, {@link #menu},
 * {@link #inset}, and {@link #press}, {@link #markA} and {@link #markB} for pressed and marked things;
 * <li>inks, for text and icons: {@link #text}, {@link #dim}, {@link #a}, {@link #b}, {@link #good}, {@link #warn},
 * {@link #bad}, {@link #chart} and {@link #kind}. Each of them can be read on each surface;
 * <li>fills, for buttons and badges: {@link #a}, {@link #b} and {@link #bad} again, with {@link #on} as their ink.
 * </ul>
 *
 * For every other background, {@link Colors#readable} finds the ink.
 */
public final class Look {
    private static final AtomicReference<Look> NOW = new AtomicReference<>(new Look(Skin.ALL.get(0)));

    public final Skin skin;
    public final boolean night, mono;
    /** The contrast that every ink has on every surface: 4.5, in the skins with high contrast 7. */
    public final double ratio;

    /** Surfaces: behind lists; of bars; of cards and tiles; of text fields; of menus and dialogs; of what is being pressed. */
    public final int ground, bar, card, field, menu, press;
    /** The surface of buttons and boxes on a menu or a dialog, where nobody would see a {@link #card}. */
    public final int inset;
    /** Surfaces of marked things in the top pane (A) and in the bottom pane (B). */
    public final int markA, markB;
    /** Thin lines between things, which nobody has to see, and edges, which one has to. */
    public final int line, edge;
    /** Inks: normal text; second lines and things that can't be used now; the two panes; signals. */
    public final int text, dim, a, b, good, warn, bad;
    /** The ring around what has the focus, and the thin line on both of its sides. */
    public final int ring, ringEdge;
    /** Lies under text on pictures. {@link #onPlate} can be read on it over every picture, the accents of the panes too. */
    public final int plate, onPlate, aOnPlate, bOnPlate;
    /** Darkens what is behind a menu or a dialog. */
    public final int shade;

    private final int[] chart = new int[10];
    private final int[] kinds = new int[Kind.values().length];
    private final int[] surfaces;
    private final Map<Integer, int[]> tints = new ConcurrentHashMap<>();

    public Look(Skin s) {
        skin = s;
        night = s.night;
        mono = s.mono;
        ratio = s.strict ? 7 : Colors.TEXT;
        int base = tame(s.ground, s.night);
        ground = base;
        bar = tame(s.bar, s.night);
        card = tame(s.card, s.night);
        field = tame(s.field, s.night);
        menu = tame(s.menu, s.night);
        press = tame(s.press, s.night);
        inset = tame(Colors.mix(menu, s.text, 0.08), s.night);
        int accentA = s.a, accentB = s.b;
        if (alike(accentA, accentB, base)) {
            // The first pane keeps the color of the wallpaper, unless that is gray.
            int amber = night ? 0xFFFFB454 : 0xFF9A4B00, teal = night ? 0xFF4FD3E6 : 0xFF006B7A;
            boolean warm = alike(accentA, amber, base);
            if (warm && alike(accentA, teal, base)) {
                accentA = teal;
                warm = false;
            }
            accentB = warm ? teal : amber;
        }
        markA = tame(Colors.mix(base, accentA, night ? 0.22 : 0.17), s.night);
        markB = tame(Colors.mix(base, accentB, night ? 0.22 : 0.17), s.night);
        surfaces = new int[] {ground, bar, card, field, menu, inset, press, markA, markB};
        text = Colors.readable(s.text, Math.max(ratio, 7), surfaces);
        int second = Colors.readable(s.dim, ratio, surfaces);
        if (Colors.contrast(second, ground) > Colors.contrast(text, ground)) {
            second = Colors.readable(Colors.mix(text, ground, 0.35), ratio, surfaces);
        }
        dim = second;
        a = Colors.readable(accentA, ratio, surfaces);
        b = Colors.readable(accentB, ratio, surfaces);
        good = Colors.readable(s.good, ratio, surfaces);
        warn = Colors.readable(s.warn, ratio, surfaces);
        bad = Colors.readable(s.bad, ratio, surfaces);
        line = Colors.mix(ground, text, s.strict ? 0.6 : 0.14);
        edge = Colors.readable(Colors.mix(ground, text, 0.38), Colors.SHAPE, surfaces);
        ring = text;
        ringEdge = ground;
        plate = Colors.alpha(0xFF0B0E12, 0.74);
        int under = Colors.over(plate, 0xFFFFFFFF);
        onPlate = Colors.readable(0xFFFFFFFF, ratio, under, 0xFF0B0E12);
        aOnPlate = Colors.readable(night ? accentA : 0xFF4FD3E6, ratio, under, 0xFF0B0E12);
        bOnPlate = Colors.readable(night ? accentB : 0xFFFFB454, ratio, under, 0xFF0B0E12);
        shade = Colors.alpha(0xFF000000, night ? 0.62 : 0.5);
        for (int i = 0; i < chart.length; i++) {
            // Steps of three tenths of the circle, so that neighbours in a chart differ the most.
            double hue = 215 + i * 108;
            chart[i] = Colors.readable(Colors.tone(night ? 0.78 : 0.5, i % 2 == 0 ? 0.13 : 0.11, hue), ratio, surfaces);
        }
        for (Kind k : Kind.values()) {
            double hue = hue(k);
            int c = k == Kind.FOLDER ? a : hue < 0 ? dim : mono ? a : Colors.tone(night ? 0.8 : 0.48, 0.12, hue);
            kinds[k.ordinal()] = Colors.readable(c, ratio, surfaces);
        }
    }

    /** The place of a kind's color on the color wheel, or -1 for gray. */
    private static double hue(Kind k) {
        switch (k) {
            case IMAGE: return 355;
            case VIDEO: return 305;
            case AUDIO: return 150;
            case TEXT: return 250;
            case CODE: return 195;
            case PDF: return 25;
            case DOCUMENT: return 260;
            case SHEET: return 158;
            case SLIDES: return 50;
            case BOOK: return 92;
            case ARCHIVE: return 75;
            case APP: return 138;
            case GAME: return 325;
            case DISC: return 230;
            case FONT: return 285;
            case DATABASE: return 212;
            default: return -1;
        }
    }

    /** The color of a kind of file, an ink like the others. */
    public int kind(Kind k) {
        return kinds[k.ordinal()];
    }

    /** A soft fill in this color, for what lies behind an icon or a badge. {@link #onTint} can be read on it. */
    public int tint(int color) {
        return tints(color)[0];
    }

    public int onTint(int color) {
        return tints(color)[1];
    }

    private int[] tints(int color) {
        return tints.computeIfAbsent(color, c -> {
            double share = night ? 0.2 : 0.14;
            int fill = Colors.mix(ground, c, share);
            // Normal text can stand on it too.
            while (share > 0 && Colors.contrast(text, fill) < ratio) fill = Colors.mix(ground, c, share -= 0.02);
            return new int[] {fill, Colors.readable(c, fill, ratio)};
        });
    }

    /** Whether the panes' colors can be mixed up once both can be read. Android's own palettes can be all gray, for example. */
    private boolean alike(int a, int b, int ground) {
        double r = ratio * 1.6; // About what the lightest surface needs.
        return Colors.difference(Colors.readable(a, ground, r), Colors.readable(b, ground, r)) < 0.1;
    }

    /** Surfaces of one look stay close enough to each other for one ink to be readable on all of them. */
    private static int tame(int surface, boolean night) {
        int c = surface | 0xFF000000;
        for (int i = 0; i < 40; i++) {
            double l = Colors.luminance(c);
            if (night ? l <= 0.045 : l >= 0.55) return c;
            c = Colors.mix(c, night ? 0xFF000000 : 0xFFFFFFFF, 0.08);
        }
        return night ? 0xFF000000 : 0xFFFFFFFF;
    }

    /** The colors that count now. Ask again when you draw, or listen with Theme.onChange. */
    public static Look now() {
        return NOW.get();
    }

    static void use(Look l) {
        NOW.set(l);
    }

    /** The ink for text and icons on a fill, such as {@link #a} under the label of the main button. */
    public int on(int fill) {
        int dark = night ? ground : text, light = night ? text : ground;
        int wanted = Colors.contrast(dark, fill) >= Colors.contrast(light, fill) ? dark : light;
        return Colors.readable(wanted, fill, ratio);
    }

    /** A fill while it is being pressed. It moves away from its ink, so the contrast only grows. */
    public int pressed(int fill) {
        return Colors.mix(fill, Colors.luminance(on(fill)) > Colors.luminance(fill) ? 0xFF000000 : 0xFFFFFFFF, 0.2);
    }

    /** Ten colors for the parts of a chart. They can also be text and icons on every surface. */
    public int chart(int i) {
        return chart[Math.floorMod(i, chart.length)];
    }

    /** All surfaces, for tests and for inks of your own. */
    public int[] surfaces() {
        return surfaces.clone();
    }

    /** Makes a color of your own readable on every surface of this look. */
    public int ink(int wanted) {
        return Colors.readable(wanted, ratio, surfaces);
    }
}
