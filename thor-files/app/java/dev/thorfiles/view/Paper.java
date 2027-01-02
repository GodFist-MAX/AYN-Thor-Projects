package dev.thorfiles.view;

import dev.thorfiles.ui.Colors;
import dev.thorfiles.ui.Look;

import java.util.HashMap;
import java.util.Map;

/** The colors of a page. Whatever colors a document asks for, every letter of it can be read on everything that lies on the page. */
public final class Paper {
    public enum Kind { APP, WHITE, WARM, DARK, BLACK }

    private static final int YELLOW = 0xFFFFD54A, ORANGE = 0xFFFF9800;

    public final Look look;
    public final boolean night;
    /** Surfaces: the page; code and frames; the top of a table; what was found, and the one of it that is shown; what is selected. */
    public final int ground, code, head, found, now, picked;
    /** The line under what was found. Yellow alone hardly shows on warm paper. */
    public final int under;
    /** Inks: normal text, notes and points in front of items, links. */
    public final int text, dim, link;
    /** Thin lines, and bars that have to be seen. */
    public final int line, bar;
    private final double ratio;
    private final Map<Integer, Integer> inks = new HashMap<>();

    public Paper(Kind kind, Look look) {
        this.look = look;
        night = kind == Kind.APP ? look.night : kind == Kind.DARK || kind == Kind.BLACK;
        ratio = look.ratio;
        ground = ground(kind, look);
        int ink = kind == Kind.APP ? look.text : kind == Kind.WHITE ? 0xFF1A1A1A : kind == Kind.WARM ? 0xFF33291A : kind == Kind.DARK ? 0xFFDEDEDE : 0xFFCCCCCC;
        code = Colors.mix(ground, ink, 0.06);
        head = Colors.mix(ground, ink, 0.1);
        found = Colors.mix(ground, YELLOW, night ? 0.26 : 0.5);
        now = Colors.mix(ground, ORANGE, night ? 0.4 : 0.6);
        under = Colors.readable(ORANGE, Colors.SHAPE, ground, found, now);
        picked = Colors.mix(ground, Colors.readable(look.a, ground, Colors.SHAPE), night ? 0.3 : 0.22);
        text = ink(ink);
        dim = ink(Colors.mix(ink, ground, 0.35));
        link = ink(look.mono ? ink : Colors.tone(night ? 0.8 : 0.45, 0.14, 250));
        line = Colors.mix(ground, ink, 0.22);
        bar = Colors.readable(Colors.mix(ground, ink, 0.4), ground, Colors.SHAPE);
    }

    private static int ground(Kind kind, Look look) {
        switch (kind) {
            case APP:
                return look.ground;
            case WHITE:
                return 0xFFFFFFFF;
            case WARM:
                return 0xFFF7EBC9;
            case DARK:
                return 0xFF17181A;
            case BLACK:
                return 0xFF000000;
            default:
                throw new IllegalArgumentException("paper " + kind);
        }
    }

    /** As near to this color as it can be read. */
    public int ink(int wanted) {
        Integer i = inks.get(wanted);
        if (i == null) inks.put(wanted, i = Colors.readable(wanted, ratio, surfaces()));
        return i;
    }

    public int[] surfaces() {
        return new int[] {ground, code, head, found, now, picked};
    }
}
