package dev.crossbeat.core;

import java.nio.charset.Charset;

/** Reads a text that doesn't say how it's encoded, as most .lrc files don't. */
final class Encoding {
    private static final char BROKEN = '\ufffd';

    private Encoding() {
    }

    static String decode(byte[] data) {
        // UTF-16 begins with a mark, or with "[" or another Latin letter, and half of that is a zero.
        boolean little = starts(data, 0xff, 0xfe) || data.length > 3 && data[0] != 0 && data[1] == 0 && data[3] == 0;
        boolean big = starts(data, 0xfe, 0xff) || data.length > 3 && data[0] == 0 && data[1] != 0 && data[2] == 0;
        String s = text(data, little ? "UTF-16LE" : big ? "UTF-16BE" : "UTF-8");
        if (!little && !big && share(s, BROKEN, BROKEN) > 0.01) s = guess(data);
        return s.startsWith("\ufeff") ? s.substring(1) : s;
    }

    /**
     * A guess among the encodings that lyrics had before UTF-8. Japanese has kana, Western text has its accents between
     * plain letters, and Korean is nearly all Hangul. What's left is Chinese, or Cyrillic if it doesn't come in pairs.
     */
    private static String guess(byte[] data) {
        String s = text(data, "Shift_JIS");
        if (share(s, '\u3041', '\u30ff') > 0.2) return s;
        int high = 0, alone = 0;
        for (int i = 0; i < data.length; i++) {
            if (data[i] >= 0) continue;
            high++;
            if ((i == 0 || data[i - 1] >= 0) && (i + 1 == data.length || data[i + 1] >= 0)) alone++;
        }
        if (alone * 2 > high) return text(data, "windows-1252");
        s = text(data, "EUC-KR");
        if (share(s, '\uac00', '\ud7a3') > 0.8) return s;
        // Big5 often has a plain letter as the second byte, and the usual characters of China's encoding never do.
        s = text(data, "Big5");
        int letters = count(s, '\u0080', '\uffff');
        if ((2 * letters - high) * 10 > letters && share(s, BROKEN, BROKEN) < 0.01) return s;
        s = text(data, "GB18030");
        return share(s, BROKEN, BROKEN) < 0.01 ? s : text(data, "windows-1251");
    }

    /** How much of what isn't ASCII is in this range. */
    private static double share(String s, char first, char last) {
        return count(s, first, last) / Math.max(1.0, count(s, '\u0080', '\uffff'));
    }

    private static int count(String s, char first, char last) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= first && s.charAt(i) <= last) n++;
        return n;
    }

    private static String text(byte[] data, String charset) {
        return new String(data, Charset.forName(charset));
    }

    private static boolean starts(byte[] data, int first, int second) {
        return data.length > 1 && (data[0] & 255) == first && (data[1] & 255) == second;
    }
}
