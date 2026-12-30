package dev.crossbeat.core;

import java.text.Normalizer;
import java.util.Locale;

/** Brings text to one form, to compare titles and names that people write in different ways. */
final class Words {
    private Words() {
    }

    /**
     * Lower-case words with one space between them: no punctuation, no apostrophes, and no accents on Latin
     * letters. Marks of other scripts stay, because they make another letter there.
     */
    static String plain(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(n.length());
        boolean latin = false;
        for (int i = 0; i < n.length(); ) {
            int c = n.codePointAt(i);
            i += Character.charCount(c);
            int type = Character.getType(c);
            if (Character.isLetterOrDigit(c)) {
                latin = Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN;
                b.appendCodePoint(c);
            } else if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) {
                if (!latin) b.appendCodePoint(c);
            } else if (c != '\'' && c != '\u2019' && b.length() > 0 && b.charAt(b.length() - 1) != ' ') {
                b.append(' ');
            }
        }
        return Normalizer.normalize(b.toString().trim(), Normalizer.Form.NFC);
    }

    /** The same without any space, for hashtags and channel names. */
    static String joined(String s) {
        return plain(s).replace(" ", "");
    }

    /** Whether one text has the other in it as whole words. Both are {@link #plain}. */
    static boolean contains(String text, String words) {
        return !words.isEmpty() && (" " + text + " ").contains(" " + words + " ");
    }
}
