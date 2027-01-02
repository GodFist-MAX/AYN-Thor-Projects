package dev.thorfiles.rules;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * A pattern for names. * stands for any characters and ? for one. Without either of them, the text can be anywhere in
 * the name. Upper and lower case are the same.
 */
final class Glob {
    private final int[] pattern;

    Glob(String text) {
        pattern = fold(text.indexOf('*') < 0 && text.indexOf('?') < 0 ? "*" + text + "*" : text);
    }

    /** Several patterns with a semicolon or a new line between them. */
    static List<Glob> all(String text) {
        List<Glob> all = new ArrayList<>();
        for (String one : text.split("[;\n]")) if (!one.trim().isEmpty()) all.add(new Glob(one.trim()));
        return all;
    }

    /** The patterns as they were typed, for a sentence. */
    static String told(String text, String between) {
        List<String> all = new ArrayList<>();
        for (String one : text.split("[;\n]")) if (!one.trim().isEmpty()) all.add("“" + one.trim() + "”");
        return String.join(between, all);
    }

    static boolean any(List<Glob> all, String name) {
        int[] n = fold(name);
        for (Glob g : all) if (g.fits(n)) return true;
        return false;
    }

    boolean fits(String name) {
        return fits(fold(name));
    }

    private boolean fits(int[] name) {
        int n = 0, p = 0, star = -1, from = 0;
        while (n < name.length) {
            if (p < pattern.length && pattern[p] == '*') {
                star = p++;
                from = n;
            } else if (p < pattern.length && (pattern[p] == '?' || pattern[p] == name[n])) {
                p++;
                n++;
            } else if (star >= 0) {
                p = star + 1;
                n = ++from;
            } else {
                return false;
            }
        }
        while (p < pattern.length && pattern[p] == '*') p++;
        return p == pattern.length;
    }

    /** One number for each character, also for those that need two chars. A Mac writes ü as u and two dots. */
    private static int[] fold(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).codePoints().map(c -> Character.toLowerCase(Character.toUpperCase(c))).toArray();
    }
}
