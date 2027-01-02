package dev.thorfiles.scan;

import dev.thorfiles.fs.FileSource;
import dev.thorfiles.fs.Stop;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;

/**
 * Looks for a text in files, and only ever has a piece of them in memory. Capitals, accents and line breaks don't matter.
 * It reads UTF-8 and UTF-16, and what is neither like the old programs of Windows. Files that are no text have no text.
 */
final class TextSearch {
    private static final int PIECE = 1 << 16, LOOK = 8000, AROUND = 2000, BEFORE = 50, AFTER = 150, UTF_8 = 0, LITTLE = 1, BIG = 2;
    /** What the bytes from 0x80 to 0x9f are in the encoding of Windows. The others are as in Unicode. */
    private static final String WINDOWS = "€\u0081‚ƒ„…†‡ˆ‰Š‹Œ\u008dŽ\u008f\u0090‘’“”•–—˜™š›œ\u009džŸ";

    private final char[] what;
    /** How much of the text still fits when the letter after so many of them doesn't. */
    private final int[] back;
    private final ThreadLocal<byte[]> pieces;

    TextSearch(String text) {
        this(text, PIECE);
    }

    /** With pieces of so many bytes. */
    TextSearch(String text, int piece) {
        pieces = ThreadLocal.withInitial(() -> new byte[piece]);
        what = plain(text).toCharArray();
        back = new int[what.length + 1];
        for (int i = 1, fit = 0; i < what.length; i++) {
            while (fit > 0 && what[fit] != what[i]) fit = back[fit];
            if (what[fit] == what[i]) fit++;
            back[i + 1] = fit;
        }
    }

    static String plain(String text) {
        return Fold.of(text.trim()).replaceAll("[\\s\\x00-\\x20]+", " ").trim();
    }

    /** Whether a file without the other text can't have this one. */
    boolean contains(TextSearch other) {
        return new String(what).contains(new String(other.what));
    }

    /** The first place where the text is, or null. */
    Search.Find in(FileSource source, String path, Stop stop) throws IOException {
        try (SeekableByteChannel c = source.open(path, stop)) {
            byte[] b = pieces.get();
            int end = fill(c, b, 0, b.length, stop), at = start(b, end), form = form(b, end), fit = 0, line = 1, last = 0;
            if (form < 0) return null;
            int behind = 0;
            boolean over = end < b.length, space = true;
            for (long before = 0; ; ) {
                while (at < end) {
                    int letter = b[at];
                    if (form == UTF_8 && letter >= 0) {
                        at++;
                    } else {
                        int read = letter(form, b, at, end, over);
                        if (read == 0) break;
                        letter = read & 0x1fffff;
                        at += read >>> 24;
                    }
                    if (letter == '\r' || letter == '\n' && last != '\r') line++;
                    last = letter;
                    if (letter <= ' ') {
                        if (!space) fit = step(fit, ' ');
                        space = true;
                    } else if (letter < 128) {
                        fit = step(fit, Fold.LATIN[letter]);
                        space = false;
                    } else {
                        String more = Fold.one(letter);
                        behind = more.length();
                        while (behind > 0 && fit < what.length) {
                            char m = more.charAt(more.length() - behind--);
                            if (m != ' ' || !space) fit = step(fit, m);
                            space = m == ' ';
                        }
                    }
                    if (fit == what.length) return show(c, form, before + at, letter < 128 ? 0 : behind, line, stop);
                }
                if (over) return null;
                System.arraycopy(b, at, b, 0, end - at);
                before += at;
                end = fill(c, b, end - at, b.length, stop);
                at = 0;
                over = end < b.length;
            }
        }
    }

    private int step(int fit, char letter) {
        while (fit > 0 && what[fit] != letter) fit = back[fit];
        return what[fit] == letter ? fit + 1 : 0;
    }

    /** Reads until there are so many bytes or the file is over. */
    private static int fill(SeekableByteChannel c, byte[] b, int at, int to, Stop stop) throws IOException {
        ByteBuffer in = ByteBuffer.wrap(b, at, to - at);
        while (in.hasRemaining()) {
            stop.check();
            if (c.read(in) < 0) break;
        }
        return in.position();
    }

    /** Where the text begins, behind the sign that says how it is written. */
    private static int start(byte[] b, int n) {
        if (n > 2 && b[0] == (byte) 0xef && b[1] == (byte) 0xbb && b[2] == (byte) 0xbf) return 3;
        return n > 1 && (b[0] == (byte) 0xff && b[1] == (byte) 0xfe || b[0] == (byte) 0xfe && b[1] == (byte) 0xff) ? 2 : 0;
    }

    /** How the text is written, or -1 if it is none. */
    private static int form(byte[] b, int n) {
        int start = start(b, n);
        if (start == 3) return UTF_8;
        if (start == 2) return b[0] == (byte) 0xff ? LITTLE : BIG;
        int[] zeros = {0, 0};
        int look = Math.min(n, LOOK);
        for (int i = 0; i < look; i++) if (b[i] == 0) zeros[i & 1]++;
        if (zeros[0] + zeros[1] == 0) return UTF_8;
        // In UTF-16, most letters of a western text have a byte that is zero, and nearly always on the same side.
        if (zeros[1] > look / 5 && zeros[1] > 20 * zeros[0]) return LITTLE;
        return zeros[0] > look / 5 && zeros[0] > 20 * zeros[1] ? BIG : -1;
    }

    /** One letter, and in the highest byte how many bytes it has. 0 if its end isn't there yet. */
    private static int letter(int form, byte[] b, int at, int end, boolean over) {
        int left = end - at, c = b[at] & 255;
        if (form != UTF_8) {
            if (left < 2) return over ? 1 << 24 | 0xfffd : 0;
            c = unit(form, b, at);
            if (!Character.isHighSurrogate((char) c)) return 2 << 24 | c;
            if (left < 4) return over ? 2 << 24 | c : 0;
            int d = unit(form, b, at + 2);
            return Character.isLowSurrogate((char) d) ? 4 << 24 | Character.toCodePoint((char) c, (char) d) : 2 << 24 | c;
        }
        if (c < 128) return 1 << 24 | c;
        int more = c >= 0xc2 && c < 0xe0 ? 1 : c >= 0xe0 && c < 0xf0 ? 2 : c >= 0xf0 && c < 0xf5 ? 3 : 0, letter = c & 0x3f >> more;
        for (int i = 1; i <= more; i++) {
            if (i >= left) {
                if (!over) return 0;
                more = 0;
            } else if ((b[at + i] & 0xc0) != 0x80) {
                more = 0;
            } else {
                letter = letter << 6 | b[at + i] & 0x3f;
            }
        }
        boolean good = more == 1 || more == 2 && letter >= 0x800 && (letter < 0xd800 || letter > 0xdfff) || more == 3 && letter >= 0x10000 && letter <= 0x10ffff;
        if (good) return more + 1 << 24 | letter;
        return 1 << 24 | (c < 0xa0 ? WINDOWS.charAt(c - 0x80) : c);
    }

    private static int unit(int form, byte[] b, int at) {
        int one = b[at] & 255, two = b[at + 1] & 255;
        return form == LITTLE ? two << 8 | one : one << 8 | two;
    }

    /** The line around the text that ends at this byte. Of the "ss" that the last "ß" stands for, one can be "behind" it. */
    private Search.Find show(SeekableByteChannel c, int form, long end, int behind, int line, Stop stop) throws IOException {
        long from = Math.max(0, end - AROUND);
        byte[] b = new byte[(int) (end - from) + AROUND];
        c.position(from);
        int n = fill(c, b, 0, b.length, stop), at = 0, cut = -1;
        // It can begin in the middle of a letter.
        if (from == 0) at = start(b, n);
        else if (form == UTF_8) while (at < 3 && (b[at] & 0xc0) == 0x80) at++;
        StringBuilder t = new StringBuilder();
        while (at < n) {
            if (from + at >= end && cut < 0) cut = t.length();
            int read = letter(form, b, at, n, true);
            t.appendCodePoint(read & 0x1fffff);
            at += read >>> 24;
        }
        if (cut < 0) cut = t.length();
        // The accent of the last letter can come behind it.
        while (cut < t.length() && t.charAt(cut) > 127 && Fold.one(t.charAt(cut)).isEmpty()) cut++;

        int start = cut;
        boolean space = false;
        for (int left = what.length + behind; left > 0 && start > 0; ) {
            int letter = t.codePointBefore(start);
            start -= Character.charCount(letter);
            String more = letter <= ' ' ? " " : Fold.one(letter);
            for (int i = more.length() - 1; i >= 0; i--) {
                boolean is = more.charAt(i) == ' ';
                if (!is || !space) left--;
                space = is;
            }
        }
        for (int i = start; i < cut; i++) if (t.charAt(i) == '\r' || t.charAt(i) == '\n' && (i == 0 || t.charAt(i - 1) != '\r')) line--;

        int first = start, last = cut;
        while (first > 0 && start - first < BEFORE && !isBreak(t.charAt(first - 1))) first--;
        while (last < t.length() && last - cut < AFTER && !isBreak(t.charAt(last))) last++;
        boolean before = first > 0 && !isBreak(t.charAt(first - 1)), after = last < t.length() && !isBreak(t.charAt(last));
        if (before && Character.isLowSurrogate(t.charAt(first))) first++;
        if (after && Character.isLowSurrogate(t.charAt(last))) last--;
        while (first < start && t.charAt(first) <= ' ') first++;
        StringBuilder out = new StringBuilder(before ? "…" : "");
        int shift = out.length() - first;
        for (int i = first; i < last; i++) out.append(t.charAt(i) < ' ' ? ' ' : t.charAt(i));
        if (after) out.append("…");
        return new Search.Find(line, out.toString(), start + shift, cut + shift);
    }

    private static boolean isBreak(char c) {
        return c == '\n' || c == '\r';
    }
}
