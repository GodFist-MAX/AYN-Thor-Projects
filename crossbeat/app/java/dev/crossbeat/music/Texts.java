package dev.crossbeat.music;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/** Small text helpers. Plain Java, so the tests can use them. */
final class Texts {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");

    private Texts() {}

    /** 3:07, or 1:02:07 from an hour up. */
    static String time(long ms) {
        long s = Math.max(0, ms) / 1000, h = s / 3600, m = s / 60 % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s % 60) : String.format(Locale.ROOT, "%d:%02d", m, s % 60);
    }

    /** 1 song, 2 songs. */
    static String count(int n, String one, String many) {
        return String.format(Locale.getDefault(), "%,d %s", n, n == 1 ? one : many);
    }

    /** The parts that are not empty, joined by a dot. */
    static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (b.length() > 0) b.append(" · ");
            b.append(p);
        }
        return b.toString();
    }

    /** Without accents and capitals. */
    static String plain(String s) {
        return MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT).trim();
    }

    /** Whether every word of the search starts a word of the text. Both are plain. */
    static boolean words(String text, String query) {
        for (String w : query.split("\\s+")) {
            boolean hit = false;
            for (int i = text.indexOf(w); i >= 0 && !hit; i = text.indexOf(w, i + 1)) hit = i == 0 || !Character.isLetterOrDigit(text.charAt(i - 1));
            if (!hit) return false;
        }
        return true;
    }
}
