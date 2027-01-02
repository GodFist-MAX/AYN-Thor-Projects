package dev.thorfiles.edit;

/** UTF-8 by hand, because the editor has to know which bytes belong to which character, also in broken files. */
final class Utf8 {
    private Utf8() {
    }

    /**
     * The length of the character that starts at i, for a byte above 127. Negative for broken bytes: then it's how many
     * of them stand for one replacement character, as Unicode recommends and Java does it.
     */
    static int length(byte[] b, int i, int end) {
        int c = b[i] & 0xFF;
        int need, low = 0x80, high = 0xBF;
        if (c >= 0xC2 && c <= 0xDF) {
            need = 1;
        } else if (c >= 0xE0 && c <= 0xEF) {
            need = 2;
            if (c == 0xE0) low = 0xA0;
            if (c == 0xED) high = 0x9F;
        } else if (c >= 0xF0 && c <= 0xF4) {
            need = 3;
            if (c == 0xF0) low = 0x90;
            if (c == 0xF4) high = 0x8F;
        } else {
            return -1;
        }
        for (int k = 1; k <= need; k++) {
            int d = i + k < end ? b[i + k] & 0xFF : 0;
            if (d < low || d > high) return -k;
            low = 0x80;
            high = 0xBF;
        }
        return need + 1;
    }

    /** Whether the bytes from i to the end are the start of a character whose rest is missing. */
    static boolean cutOff(byte[] b, int i, int end) {
        int c = b[i] & 0xFF;
        int need = c >= 0xC2 && c <= 0xDF ? 1 : c >= 0xE0 && c <= 0xEF ? 2 : c >= 0xF0 && c <= 0xF4 ? 3 : 0;
        return need > 0 && length(b, i, end) == -(end - i);
    }

    /** Decodes, with one replacement character for each broken part. */
    static String text(byte[] b, int from, int to) {
        char[] out = new char[to - from];
        int n = 0;
        for (int i = from; i < to; ) {
            int c = b[i];
            if (c >= 0) {
                out[n++] = (char) c;
                i++;
                continue;
            }
            int len = length(b, i, to);
            if (len < 0) {
                out[n++] = '\uFFFD';
                i -= len;
                continue;
            }
            int cp = len == 2 ? (c & 0x1F) << 6 | b[i + 1] & 0x3F
                    : len == 3 ? (c & 0x0F) << 12 | (b[i + 1] & 0x3F) << 6 | b[i + 2] & 0x3F
                    : (c & 0x07) << 18 | (b[i + 1] & 0x3F) << 12 | (b[i + 2] & 0x3F) << 6 | b[i + 3] & 0x3F;
            if (cp < 0x10000) {
                out[n++] = (char) cp;
            } else {
                out[n++] = Character.highSurrogate(cp);
                out[n++] = Character.lowSurrogate(cp);
            }
            i += len;
        }
        return new String(out, 0, n);
    }

    /** How many bytes the first chars of text() come from; -1 if that is the middle of a pair. */
    static int bytesFor(byte[] b, int from, int to, int chars) {
        int i = from, n = 0;
        while (n < chars && i < to) {
            if (b[i] >= 0) {
                i++;
                n++;
                continue;
            }
            int len = length(b, i, to);
            n += len == 4 ? 2 : 1;
            i += Math.abs(len);
        }
        return n == chars ? i - from : -1;
    }

    /** The size of a text in UTF-8. */
    static long size(CharSequence s) {
        long n = 0;
        for (int i = 0, end = s.length(); i < end; i++) {
            char c = s.charAt(i);
            if (c < 0x80) n++;
            else if (c < 0x800) n += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < end && Character.isLowSurrogate(s.charAt(i + 1))) {
                n += 4;
                i++;
            } else n += 3;
        }
        return n;
    }
}
