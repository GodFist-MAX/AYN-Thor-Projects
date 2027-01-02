package dev.thorfiles.edit;

import dev.thorfiles.ui.Colors;
import dev.thorfiles.ui.Look;

import java.util.function.IntUnaryOperator;

/** The ink for each kind of token. All of them can be read on every surface of the look, also on marked text. */
public final class CodeColors {
    private final int[] inks = new int[Tokens.KINDS];

    public CodeColors(Look look) {
        this(look, look.night, look::ink);
    }

    /** For another background than that of the look. night: it is a dark one. ink: makes a color readable on it. */
    public CodeColors(Look look, boolean night, IntUnaryOperator ink) {
        for (byte k = 0; k < inks.length; k++) inks[k] = ink.applyAsInt(wanted(look, night, k));
    }

    public int ink(int kind) {
        return inks[kind];
    }

    private static int wanted(Look l, boolean night, byte kind) {
        switch (kind) {
            case Tokens.TEXT:
            case Tokens.STRONG:
            case Tokens.EMPHASIS:
                return l.text;
            case Tokens.COMMENT:
                return l.mono ? l.dim : tone(night, 0.045, 150);
            case Tokens.STRING:
                return l.mono ? l.b : tone(night, 0.13, 145);
            case Tokens.ESCAPE:
                return l.mono ? l.b : tone(night, 0.11, 195);
            case Tokens.NUMBER:
                return l.mono ? l.b : tone(night, 0.13, 55);
            case Tokens.KEYWORD:
                return l.mono ? l.a : tone(night, 0.17, 312);
            case Tokens.TYPE:
                return l.mono ? l.text : tone(night, 0.11, 85);
            case Tokens.FUNCTION:
                return l.mono ? l.text : tone(night, 0.15, 258);
            case Tokens.VARIABLE:
                return l.mono ? l.text : tone(night, 0.12, 15);
            case Tokens.CONSTANT:
                return l.mono ? l.b : tone(night, 0.13, 42);
            case Tokens.META:
                return l.mono ? l.dim : tone(night, 0.13, 340);
            case Tokens.TAG:
                return l.mono ? l.a : tone(night, 0.15, 25);
            case Tokens.ATTRIBUTE:
                return l.mono ? l.text : tone(night, 0.11, 75);
            case Tokens.KEY:
                return l.mono ? l.a : tone(night, 0.13, 240);
            case Tokens.HEADING:
                return l.a;
            case Tokens.LINK:
                return l.mono ? l.a : tone(night, 0.14, 245);
            case Tokens.ADDED:
                return l.good;
            case Tokens.REMOVED:
            case Tokens.ERROR:
                return l.bad;
            case Tokens.WARNING:
                return l.warn;
            default:
                throw new IllegalArgumentException("kind " + kind);
        }
    }

    private static int tone(boolean night, double strength, double hue) {
        return Colors.tone(night ? 0.8 : 0.47, strength, hue);
    }
}
