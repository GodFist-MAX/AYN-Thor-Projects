package dev.thorfiles.scan;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Names and words in the form in which they are compared: without capitals, without accents, and with one spelling for
 * what people see as the same, such as the two ways to write "é" in a name.
 */
final class Fold {
    /** What NFKD leaves as it is, although people look for it with plain letters. */
    private static final String[] MORE = {
            "ßss", "æae", "œoe", "øo", "ðd", "þth", "đd", "ħh", "ıi", "łl", "ŋn", "ŧt", "ςσ",
            "\u2018'", "\u2019'", "\u02bc'", "\u00b4'", "\u201c\"", "\u201d\"", "\u201e\"",
            "\u2010-", "\u2011-", "\u2012-", "\u2013-", "\u2014-", "\u2015-", "\u2212-"
    };
    /** Each character that was needed so far, in pages of 256. Two threads can write the same one, and that does no harm. */
    private static final String[][] KNOWN = new String[0x1100][];
    /** The Latin-1 letters that become exactly one Latin-1 letter, and 0 for the others. */
    static final char[] LATIN = new char[256];

    static {
        for (int c = 0; c < 256; c++) {
            String s = one(c);
            LATIN[c] = s.length() == 1 && s.charAt(0) < 256 ? s.charAt(0) : 0;
        }
    }

    private Fold() {
    }

    static String of(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0, c; i < s.length(); i += Character.charCount(c)) {
            c = s.codePointAt(i);
            if (c < 128) out.append(LATIN[c]);
            else out.append(one(c));
        }
        return out.toString();
    }

    /** For each letter of the folded name the place in the name that it comes from, and after the last one the name's end. */
    static int[] from(String s) {
        int[] from = new int[of(s).length() + 1];
        int n = 0;
        for (int i = 0, c; i < s.length(); i += Character.charCount(c)) {
            c = s.codePointAt(i);
            for (int k = one(c).length(); k > 0; k--) from[n++] = i;
        }
        from[n] = s.length();
        return from;
    }

    /** Whether each letter of the name has its folded form in {@link #LATIN}. */
    static boolean isPlain(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 255 || LATIN[c] == 0) return false;
        }
        return true;
    }

    /** What one character becomes: mostly one letter, but also none or several. */
    static String one(int c) {
        String[] page = KNOWN[c >> 8];
        if (page == null) KNOWN[c >> 8] = page = new String[256];
        String s = page[c & 255];
        if (s == null) page[c & 255] = s = make(c);
        return s;
    }

    private static String make(int c) {
        String s = Normalizer.normalize(new String(Character.toChars(c)), Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (int i = 0, d; i < s.length(); i += Character.charCount(d)) {
            d = s.codePointAt(i);
            if (isAccent(d)) continue;
            String more = null;
            for (String m : MORE) if (m.charAt(0) == d) more = m.substring(1);
            if (c == 0xb4) more = "'"; // NFKD makes a space and an accent of it, but people write it for an apostrophe.
            if (more == null) out.appendCodePoint(d);
            else out.append(more);
        }
        return out.toString();
    }

    /** In other scripts, such marks are vowels, and leaving them out would make different words the same. */
    private static boolean isAccent(int c) {
        return Character.getType(c) == Character.NON_SPACING_MARK
                && (c < 0x900 || c >= 0x1ab0 && c < 0x1b00 || c >= 0x1dc0 && c < 0x1e00 || c >= 0x20d0 && c < 0x2100 || c >= 0xfe20 && c < 0xfe30);
    }
}
