package dev.thorfiles.edit;

import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** How a text file turns characters into bytes: its charset, and the byte order mark that it starts with, if it has one. */
public final class Encoding {
    /** Finds the charset of old files that aren't Unicode. Gives null if it can't tell. */
    public interface Guess {
        String charset(byte[] sample, int length);
    }

    /**
     * How the editor finds the characters in the bytes. STEPS: the East Asian charsets, where the first byte of a
     * character says how long it is. WHOLE: all others; their text is decoded at once and encoded again when saved.
     */
    enum Shape { ONE_BYTE, UTF8, UTF16, STEPS, WHOLE }

    private enum Steps { SHIFT_JIS, EUC_JP, TWO, TWO_OR_FOUR }

    private static final byte[] NONE = {};
    private static final byte[] MARK_8 = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final byte[] MARK_16LE = {(byte) 0xFF, (byte) 0xFE}, MARK_16BE = {(byte) 0xFE, (byte) 0xFF};
    private static final byte[] MARK_32LE = {(byte) 0xFF, (byte) 0xFE, 0, 0}, MARK_32BE = {0, 0, (byte) 0xFE, (byte) 0xFF};

    public static final Encoding UTF_8 = new Encoding(StandardCharsets.UTF_8, NONE);
    public static final Encoding UTF_8_MARK = new Encoding(StandardCharsets.UTF_8, MARK_8);
    public static final Encoding UTF_16LE = new Encoding(StandardCharsets.UTF_16LE, MARK_16LE);
    public static final Encoding UTF_16BE = new Encoding(StandardCharsets.UTF_16BE, MARK_16BE);

    /** The choices in the app, each with the languages it's for. Only those that the device knows are offered. */
    private static final String[][] KNOWN = {
            {"windows-1252", "Western"}, {"ISO-8859-1", "Western"}, {"ISO-8859-15", "Western with €"}, {"x-MacRoman", "Western, old Mac"},
            {"IBM437", "DOS"}, {"IBM850", "DOS, Western"},
            {"windows-1250", "Central European"}, {"ISO-8859-2", "Central European"},
            {"windows-1251", "Cyrillic"}, {"KOI8-R", "Russian"}, {"KOI8-U", "Ukrainian"}, {"ISO-8859-5", "Cyrillic"}, {"IBM866", "DOS, Cyrillic"},
            {"windows-1253", "Greek"}, {"ISO-8859-7", "Greek"}, {"windows-1254", "Turkish"}, {"ISO-8859-9", "Turkish"},
            {"windows-1255", "Hebrew"}, {"windows-1256", "Arabic"}, {"windows-1257", "Baltic"}, {"windows-1258", "Vietnamese"}, {"TIS-620", "Thai"},
            {"Shift_JIS", "Japanese"}, {"EUC-JP", "Japanese"}, {"GB18030", "Chinese, simplified"}, {"Big5", "Chinese, traditional"}, {"EUC-KR", "Korean"},
    };

    public final Charset charset;
    final byte[] mark;
    final Shape shape;
    final boolean bigEndian;
    private final Steps steps;
    /** For charsets with one byte for each character: what each byte stands for. */
    final char[] table;

    private Encoding(Charset charset, byte[] mark) {
        this.charset = charset;
        this.mark = mark;
        String name = charset.name();
        char[] chars = null;
        Steps s = null;
        if (name.equals("UTF-8")) {
            shape = Shape.UTF8;
        } else if (name.equals("UTF-16LE") || name.equals("UTF-16BE")) {
            shape = Shape.UTF16;
        } else if ((s = steps(charset)) != null) {
            shape = Shape.STEPS;
        } else {
            chars = table(charset);
            shape = chars != null ? Shape.ONE_BYTE : Shape.WHOLE;
        }
        bigEndian = name.equals("UTF-16BE");
        steps = s;
        table = chars;
    }

    private static Steps steps(Charset c) {
        if (same("Shift_JIS", c) || same("windows-31j", c)) return Steps.SHIFT_JIS;
        if (same("EUC-JP", c)) return Steps.EUC_JP;
        if (same("GB18030", c)) return Steps.TWO_OR_FOUR;
        for (String n : new String[]{"GBK", "GB2312", "Big5", "Big5-HKSCS", "EUC-KR", "x-windows-949", "windows-936", "windows-950"}) {
            if (same(n, c)) return Steps.TWO;
        }
        return null;
    }

    /** For STEPS: how many bytes the character that starts at i has. It may reach past the end. */
    int step(byte[] b, int i, int end) {
        int c = b[i] & 0xFF;
        if (c < 0x80) return 1;
        switch (steps) {
            case SHIFT_JIS: return c >= 0x81 && c <= 0x9F || c >= 0xE0 && c <= 0xFC ? 2 : 1;
            case EUC_JP: return c == 0x8F ? 3 : c == 0x8E || c >= 0xA1 && c <= 0xFE ? 2 : 1;
            case TWO: return c >= 0x81 && c <= 0xFE ? 2 : 1;
            case TWO_OR_FOUR: {
                if (c == 0x80 || c == 0xFF) return 1;
                int d = i + 1 < end ? b[i + 1] & 0xFF : 0;
                return d >= 0x30 && d <= 0x39 ? 4 : 2;
            }
            default: throw new AssertionError(steps);
        }
    }

    /** An encoding by its name, with or without a byte order mark. Gives null if the device doesn't know it. */
    public static Encoding named(String name, boolean mark) {
        Charset c;
        try {
            c = Charset.forName(name.trim());
        } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
            return null;
        }
        if (c.name().equals("UTF-16")) c = StandardCharsets.UTF_16BE;
        if (c.name().equals("UTF-32")) c = Charset.forName("UTF-32BE");
        if (c.name().equals("US-ASCII")) c = StandardCharsets.UTF_8;
        return new Encoding(c, mark ? markOf(c) : NONE);
    }

    private static byte[] markOf(Charset c) {
        switch (c.name()) {
            case "UTF-8": return MARK_8;
            case "UTF-16LE": return MARK_16LE;
            case "UTF-16BE": return MARK_16BE;
            case "UTF-32LE": return MARK_32LE;
            case "UTF-32BE": return MARK_32BE;
            default: return NONE;
        }
    }

    public static List<Encoding> choices() {
        List<Encoding> out = new ArrayList<>(Arrays.asList(UTF_8, UTF_8_MARK, UTF_16LE, UTF_16BE));
        for (String[] k : KNOWN) {
            Encoding e = named(k[0], false);
            if (e != null) out.add(e);
        }
        return Collections.unmodifiableList(out);
    }

    public boolean hasMark() {
        return mark.length > 0;
    }

    /** Like "UTF-8", "UTF-8 with byte order mark" or "windows-1252 (Western)". */
    public String label() {
        String n = charset.name();
        if (n.startsWith("UTF-")) {
            if (n.equals("UTF-16LE") || n.equals("UTF-16BE")) return n + (hasMark() ? "" : " without byte order mark");
            return n + (hasMark() ? " with byte order mark" : "");
        }
        for (String[] k : KNOWN) {
            if (same(k[0], charset)) return k[0] + " (" + k[1] + ")";
        }
        return n;
    }

    private static boolean same(String name, Charset c) {
        if (name.equalsIgnoreCase(c.name())) return true;
        for (String a : c.aliases()) if (a.equalsIgnoreCase(name)) return true;
        return false;
    }

    /** What each byte stands for, if every byte is one character and line breaks are the usual bytes; else null. */
    private static char[] table(Charset c) {
        byte[] all = new byte[256];
        for (int i = 0; i < 256; i++) all[i] = (byte) i;
        String s = new String(all, c);
        if (s.length() != 256) return null;
        for (int i = 0; i < 256; i++) {
            char ch = s.charAt(i);
            if ((ch == '\n') != (i == '\n') || (ch == '\r') != (i == '\r') || Character.isSurrogate(ch)) return null;
            if (!new String(all, i, 1, c).equals(s.substring(i, i + 1))) return null;
        }
        return s.toCharArray();
    }

    // ---------- finding it ----------

    /** What a look at a file's first bytes says. */
    public static final class Found {
        /** Null for a file that isn't text. */
        public final Encoding encoding;
        /** Nothing in the file says so; the charset is a guess by how often characters appear. */
        public final boolean guessed;

        Found(Encoding encoding, boolean guessed) {
            this.encoding = encoding;
            this.guessed = guessed;
        }
    }

    /** Finds the encoding from the start of a file. whole: the sample is all there is. */
    public static Found find(byte[] b, int n, boolean whole, Guess guess) {
        Encoding marked = marked(b, n);
        if (marked != null) return new Found(marked, false);
        if (n == 0) return new Found(UTF_8, false);
        int zeros = 0;
        int[] half = new int[2];
        for (int i = 0; i < n; i++) {
            if (b[i] == 0) {
                zeros++;
                half[i & 1]++;
            }
        }
        if (zeros > 0) {
            Encoding wide = wide(b, n, half);
            return new Found(wide, wide != null);
        }
        if (controls(b, n) * 10 > n) return new Found(null, false);
        int[] count = new int[2];
        utf8(b, n, whole, count);
        if (count[1] == 0) return new Found(UTF_8, false);
        // A few broken characters don't make a UTF-8 file something else. They stay the bytes they are.
        if (count[0] > 8 && count[1] * 20 < count[0]) return new Found(UTF_8, false);
        String name = guess == null ? null : guess.charset(b, n);
        Encoding e = name == null ? null : named(name, false);
        if (e == null || e.charset.name().startsWith("UTF-") || stateful(e)) e = named("windows-1252", false);
        return new Found(e != null ? e : named("ISO-8859-1", false), true);
    }

    static Encoding marked(byte[] b, int n) {
        if (starts(b, n, MARK_8)) return UTF_8_MARK;
        // FF FE 00 00 could also be UTF-16 that starts with a zero character, which no text does.
        if (starts(b, n, MARK_32LE)) return new Encoding(Charset.forName("UTF-32LE"), MARK_32LE);
        if (starts(b, n, MARK_32BE)) return new Encoding(Charset.forName("UTF-32BE"), MARK_32BE);
        if (starts(b, n, MARK_16LE)) return UTF_16LE;
        if (starts(b, n, MARK_16BE)) return UTF_16BE;
        return null;
    }

    private static boolean starts(byte[] b, int n, byte[] mark) {
        if (n < mark.length) return false;
        for (int i = 0; i < mark.length; i++) if (b[i] != mark[i]) return false;
        return true;
    }

    /** UTF-16 without a mark: zeros in one half of the pairs only, and hardly any strange character. */
    private static Encoding wide(byte[] b, int n, int[] half) {
        if (n < 4) return null;
        boolean big = half[0] > half[1];
        int many = Math.max(half[0], half[1]), few = Math.min(half[0], half[1]);
        if (many * 10 < n || few * 20 > many) return null;
        Encoding e = new Encoding(big ? StandardCharsets.UTF_16BE : StandardCharsets.UTF_16LE, NONE);
        int odd = 0, units = Math.min(n, 1 << 16) / 2;
        for (int i = 0; i < units; i++) {
            int c = big ? (b[2 * i] & 0xFF) << 8 | b[2 * i + 1] & 0xFF : (b[2 * i + 1] & 0xFF) << 8 | b[2 * i] & 0xFF;
            if (c < ' ' && c != '\n' && c != '\r' && c != '\t' && c != '\f' || c == 0xFFFF || c == 0xFFFE) odd++;
        }
        return odd * 50 > units ? null : e;
    }

    /** Control characters that text files don't have. */
    private static int controls(byte[] b, int n) {
        int odd = 0;
        for (int i = 0; i < n; i++) {
            int c = b[i];
            if (c >= 0 && c < ' ' && c != '\n' && c != '\r' && c != '\t' && c != '\f' && c != '\b' && c != 27 || c == 127) odd++;
        }
        return odd;
    }

    /** Counts the whole characters of more than one byte in count[0], and the broken ones in count[1]. */
    static void utf8(byte[] b, int n, boolean whole, int[] count) {
        for (int i = 0; i < n; ) {
            int c = b[i];
            if (c >= 0) {
                i++;
                continue;
            }
            int len = Utf8.length(b, i, n);
            if (len > 0) {
                count[0]++;
                i += len;
            } else {
                if (!whole && i >= n - 3 && Utf8.cutOff(b, i, n)) return;
                count[1]++;
                i -= len;
            }
        }
    }

    private static boolean stateful(Encoding e) {
        String n = e.charset.name().toUpperCase(Locale.ROOT);
        return n.startsWith("ISO-2022") || n.startsWith("UTF-7") || n.startsWith("HZ");
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Encoding && ((Encoding) o).charset.equals(charset) && Arrays.equals(((Encoding) o).mark, mark);
    }

    @Override
    public int hashCode() {
        return charset.hashCode() * 31 + mark.length;
    }

    @Override
    public String toString() {
        return label();
    }
}
