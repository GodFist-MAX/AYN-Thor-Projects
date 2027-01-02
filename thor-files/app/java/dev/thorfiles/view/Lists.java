package dev.thorfiles.view;

import java.util.Locale;

/** The numbers in front of items: 3, c, iii, and points for lists without them. */
final class Lists {
    private Lists() {
    }

    static String point(int level) {
        return "\u2022\u25E6\u25AA".substring(Math.min(2, level), Math.min(2, level) + 1);
    }

    /** One number as the format says; the names are those of Word. */
    static String number(int n, String format) {
        switch (format) {
            case "lowerLetter":
                return letters(n).toLowerCase(Locale.ROOT);
            case "upperLetter":
                return letters(n);
            case "lowerRoman":
                return roman(n).toLowerCase(Locale.ROOT);
            case "upperRoman":
                return roman(n);
            case "decimalZero":
                return n < 10 && n >= 0 ? "0" + n : String.valueOf(n);
            case "none":
                return "";
            default:
                return String.valueOf(n);
        }
    }

    /** a, b … z, aa, bb, as Word does it. */
    private static String letters(int n) {
        if (n < 1 || n > 26 * 20) return String.valueOf(n);
        return String.valueOf((char) ('A' + (n - 1) % 26)).repeat((n - 1) / 26 + 1);
    }

    private static final int[] VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] SIGNS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private static String roman(int n) {
        if (n < 1 || n > 3999) return String.valueOf(n);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < VALUES.length; i++) {
            while (n >= VALUES[i]) {
                b.append(SIGNS[i]);
                n -= VALUES[i];
            }
        }
        return b.toString();
    }
}
